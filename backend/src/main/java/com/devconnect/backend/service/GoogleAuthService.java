package com.devconnect.backend.service;

import com.devconnect.backend.dto.JwtResponse;
import com.devconnect.backend.model.GoogleLinkToken;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.GoogleLinkTokenRepository;
import com.devconnect.backend.repository.UserRepository;
import com.devconnect.backend.security.JwtUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;

/**
 * Authenticates users with verified Google Identity Services ID tokens using Google's stable
 * subject ID (sub), issues DevConnect JWTs, and enforces explicit password-verified linking for
 * existing email/password accounts.
 */
@Service
public class GoogleAuthService {

    private static final long LINK_TOKEN_EXPIRY_MINUTES = 5L;
    private static final int MAX_LINK_PASSWORD_ATTEMPTS = 3;
    private static final int TOKEN_BYTE_LENGTH = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    public static class AccountLinkingRequiredException extends RuntimeException {
        private final String email;
        private final String linkingToken;

        public AccountLinkingRequiredException(String email, String linkingToken, String message) {
            super(message);
            this.email = email;
            this.linkingToken = linkingToken;
        }

        public String getEmail() {
            return email;
        }

        public String getLinkingToken() {
            return linkingToken;
        }
    }

    private final GoogleTokenVerifier googleTokenVerifier;
    private final UserRepository userRepository;
    private final GoogleLinkTokenRepository linkTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;

    @Value("${app.google.client-id:}")
    private String googleClientId;

    public GoogleAuthService(
            GoogleTokenVerifier googleTokenVerifier,
            UserRepository userRepository,
            GoogleLinkTokenRepository linkTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtUtil jwtUtil) {
        this.googleTokenVerifier = googleTokenVerifier;
        this.userRepository = userRepository;
        this.linkTokenRepository = linkTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtil = jwtUtil;
    }

    public String getConfiguredClientId() {
        return googleClientId == null ? "" : googleClientId.trim();
    }

    @Transactional(noRollbackFor = { ResponseStatusException.class, AccountLinkingRequiredException.class })
    public JwtResponse authenticateWithGoogle(String credential) {
        String expectedClientId = getConfiguredClientId();
        if (expectedClientId.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Google Sign-In is not configured on the server.");
        }

        if (credential == null || credential.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Google ID token credential is required.");
        }

        GoogleTokenVerifier.GoogleUserProfile profile =
                googleTokenVerifier.verifyIdToken(credential.trim(), expectedClientId);
        String normalizedEmail = profile.email().trim().toLowerCase(Locale.ROOT);

        // 1. Primary identity lookup by immutable Google subject ID (sub)
        Optional<User> existingBySub = userRepository.findByGoogleSub(profile.sub());
        if (existingBySub.isPresent()) {
            User user = syncExistingUserProfile(existingBySub.get(), profile);
            return buildJwtResponse(user);
        }

        // 2. Existing account with matching email -> NEVER auto-link; require explicit password verification
        Optional<User> existingByEmail = userRepository.findByEmailIgnoreCase(normalizedEmail);
        if (existingByEmail.isPresent()) {
            User existingUser = existingByEmail.get();
            if (existingUser.getGoogleSub() != null && !existingUser.getGoogleSub().isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "This email is already linked to a different Google account.");
            }
            if (existingUser.getPassword() == null || existingUser.getPassword().isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "An account with this email exists without a password. Please reset your password first to link Google.");
            }

