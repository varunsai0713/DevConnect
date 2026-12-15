package com.devconnect.backend.controller;

import com.devconnect.backend.dto.ForgotPasswordRequest;
import com.devconnect.backend.dto.GoogleAuthRequest;
import com.devconnect.backend.dto.GoogleLinkRequest;
import com.devconnect.backend.dto.JwtResponse;
import com.devconnect.backend.dto.LoginRequest;
import com.devconnect.backend.dto.MessageResponse;
import com.devconnect.backend.dto.ResetPasswordRequest;
import com.devconnect.backend.dto.SignupRequest;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.UserRepository;
import com.devconnect.backend.security.JwtUtil;
import com.devconnect.backend.service.GoogleAuthService;
import com.devconnect.backend.service.PasswordResetService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    @Autowired
    AuthenticationManager authenticationManager;

    @Autowired
    UserRepository userRepository;

    @Autowired
    PasswordEncoder encoder;

    @Autowired
    JwtUtil jwtUtil;

    @Autowired
    PasswordResetService passwordResetService;

    @Autowired
    GoogleAuthService googleAuthService;

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<MessageResponse> handleAuthenticationFailure() {
        return ResponseEntity.status(401).body(new MessageResponse("Invalid username/email or password."));
    }

    @PostMapping("/signin")
    public ResponseEntity<?> authenticateUser(@Valid @RequestBody LoginRequest loginRequest) {
        String loginIdentifier = loginRequest.getUsername() != null ? loginRequest.getUsername().trim() : "";

        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(loginIdentifier, loginRequest.getPassword()));

        SecurityContextHolder.getContext().setAuthentication(authentication);
        String jwt = jwtUtil.generateJwtToken(authentication);
        
        User user = userRepository.findByUsername(authentication.getName())
                .or(() -> userRepository.findByUsernameIgnoreCase(authentication.getName()))
                .or(() -> userRepository.findByEmailIgnoreCase(authentication.getName()))
                .orElseThrow();

        return ResponseEntity.ok(new JwtResponse(jwt, 
                                                 user.getId(), 
                                                 user.getUsername(), 
                                                 user.getEmail(), 
                                                 user.getFullName(),
                                                 user.getRole(),
                                                 user.getAvatar(),
                                                 user.getPassword() != null && !user.getPassword().isBlank(),
                                                 user.getAuthProvider() == null ? "LOCAL" : user.getAuthProvider()));
    }

    @PostMapping("/signup")
    public ResponseEntity<?> registerUser(@Valid @RequestBody SignupRequest signUpRequest) {
        String normalizedUsername = signUpRequest.getUsername() != null ? signUpRequest.getUsername().trim() : "";
        String normalizedEmail = signUpRequest.getEmail() != null ? signUpRequest.getEmail().trim().toLowerCase(Locale.ROOT) : "";
        String normalizedFullName = signUpRequest.getFullName() != null ? signUpRequest.getFullName().trim() : "";

        if (userRepository.existsByUsernameIgnoreCase(normalizedUsername)) {
            return ResponseEntity
                    .badRequest()
                    .body(new MessageResponse("Error: Username is already taken!"));
        }

        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            return ResponseEntity
                    .badRequest()
                    .body(new MessageResponse("Error: Email is already in use!"));
        }

        // Create new user's account with default USER role
        User user = User.builder()
                .username(normalizedUsername)
                .fullName(normalizedFullName)
                .email(normalizedEmail)
                .password(encoder.encode(signUpRequest.getPassword()))
                .authProvider("LOCAL")
                .role("USER")
                .build();

        User savedUser = userRepository.save(user);

        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(savedUser.getUsername(), signUpRequest.getPassword()));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        String jwt = jwtUtil.generateJwtToken(authentication);

        return ResponseEntity.ok(new JwtResponse(
                jwt,
                savedUser.getId(),
                savedUser.getUsername(),
                savedUser.getEmail(),
                savedUser.getFullName(),
                savedUser.getRole(),
                savedUser.getAvatar(),
                savedUser.getPassword() != null && !savedUser.getPassword().isBlank(),
                savedUser.getAuthProvider() == null ? "LOCAL" : savedUser.getAuthProvider()));
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<MessageResponse> forgotPassword(
            @Valid @RequestBody ForgotPasswordRequest request,
            HttpServletRequest httpRequest) {
        String forwardedFor = httpRequest.getHeader("X-Forwarded-For");
        String clientIp = (forwardedFor != null && !forwardedFor.isBlank())
                ? forwardedFor.split(",")[0].trim()
                : httpRequest.getRemoteAddr();
        String message = passwordResetService.requestPasswordReset(request.getEmail(), clientIp);
        return ResponseEntity.ok(new MessageResponse(message));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<MessageResponse> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        String message = passwordResetService.resetPassword(request.getToken(), request.getNewPassword());
        return ResponseEntity.ok(new MessageResponse(message));
    }

    @GetMapping("/google/config")
    public ResponseEntity<Map<String, Object>> googleConfig() {
        String clientId = googleAuthService.getConfiguredClientId();
        return ResponseEntity.ok(Map.of(
                "enabled", !clientId.isEmpty(),
                "clientId", clientId));
    }

    @PostMapping("/google")
    public ResponseEntity<?> authenticateWithGoogle(@Valid @RequestBody GoogleAuthRequest request) {
        try {
            return ResponseEntity.ok(googleAuthService.authenticateWithGoogle(request.getCredential()));
        } catch (GoogleAuthService.AccountLinkingRequiredException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "requiresLinking", true,
                    "email", ex.getEmail(),
                    "linkingToken", ex.getLinkingToken(),
                    "message", ex.getMessage()));
        }
    }

    @PostMapping("/google/link")
    public ResponseEntity<JwtResponse> linkGoogleAccount(@Valid @RequestBody GoogleLinkRequest request) {
        return ResponseEntity.ok(googleAuthService.linkGoogleAccount(request.getLinkingToken(), request.getPassword()));
    }
}
