package com.devconnect.backend.security;

import com.devconnect.backend.dto.ChangePasswordRequest;
import com.devconnect.backend.dto.ForgotPasswordRequest;
import com.devconnect.backend.dto.GoogleAuthRequest;
import com.devconnect.backend.dto.GoogleLinkRequest;
import com.devconnect.backend.dto.LoginRequest;
import com.devconnect.backend.dto.ResetPasswordRequest;
import com.devconnect.backend.model.GoogleLinkToken;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.GoogleLinkTokenRepository;
import com.devconnect.backend.repository.UserRepository;
import com.devconnect.backend.service.GoogleAuthService;
import com.devconnect.backend.service.GoogleTokenVerifier;
import com.devconnect.backend.service.PasswordResetService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class GoogleAuthIntegrationTest {

    private static final String TEST_CLIENT_ID = "test-google-client-id.apps.googleusercontent.com";
    private static final Pattern RESET_TOKEN_PATTERN = Pattern.compile("token=([^\\s&]+)");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private GoogleLinkTokenRepository linkTokenRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private PasswordResetService passwordResetService;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private GoogleTokenVerifier googleTokenVerifier;

    @MockBean
    private JavaMailSender mailSender;

    @BeforeEach
    void setUp() {
        reset(googleTokenVerifier, mailSender);
        passwordResetService.clearRateLimits();
    }

    @Test
    void googleConfig_exposesPublicClientId() throws Exception {
        mockMvc.perform(get("/api/auth/google/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.clientId").value(TEST_CLIENT_ID));
    }

    @Test
    void googleSignIn_createsNewUserWithoutDummyPassword_allowsReturningLoginViaSub_andRejectsPasswordSignin() throws Exception {
        String sub = "google-sub-new-001";
        String email = "fresh.google.user@gmail.com";
        when(googleTokenVerifier.verifyIdToken(eq("valid-id-token-1"), eq(TEST_CLIENT_ID)))
                .thenReturn(new GoogleTokenVerifier.GoogleUserProfile(
                        sub,
                        email,
                        "Fresh Google User",
                        "https://lh3.googleusercontent.com/avatar1"));

        GoogleAuthRequest request = new GoogleAuthRequest();
        request.setCredential("valid-id-token-1");

        MvcResult result = mockMvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.fullName").value("Fresh Google User"))
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        String jwt = json.get("token").asText();
        Long createdId = json.get("id").asLong();

        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email));

        User created = userRepository.findById(createdId).orElseThrow();
        assertEquals(sub, created.getGoogleSub());
        assertEquals("GOOGLE", created.getAuthProvider());
        assertNull(created.getPassword(), "Google-only accounts must never store a dummy password");

        // Password sign-in must be rejected for Google-only users without a password
        LoginRequest passwordAttempt = new LoginRequest();
        passwordAttempt.setUsername(email);
        passwordAttempt.setPassword("OAuth_Google_SecurePass123!");
        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(passwordAttempt)))
                .andExpect(status().isUnauthorized());

        // Returning Google user signs in via sub (even if email casing differs) without creating duplicates
        long countBefore = userRepository.count();
        when(googleTokenVerifier.verifyIdToken(eq("valid-id-token-returning"), eq(TEST_CLIENT_ID)))
                .thenReturn(new GoogleTokenVerifier.GoogleUserProfile(
                        sub,
                        email.toUpperCase(),
                        "Fresh Google User",
                        "https://lh3.googleusercontent.com/avatar1"));

        GoogleAuthRequest returningReq = new GoogleAuthRequest();
        returningReq.setCredential("valid-id-token-returning");
        mockMvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(returningReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(createdId))
                .andExpect(jsonPath("$.username").value(created.getUsername()));

        assertEquals(countBefore, userRepository.count());
    }

    @Test
    void existingEmailAccount_requiresExplicitLinking_rejectsWrongPasswordAndReplay_andWorksAfterPasswordReset() throws Exception {
        String email = "existing.owner@gmail.com";
        String initialPassword = "OldPassword@123";
        String resetPassword = "ResetNewPassword@999";
        String sub = "google-sub-owner-777";

        User existing = userRepository.save(User.builder()
                .username("existing_owner")
                .fullName("Existing Owner")
                .email(email)
                .password(passwordEncoder.encode(initialPassword))
                .authProvider("LOCAL")
                .role("USER")
                .build());
        Long originalId = existing.getId();
        long userCountBefore = userRepository.count();

        // 1. Reset password via Forgot Password flow
        ForgotPasswordRequest forgotReq = new ForgotPasswordRequest();
        forgotReq.setEmail(email);
        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(forgotReq)))
                .andExpect(status().isOk());

        ArgumentCaptor<SimpleMailMessage> mailCaptor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, times(1)).send(mailCaptor.capture());
        Matcher matcher = RESET_TOKEN_PATTERN.matcher(mailCaptor.getValue().getText());
        assertTrue(matcher.find());
        String resetToken = URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8);

        ResetPasswordRequest resetReq = new ResetPasswordRequest();
        resetReq.setToken(resetToken);
        resetReq.setNewPassword(resetPassword);
        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(resetReq)))
                .andExpect(status().isOk());

        // 2. Verify user can sign in with newly reset password
        LoginRequest newLogin = new LoginRequest();
        newLogin.setUsername(email);
        newLogin.setPassword(resetPassword);
        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(newLogin)))
                .andExpect(status().isOk());

        // 3. Google Sign-In with matching email must NOT auto-link -> returns 409 with single-use linkingToken
        when(googleTokenVerifier.verifyIdToken(eq("owner-google-id-token"), eq(TEST_CLIENT_ID)))
                .thenReturn(new GoogleTokenVerifier.GoogleUserProfile(
                        sub,
                        email,
                        "Existing Owner Google",
                        "https://lh3.googleusercontent.com/avatar-owner"));

        GoogleAuthRequest googleReq = new GoogleAuthRequest();
        googleReq.setCredential("owner-google-id-token");

        MvcResult conflictResult = mockMvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(googleReq)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.requiresLinking").value(true))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.linkingToken").isNotEmpty())
                .andReturn();

        String linkingToken = objectMapper.readTree(conflictResult.getResponse().getContentAsString())
                .get("linkingToken").asText();

        GoogleLinkToken storedLinkToken = linkTokenRepository
                .findByTokenHash(PasswordResetService.sha256Hex(linkingToken))
                .orElseThrow();
        assertNotEquals(linkingToken, storedLinkToken.getTokenHash());
        assertEquals(sub, storedLinkToken.getGoogleSub());
        assertEquals(originalId, storedLinkToken.getUser().getId());

        // 4. Wrong password must fail linking without linking googleSub
        GoogleLinkRequest wrongLinkReq = new GoogleLinkRequest();
        wrongLinkReq.setLinkingToken(linkingToken);
        wrongLinkReq.setPassword("WrongPassword!1");
        mockMvc.perform(post("/api/auth/google/link")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(wrongLinkReq)))
                .andExpect(status().isUnauthorized());

        assertNull(userRepository.findById(originalId).orElseThrow().getGoogleSub());

        // 5. Newly reset password explicitly links Google and preserves user ID & password
        GoogleLinkRequest validLinkReq = new GoogleLinkRequest();
        validLinkReq.setLinkingToken(linkingToken);
        validLinkReq.setPassword(resetPassword);
        mockMvc.perform(post("/api/auth/google/link")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validLinkReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.id").value(originalId))
                .andExpect(jsonPath("$.username").value("existing_owner"));

        User linkedUser = userRepository.findById(originalId).orElseThrow();
        assertEquals(sub, linkedUser.getGoogleSub());
        assertEquals("LINKED", linkedUser.getAuthProvider());
        assertTrue(passwordEncoder.matches(resetPassword, linkedUser.getPassword()));
        assertEquals(userCountBefore, userRepository.count());

        // 6. Replay of the same linkingToken must be rejected
        mockMvc.perform(post("/api/auth/google/link")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validLinkReq)))
                .andExpect(status().isBadRequest());

        // 7. Subsequent Google Sign-In succeeds directly via sub, and password login still works
        mockMvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(googleReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(originalId));

        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(newLogin)))
                .andExpect(status().isOk());
    }

    @Test
    void linkingToken_expiredOrLockedOutAfterRepeatedWrongPasswords_isRejected() throws Exception {
        String email = "lockout.user@gmail.com";
        userRepository.save(User.builder()
                .username("lockout_user")
                .fullName("Lockout User")
                .email(email)
                .password(passwordEncoder.encode("CorrectPass@123"))
                .authProvider("LOCAL")
                .role("USER")
                .build());

        when(googleTokenVerifier.verifyIdToken(eq("lockout-id-token"), eq(TEST_CLIENT_ID)))
                .thenReturn(new GoogleTokenVerifier.GoogleUserProfile(
                        "google-sub-lockout",
                        email,
                        "Lockout User",
                        ""));

        GoogleAuthRequest googleReq = new GoogleAuthRequest();
        googleReq.setCredential("lockout-id-token");

        MvcResult res = mockMvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(googleReq)))
                .andExpect(status().isConflict())
                .andReturn();

        String token = objectMapper.readTree(res.getResponse().getContentAsString())
                .get("linkingToken").asText();

        // 3 wrong password attempts invalidate the token
        GoogleLinkRequest badAttempt = new GoogleLinkRequest();
        badAttempt.setLinkingToken(token);
        badAttempt.setPassword("WrongPass!999");

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/auth/google/link")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(badAttempt)))
                    .andExpect(status().isUnauthorized());
        }

        // Even with the right password afterwards, invalidated token is rejected
        GoogleLinkRequest validAfterLockout = new GoogleLinkRequest();
        validAfterLockout.setLinkingToken(token);
        validAfterLockout.setPassword("CorrectPass@123");
        mockMvc.perform(post("/api/auth/google/link")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validAfterLockout)))
                .andExpect(status().isBadRequest());

        // Also verify expired token rejection directly
        MvcResult res2 = mockMvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(googleReq)))
                .andExpect(status().isConflict())
                .andReturn();
        String token2 = objectMapper.readTree(res2.getResponse().getContentAsString())
                .get("linkingToken").asText();
        GoogleLinkToken stored2 = linkTokenRepository.findByTokenHash(PasswordResetService.sha256Hex(token2)).orElseThrow();
        stored2.setExpiresAt(Instant.now().minusSeconds(10));
        linkTokenRepository.save(stored2);

        GoogleLinkRequest expiredReq = new GoogleLinkRequest();
        expiredReq.setLinkingToken(token2);
        expiredReq.setPassword("CorrectPass@123");
        mockMvc.perform(post("/api/auth/google/link")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(expiredReq)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void googleSignIn_withInvalidTokenOrIncorrectAudience_returnsUnauthorized() throws Exception {
        when(googleTokenVerifier.verifyIdToken(eq("bad-token"), eq(TEST_CLIENT_ID)))
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired Google credential."));

        GoogleAuthRequest request = new GoogleAuthRequest();
        request.setCredential("bad-token");

        mockMvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid or expired Google credential."));

        // Real verifier rejects malformed / non-Google JWT tokens as 401
        GoogleTokenVerifier realVerifier = new GoogleTokenVerifier();
        ResponseStatusException realEx = assertThrows(
                ResponseStatusException.class,
                () -> realVerifier.verifyIdToken("not-a-valid-google-jwt", TEST_CLIENT_ID));
        assertEquals(HttpStatus.UNAUTHORIZED, realEx.getStatusCode());
    }

    @Test
    void googleSignIn_whenUnconfigured_returnsServiceUnavailable() {
        GoogleAuthService unconfiguredService = new GoogleAuthService(
                googleTokenVerifier,
                userRepository,
                linkTokenRepository,
                passwordEncoder,
                jwtUtil);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> unconfiguredService.authenticateWithGoogle("any-token"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());
    }

    @Test
    void googleUser_canCreateAndChangePasswordOnDashboardWithoutCurrentPassword() throws Exception {
        String sub = "google-sub-pwd-001";
        String email = "google.pwd.user@gmail.com";
        when(googleTokenVerifier.verifyIdToken(eq("pwd-id-token"), eq(TEST_CLIENT_ID)))
                .thenReturn(new GoogleTokenVerifier.GoogleUserProfile(
                        sub,
                        email,
                        "Google Password User",
                        ""));

        GoogleAuthRequest googleReq = new GoogleAuthRequest();
        googleReq.setCredential("pwd-id-token");

        MvcResult loginResult = mockMvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(googleReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasPassword").value(false))
                .andExpect(jsonPath("$.authProvider").value("GOOGLE"))
                .andReturn();

        String jwt = objectMapper.readTree(loginResult.getResponse().getContentAsString()).get("token").asText();

        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasPassword").value(false))
                .andExpect(jsonPath("$.authProvider").value("GOOGLE"));

        // 1. Create initial password
        ChangePasswordRequest createReq = new ChangePasswordRequest();
        createReq.setNewPassword("FirstCreatedPass@123");
        mockMvc.perform(post("/api/users/me/password")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasPassword").value(true))
                .andExpect(jsonPath("$.authProvider").value("LINKED"));

        // Email + newly created password login works
        LoginRequest createdLogin = new LoginRequest();
        createdLogin.setUsername(email);
        createdLogin.setPassword("FirstCreatedPass@123");
        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createdLogin)))
                .andExpect(status().isOk());

        // 2. Unauthenticated password change must be rejected
        ChangePasswordRequest unauthChange = new ChangePasswordRequest();
        unauthChange.setNewPassword("SecondUpdatedPass@456");
        mockMvc.perform(post("/api/users/me/password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(unauthChange)))
                .andExpect(status().isForbidden());

        // 3. Authenticated user updates password directly without needing currentPassword
        ChangePasswordRequest validChange = new ChangePasswordRequest();
        validChange.setNewPassword("SecondUpdatedPass@456");
        mockMvc.perform(post("/api/users/me/password")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validChange)))
                .andExpect(status().isOk());

        // Old password rejected, new password accepted
        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createdLogin)))
                .andExpect(status().isUnauthorized());

        LoginRequest updatedLogin = new LoginRequest();
        updatedLogin.setUsername(email);
        updatedLogin.setPassword("SecondUpdatedPass@456");
        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updatedLogin)))
                .andExpect(status().isOk());
    }
}
