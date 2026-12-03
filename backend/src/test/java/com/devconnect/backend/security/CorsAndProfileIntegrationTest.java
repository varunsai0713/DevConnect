package com.devconnect.backend.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "app.cors.allowed-origins=http://localhost:3000,https://example-hosting-origin.web.app",
        "app.websocket.allowed-origins=http://localhost:3000,https://example-hosting-origin.web.app"
})
public class CorsAndProfileIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void preflightCors_allowsConfiguredLocalAndProductionOrigins_andRejectsUnlistedOrigin() throws Exception {
        mockMvc.perform(options("/api/auth/google")
                        .header("Origin", "http://localhost:3000")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:3000"));

        mockMvc.perform(options("/api/auth/google")
                        .header("Origin", "https://example-hosting-origin.web.app")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://example-hosting-origin.web.app"));

        mockMvc.perform(options("/api/auth/google")
                        .header("Origin", "https://untrusted-origin.example")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden());
    }
}
