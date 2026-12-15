package com.devconnect.backend.service;

import com.devconnect.backend.model.PasswordResetToken;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.PasswordResetTokenRepository;
import com.devconnect.backend.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Handles secure, email-verified password recovery for existing accounts.
 * Uses cryptographically random single-use tokens stored as SHA-256 hashes with a 15-minute expiry.
 */
@Service
@Slf4j
public class PasswordResetService {

    private static final long TOKEN_EXPIRY_MINUTES = 15L;
    private static final long RATE_LIMIT_WINDOW_MS = 15L * 60L * 1000L;
    private static final int MAX_REQUESTS_PER_EMAIL = 3;
    private static final int MAX_REQUESTS_PER_IP = 10;
    private static final int TOKEN_BYTE_LENGTH = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final Pattern STRICT_EMAIL_PATTERN =
            Pattern.compile("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final TransactionTemplate transactionTemplate;
    private final ConcurrentHashMap<String, Deque<Long>> requestTimestamps = new ConcurrentHashMap<>();

    @Value("${spring.mail.host:}")
    private String mailHost;

    @Value("${app.mail.from:}")
    private String mailFrom;

    @Value("${spring.mail.username:}")
    private String mailUsername;

    @Value("${app.frontend.url:}")
    private String frontendUrl;

    public PasswordResetService(
            UserRepository userRepository,
            PasswordResetTokenRepository tokenRepository,
            PasswordEncoder passwordEncoder,
            ObjectProvider<JavaMailSender> mailSenderProvider,
            TransactionTemplate transactionTemplate) {
        this.userRepository = userRepository;
        this.tokenRepository = tokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.mailSenderProvider = mailSenderProvider;
        this.transactionTemplate = transactionTemplate;
    }

    public String requestPasswordReset(String rawEmail, String clientIp) {
        String normalizedEmail = rawEmail == null ? "" : rawEmail.trim().toLowerCase(Locale.ROOT);
        if (normalizedEmail.isEmpty() || !STRICT_EMAIL_PATTERN.matcher(normalizedEmail).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Please provide a valid email address.");
        }

        enforceRateLimit("email:" + normalizedEmail, MAX_REQUESTS_PER_EMAIL);
        if (clientIp != null && !clientIp.isBlank()) {
            enforceRateLimit("ip:" + clientIp.trim(), MAX_REQUESTS_PER_IP);
        }

        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
        String fromAddress = resolveFromAddress();
        if (mailSender == null || isBlank(mailHost) || isBlank(fromAddress) || isBlank(frontendUrl)) {
            log.warn(
                    "Password reset unavailable: missing server mail/URL configuration "
                            + "(mailSenderPresent={}, mailHostSet={}, mailFromSet={}, frontendUrlSet={})",
                    mailSender != null, !isBlank(mailHost), !isBlank(fromAddress), !isBlank(frontendUrl));
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Password reset email delivery is not configured on the server.");
        }

        Optional<User> userOpt = userRepository.findByEmailIgnoreCase(normalizedEmail);
        if (userOpt.isEmpty()) {
            log.info("Password reset requested for unregistered email; skipping email dispatch.");
            return "If an account with that email exists, a password reset link has been sent.";
        }

        User user = userOpt.get();
        String rawToken = generateRawToken();
        String tokenHash = sha256Hex(rawToken);
        Instant now = Instant.now();

        PasswordResetToken savedToken = transactionTemplate.execute(status -> {
            tokenRepository.invalidateActiveTokensForUser(user.getId(), now);

            PasswordResetToken token = new PasswordResetToken();
            token.setUser(user);
            token.setTokenHash(tokenHash);
            token.setCreatedAt(now);
            token.setExpiresAt(now.plus(TOKEN_EXPIRY_MINUTES, ChronoUnit.MINUTES));
            token.setUsed(false);
            return tokenRepository.save(token);
        });

        try {
            SimpleMailMessage message = buildResetEmail(user.getEmail(), fromAddress, rawToken);
            mailSender.send(message);
            log.info("Password reset email dispatched for userId={}", user.getId());
        } catch (RuntimeException ex) {
            if (savedToken != null && savedToken.getId() != null) {
                invalidateTokenAfterSendFailure(savedToken.getId());
            }
            log.warn("Password reset email dispatch failed for userId={}: {}", user.getId(), ex.getClass().getSimpleName());
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Unable to send password reset email right now. Please try again later.");
        }

        return "If an account with that email exists, a password reset link has been sent.";
    }

    @Transactional
    public String resetPassword(String rawToken, String newPassword) {
        if (isBlank(rawToken)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or expired password reset token.");
        }

        String tokenHash = sha256Hex(rawToken.trim());
        PasswordResetToken resetToken = tokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Invalid or expired password reset token."));

        Instant now = Instant.now();
        if (resetToken.isUsed() || resetToken.getExpiresAt().isBefore(now)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid or expired password reset token.");
        }

        User user = resetToken.getUser();
        resetToken.setUsed(true);
        resetToken.setUsedAt(now);
        tokenRepository.save(resetToken);
        tokenRepository.invalidateActiveTokensForUser(user.getId(), now);

        user.setPassword(passwordEncoder.encode(newPassword));
        if (user.getGoogleSub() != null && !user.getGoogleSub().isBlank()) {
            user.setAuthProvider("LINKED");
        } else {
            user.setAuthProvider("LOCAL");
        }
        userRepository.save(user);

        return "Password has been reset successfully. You can now sign in with your new password.";
    }

    public void clearRateLimits() {
        requestTimestamps.clear();
    }

    private void invalidateTokenAfterSendFailure(Long tokenId) {
        transactionTemplate.executeWithoutResult(status ->
                tokenRepository.findById(tokenId).ifPresent(token -> {
                    token.setUsed(true);
                    token.setUsedAt(Instant.now());
                    tokenRepository.save(token);
                }));
    }

    private SimpleMailMessage buildResetEmail(String recipientEmail, String fromAddress, String rawToken) {
        String baseUrl = frontendUrl.trim().replaceAll("/+$", "");
        String resetLink = baseUrl + "/reset-password?token=" + URLEncoder.encode(rawToken, StandardCharsets.UTF_8);

        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(fromAddress);
        message.setTo(recipientEmail);
        message.setSubject("DevConnect Password Reset");
        message.setText(
                "We received a request to reset the password for your DevConnect account.\n\n"
                        + "Use the link below within " + TOKEN_EXPIRY_MINUTES + " minutes to set a new password:\n"
                        + resetLink + "\n\n"
                        + "This link can only be used once. If you did not request a password reset, you can safely ignore this email.\n");
        return message;
    }

    private void enforceRateLimit(String key, int maxRequests) {
        long now = System.currentTimeMillis();
        Deque<Long> timestamps = requestTimestamps.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && (now - timestamps.peekFirst()) >= RATE_LIMIT_WINDOW_MS) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRequests) {
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Too many password reset requests. Please wait before trying again.");
            }
            timestamps.addLast(now);
        }
    }

    private String resolveFromAddress() {
        if (!isBlank(mailFrom)) {
            return mailFrom.trim();
        }
        return isBlank(mailUsername) ? "" : mailUsername.trim();
    }

    private static String generateRawToken() {
        byte[] bytes = new byte[TOKEN_BYTE_LENGTH];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
