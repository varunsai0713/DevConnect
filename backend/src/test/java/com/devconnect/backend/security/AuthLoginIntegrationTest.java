package com.devconnect.backend.security;

import com.devconnect.backend.dto.LoginRequest;
import com.devconnect.backend.dto.SignupRequest;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class AuthLoginIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    private static final String EXISTING_USERNAME = "auth_existing_user";
    private static final String EXISTING_EMAIL = "auth_existing@devconnect.local";
    private static final String EXISTING_PASSWORD = "StrongPassword@123";

    @BeforeEach
    void setUp() {
        if (!userRepository.existsByUsername(EXISTING_USERNAME)) {
            userRepository.save(User.builder()
                    .username(EXISTING_USERNAME)
                    .fullName("Auth Existing User")
                    .email(EXISTING_EMAIL)
                    .password(passwordEncoder.encode(EXISTING_PASSWORD))
                    .role("USER")
                    .build());
        }
    }

    @Test
    void existingAccount_canSignInWithEmailAndAccessProfile() throws Exception {
        LoginRequest req = new LoginRequest();
        req.setUsername(EXISTING_EMAIL);
        req.setPassword(EXISTING_PASSWORD);

        MvcResult result = mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.username").value(EXISTING_USERNAME))
                .andExpect(jsonPath("$.email").value(EXISTING_EMAIL))
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        String jwt = body.get("token").asText();

        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(EXISTING_USERNAME))
                .andExpect(jsonPath("$.email").value(EXISTING_EMAIL));
    }

    @Test
    void existingAccount_canSignInWithUsernameAndCaseInsensitiveEmail() throws Exception {
        LoginRequest usernameReq = new LoginRequest();
        usernameReq.setUsername(EXISTING_USERNAME);
        usernameReq.setPassword(EXISTING_PASSWORD);

        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(usernameReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.username").value(EXISTING_USERNAME));

        LoginRequest upperEmailReq = new LoginRequest();
        upperEmailReq.setUsername(EXISTING_EMAIL.toUpperCase());
        upperEmailReq.setPassword(EXISTING_PASSWORD);

        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(upperEmailReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.email").value(EXISTING_EMAIL));
    }

    @Test
    void signupThenSignin_succeedsWithBothEmailAndUsername() throws Exception {
        SignupRequest signup = new SignupRequest();
        signup.setUsername("fresh_auth_user");
        signup.setFullName("Fresh Auth User");
        signup.setEmail("fresh_auth@devconnect.local");
        signup.setPassword("FreshPass@999");

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(signup)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());

        LoginRequest emailLogin = new LoginRequest();
        emailLogin.setUsername("fresh_auth@devconnect.local");
        emailLogin.setPassword("FreshPass@999");

        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(emailLogin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("fresh_auth_user"));

        LoginRequest usernameLogin = new LoginRequest();
        usernameLogin.setUsername("fresh_auth_user");
        usernameLogin.setPassword("FreshPass@999");

        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(usernameLogin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("fresh_auth@devconnect.local"));
    }

    @Test
    void incorrectPassword_isRejectedWith401() throws Exception {
        LoginRequest badEmailLogin = new LoginRequest();
        badEmailLogin.setUsername(EXISTING_EMAIL);
        badEmailLogin.setPassword("WrongPassword@123");

        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badEmailLogin)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid username/email or password."));

        LoginRequest badUsernameLogin = new LoginRequest();
        badUsernameLogin.setUsername(EXISTING_USERNAME);
        badUsernameLogin.setPassword("WrongPassword@123");

        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badUsernameLogin)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid username/email or password."));
    }

    @Test
    void unregisteredEmail_isRejectedAndDoesNotCreateUser() throws Exception {
        long usersBefore = userRepository.count();

        LoginRequest unknown = new LoginRequest();
        unknown.setUsername("nobody_unknown@devconnect.local");
        unknown.setPassword("SomePass@123");

        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(unknown)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid username/email or password."));

        assertEquals(usersBefore, userRepository.count());
        assertFalse(userRepository.existsByEmail("nobody_unknown@devconnect.local"));
    }

    @Test
    void duplicateEmailWithDifferentCasing_isRejectedAndWhitespaceLoginSucceeds() throws Exception {
        SignupRequest duplicateEmailSignup = new SignupRequest();
        duplicateEmailSignup.setUsername("unique_case_user");
        duplicateEmailSignup.setFullName("Duplicate Case User");
        duplicateEmailSignup.setEmail("  AUTH_EXISTING@DEVCONNECT.LOCAL  ");
        duplicateEmailSignup.setPassword("StrongPassword@123");

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(duplicateEmailSignup)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Error: Email is already in use!"));

        LoginRequest paddedLogin = new LoginRequest();
        paddedLogin.setUsername("  " + EXISTING_EMAIL.toUpperCase() + "  ");
        paddedLogin.setPassword(EXISTING_PASSWORD);

        mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(paddedLogin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.email").value(EXISTING_EMAIL));
    }
}