            String rawLinkingToken = createSingleUseLinkingToken(existingUser, profile, normalizedEmail);
            throw new AccountLinkingRequiredException(
                    existingUser.getEmail(),
                    rawLinkingToken,
                    "An account with this email already exists. Enter your existing DevConnect password to link Google Sign-In.");
        }

        // 3. New Google user -> create without any dummy password
        User newUser = createGoogleUser(normalizedEmail, profile);
        return buildJwtResponse(newUser);
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public JwtResponse linkGoogleAccount(String rawLinkingToken, String password) {
        if (rawLinkingToken == null || rawLinkingToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or expired Google account linking token.");
        }

        String tokenHash = PasswordResetService.sha256Hex(rawLinkingToken.trim());
        GoogleLinkToken linkToken = linkTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Invalid or expired Google account linking token."));

        Instant now = Instant.now();
        if (linkToken.isUsed() || linkToken.getExpiresAt().isBefore(now)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid or expired Google account linking token.");
        }

        User user = linkToken.getUser();
        if (user.getGoogleSub() != null && !user.getGoogleSub().isBlank()
                && !user.getGoogleSub().equals(linkToken.getGoogleSub())) {
            markTokenUsed(linkToken, now);
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This account is already linked to a different Google identity.");
        }

        Optional<User> otherSubOwner = userRepository.findByGoogleSub(linkToken.getGoogleSub());
        if (otherSubOwner.isPresent() && !otherSubOwner.get().getId().equals(user.getId())) {
            markTokenUsed(linkToken, now);
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This Google account is already linked to another user.");
        }

        if (user.getPassword() == null || !passwordEncoder.matches(password, user.getPassword())) {
            int nextAttempts = linkToken.getAttemptCount() + 1;
            linkToken.setAttemptCount(nextAttempts);
            if (nextAttempts >= MAX_LINK_PASSWORD_ATTEMPTS) {
                linkToken.setUsed(true);
                linkToken.setUsedAt(now);
                linkTokenRepository.save(linkToken);
                throw new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Incorrect password. Too many attempts; please restart Google Sign-In.");
            }
            linkTokenRepository.save(linkToken);
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Incorrect DevConnect password. Account linking was not completed.");
        }

        // Valid password -> consume single-use token and invalidate any other pending link tokens for this user
        markTokenUsed(linkToken, now);
        linkTokenRepository.invalidateActiveTokensForUser(user.getId(), now);

        user.setGoogleSub(linkToken.getGoogleSub());
        user.setAuthProvider("LINKED");
        if ((user.getAvatar() == null || user.getAvatar().isBlank())
                && linkToken.getGoogleAvatar() != null && !linkToken.getGoogleAvatar().isBlank()) {
            user.setAvatar(linkToken.getGoogleAvatar());
        }
        if ((user.getFullName() == null || user.getFullName().isBlank())
                && linkToken.getGoogleFullName() != null && !linkToken.getGoogleFullName().isBlank()) {
            user.setFullName(trimToMax(linkToken.getGoogleFullName(), 50));
        }

        User saved = userRepository.save(user);
        return buildJwtResponse(saved);
    }

    private String createSingleUseLinkingToken(
            User existingUser,
            GoogleTokenVerifier.GoogleUserProfile profile,
            String normalizedEmail) {
        Instant now = Instant.now();
        linkTokenRepository.invalidateActiveTokensForUser(existingUser.getId(), now);

        String rawToken = generateRawToken();
        GoogleLinkToken token = new GoogleLinkToken();
        token.setUser(existingUser);
        token.setTokenHash(PasswordResetService.sha256Hex(rawToken));
        token.setGoogleSub(profile.sub());
        token.setGoogleEmail(normalizedEmail);
        token.setGoogleFullName(trimToMax(profile.fullName(), 50));
        token.setGoogleAvatar(profile.avatarUrl());
        token.setCreatedAt(now);
        token.setExpiresAt(now.plus(LINK_TOKEN_EXPIRY_MINUTES, ChronoUnit.MINUTES));
        token.setUsed(false);
        token.setAttemptCount(0);
        linkTokenRepository.save(token);

        return rawToken;
    }

    private void markTokenUsed(GoogleLinkToken token, Instant now) {
        token.setUsed(true);
        token.setUsedAt(now);
        linkTokenRepository.save(token);
    }

    private User syncExistingUserProfile(User existing, GoogleTokenVerifier.GoogleUserProfile profile) {
        boolean changed = false;
        if ((existing.getAvatar() == null || existing.getAvatar().isBlank())
                && profile.avatarUrl() != null && !profile.avatarUrl().isBlank()) {
            existing.setAvatar(profile.avatarUrl());
            changed = true;
        }
        if ((existing.getFullName() == null || existing.getFullName().isBlank())
                && profile.fullName() != null && !profile.fullName().isBlank()) {
            existing.setFullName(trimToMax(profile.fullName(), 50));
            changed = true;
        }
        return changed ? userRepository.save(existing) : existing;
    }

    private User createGoogleUser(String normalizedEmail, GoogleTokenVerifier.GoogleUserProfile profile) {
        String username = generateUniqueUsername(normalizedEmail);
        String fullName = trimToMax(profile.fullName(), 50);

        User user = User.builder()
                .username(username)
                .fullName(fullName.isEmpty() ? username : fullName)
                .email(trimToMax(normalizedEmail, 50))
                .password(null)
                .googleSub(profile.sub())
                .authProvider("GOOGLE")
                .role("USER")
                .avatar(profile.avatarUrl().isBlank() ? null : profile.avatarUrl())
                .build();

        return userRepository.save(user);
    }

    private JwtResponse buildJwtResponse(User user) {
        String role = normalizeAuthority(user.getRole());
        Authentication authentication = new UsernamePasswordAuthenticationToken(
                org.springframework.security.core.userdetails.User
                        .withUsername(user.getUsername())
                        .password("")
                        .authorities(role)
                        .build(),
                null);

        String jwt = jwtUtil.generateJwtToken(authentication);
        return new JwtResponse(
                jwt,
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                user.getAvatar(),
                user.getPassword() != null && !user.getPassword().isBlank(),
                user.getAuthProvider() == null ? "GOOGLE" : user.getAuthProvider());
    }

    private String generateUniqueUsername(String email) {
        String localPart = email.split("@")[0]
                .replaceAll("[^a-zA-Z0-9_]", "")
                .toLowerCase(Locale.ROOT);
        if (localPart.length() < 3) {
            localPart = (localPart + "user").substring(0, Math.min(4, (localPart + "user").length()));
        }
        String base = localPart.substring(0, Math.min(20, localPart.length()));
        if (!userRepository.existsByUsernameIgnoreCase(base)) {
            return base;
        }

        for (int attempt = 0; attempt < 15; attempt++) {
            int suffix = 1000 + SECURE_RANDOM.nextInt(9000);
            String candidate = base.substring(0, Math.min(15, base.length())) + "_" + suffix;
            if (!userRepository.existsByUsernameIgnoreCase(candidate)) {
                return candidate;
            }
        }
        return "u_" + Long.toHexString(SECURE_RANDOM.nextLong()).replace("-", "").substring(0, 12);
    }

    private static String generateRawToken() {
        byte[] bytes = new byte[TOKEN_BYTE_LENGTH];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String trimToMax(String value, int maxLen) {
        if (value == null) return "";
        String trimmed = value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static String normalizeAuthority(String role) {
        if (role == null || role.isBlank()) {
            return "ROLE_USER";
        }
        return role.startsWith("ROLE_") ? role : "ROLE_" + role.toUpperCase(Locale.ROOT);
    }
}
