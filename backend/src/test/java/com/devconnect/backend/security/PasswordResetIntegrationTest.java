package com.devconnect.backend.security;

import com.devconnect.backend.dto.ForgotPasswordRequest;
import com.devconnect.backend.dto.LoginRequest;
import com.devconnect.backend.dto.ResetPasswordRequest;
import com.devconnect.backend.model.PasswordResetToken;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.PasswordResetTokenRepository;
import com.devconnect.backend.repository.UserRepository;
import com.devconnect.backend.service.PasswordResetService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class PasswordResetIntegrationTest {

    private static final Pattern TOKEN_URL_PATTERN = Pattern.compile("token=([^\\s&]+)");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordResetTokenRepository tokenRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private PasswordResetService passwordResetService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private JavaMailSender mailSender;

    private static final String OLD_PASSWORD = "OAuthDummyPassword@123";

    @BeforeEach
    void setUp() {
        reset(mailSender);
        passwordResetService.clearRateLimits();
    }

    private User createTestUser(String suffix) {
        return userRepository.save(User.builder()
                .username("reset_user_" + suffix)
                .fullName("Reset Test User " + suffix)
                .email("reset_" + suffix + "@devconnect.local")
                .password(passwordEncoder.encode(OLD_PASSWORD))
                .role("USER")
                .build());
    }

    private String requestResetAndExtractToken(String email) throws Exception {
        ForgotPasswordRequest forgotReq = new ForgotPasswordRequest();
        forgotReq.setEmail(email);

        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(forgotReq)))
                .andExpect(status().isOk());

        ArgumentCaptor<SimpleMailMessage> messageCaptor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, times(1)).send(messageCaptor.capture());

        SimpleMailMessage sent = messageCaptor.getValue();
        assertNotNull(sent.getTo());
        assertEquals(1, sent.getTo().length);
        assertEquals(email, sent.getTo()[0]);
        assertNotNull(sent.getText());

        Matcher matcher = TOKEN_URL_PATTERN.matcher(sent.getText());
        assertTrue(matcher.find(), "Reset link token should be present in email body");
        return URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8);
    }

    @Test
    void validPasswordReset_updatesPassword_preservesAccount_allowsNewLoginAndRejectsOldPassword() throws Exception {
        User user = createTestUser("valid");
        Long originalId = user.getId();
        String originalUsername = user.getUsername();
        String originalEmail = user.getEmail();
        String originalRole = user.getRole();
        long userCountBefore = userRepository.count();

        String rawToken = requestResetAndExtractToken(originalEmail);
        String expectedHash = PasswordResetService.sha256Hex(rawToken);

        PasswordResetToken storedToken = tokenRepository.findByTokenHash(expectedHash).orElseThrow();
        assertNotEquals(rawToken, storedToken.getTokenHash(), "Raw token must never be stored in DB");
        assertFalse(storedToken.isUsed());
        long expiryMinutes = Duration.between(storedToken.getCreatedAt(), storedToken.getExpiresAt()).toMinutes();
        assertEquals(15, expiryMinutes);

        String newPassword = "BrandNewStrongPass!99";
        ResetPasswordRequest resetReq = new ResetPasswordRequest();
        resetReq.setToken(rawToken);
        resetReq.setNewPassword(newPassword);

        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(resetReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").exists());

        assertEquals(userCountBefore, userRepository.count(), "Must not create duplicate user accounts");

        User updatedUser = userRepository.findById(originalId).orElseThrow();
        assertEquals(originalId, updatedUser.getId());
        assertEquals(originalUsername, updatedUser.getUsername());
        assertEquals(originalEmail, updatedUser.getEmail());
        assertEquals(originalRole, updatedUser.getRole());
        assertTrue(passwordEncoder.matches(newPassword, updatedUser.getPassword()));

        // Old password must be rejected
        LoginRequest oldLogin = new LoginRequest();
        oldLogin.setUsername(originalEmail);
        oldLogin.setPassword(OLD_PASSWORD);
        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(oldLogin)))
                .andExpect(status().isUnauthorized());

        // Wrong password must be rejected
        LoginRequest wrongLogin = new LoginRequest();
        wrongLogin.setUsername(originalEmail);
        wrongLogin.setPassword("WrongPassword!123");
        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(wrongLogin)))
                .andExpect(status().isUnauthorized());

        // New password must succeed with email and username
        LoginRequest emailLogin = new LoginRequest();
        emailLogin.setUsername(originalEmail);
        emailLogin.setPassword(newPassword);
        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(emailLogin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.id").value(originalId))
                .andExpect(jsonPath("$.username").value(originalUsername));

        LoginRequest usernameLogin = new LoginRequest();
        usernameLogin.setUsername(originalUsername);
        usernameLogin.setPassword(newPassword);
        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(usernameLogin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void expiredToken_isRejectedAndLeavesPasswordUnchanged() throws Exception {
        User user = createTestUser("expired");
        String rawToken = requestResetAndExtractToken(user.getEmail());
        String tokenHash = PasswordResetService.sha256Hex(rawToken);

        PasswordResetToken stored = tokenRepository.findByTokenHash(tokenHash).orElseThrow();
        stored.setExpiresAt(Instant.now().minusSeconds(60));
        tokenRepository.save(stored);

        ResetPasswordRequest resetReq = new ResetPasswordRequest();
        resetReq.setToken(rawToken);
        resetReq.setNewPassword("AttemptedExpired@123");

        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(resetReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid or expired password reset token."));

        // Existing password still works
        LoginRequest loginReq = new LoginRequest();
        loginReq.setUsername(user.getEmail());
        loginReq.setPassword(OLD_PASSWORD);
        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(loginReq)))
                .andExpect(status().isOk());
    }

    @Test
    void reusedToken_isRejectedAfterSingleUse() throws Exception {
        User user = createTestUser("reuse");
        String rawToken = requestResetAndExtractToken(user.getEmail());

        ResetPasswordRequest firstReq = new ResetPasswordRequest();
        firstReq.setToken(rawToken);
        firstReq.setNewPassword("FirstResetPass@123");

        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(firstReq)))
                .andExpect(status().isOk());

        ResetPasswordRequest reuseReq = new ResetPasswordRequest();
        reuseReq.setToken(rawToken);
        reuseReq.setNewPassword("SecondAttemptPass@123");

        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reuseReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid or expired password reset token."));

        User reloaded = userRepository.findById(user.getId()).orElseThrow();
        assertTrue(passwordEncoder.matches("FirstResetPass@123", reloaded.getPassword()));
        assertFalse(passwordEncoder.matches("SecondAttemptPass@123", reloaded.getPassword()));
    }

    @Test
    void unknownEmail_returnsGenericSuccessWithoutSendingEmailOrCreatingUser() throws Exception {
        long userCountBefore = userRepository.count();

        ForgotPasswordRequest req = new ForgotPasswordRequest();
        req.setEmail("nonexistent_person@devconnect.local");

        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").exists());

        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        assertEquals(userCountBefore, userRepository.count());
    }

    @Test
    void emailDeliveryFailure_invalidatesTokenAndReturnsServiceUnavailable() throws Exception {
        User user = createTestUser("mailfail");
        doThrow(new MailSendException("SMTP connection refused"))
                .when(mailSender).send(any(SimpleMailMessage.class));

        ForgotPasswordRequest req = new ForgotPasswordRequest();
        req.setEmail(user.getEmail());

        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("Unable to send password reset email right now. Please try again later."));

        List<PasswordResetToken> tokens = tokenRepository.findAll().stream()
                .filter(t -> t.getUser().getId().equals(user.getId()))
                .toList();
        assertFalse(tokens.isEmpty());
        assertTrue(tokens.stream().allMatch(PasswordResetToken::isUsed),
                "Failed email delivery must invalidate the generated reset token");
    }

    @Test
    void rateLimit_blocksExcessiveForgotPasswordRequests() throws Exception {
        User user = createTestUser("ratelimit");
        ForgotPasswordRequest req = new ForgotPasswordRequest();
        req.setEmail(user.getEmail());
        String payload = objectMapper.writeValueAsString(req);

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/auth/forgot-password")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    @SuppressWarnings("unchecked")
    void unconfiguredMailSender_returnsServiceUnavailableWithoutClaimingEmailSent() {
        ObjectProvider<JavaMailSender> emptyProvider = mock(ObjectProvider.class);
        when(emptyProvider.getIfAvailable()).thenReturn(null);

        PasswordResetService unconfiguredService = new PasswordResetService(
                userRepository,
                tokenRepository,
                passwordEncoder,
                emptyProvider,
                transactionTemplate);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> unconfiguredService.requestPasswordReset("someone@devconnect.local", "127.0.0.1"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
    }
}
