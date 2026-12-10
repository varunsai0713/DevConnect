package com.devconnect.backend.people;

import com.devconnect.backend.dto.DirectMessageRequest;
import com.devconnect.backend.dto.LoginRequest;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.DirectMessageAttachmentRepository;
import com.devconnect.backend.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "app.attachments.max-image-bytes=2048",
    "app.attachments.max-document-bytes=4096"
})
public class AttachmentSecurityIntegrationTest {

    private static final byte[] MINIMAL_PNG = new byte[]{
        (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
    };

    private static final byte[] MINIMAL_PDF = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\n%%EOF"
            .getBytes(StandardCharsets.UTF_8);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private DirectMessageAttachmentRepository attachmentRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    private User alice;
    private User bob;
    private User charlie;
    private String aliceJwt;
    private String bobJwt;
    private String charlieJwt;
    private long conversationId;

    @BeforeEach
    void setUp() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        alice = createUser("att_a_" + suffix);
        bob = createUser("att_b_" + suffix);
        charlie = createUser("att_c_" + suffix);

        aliceJwt = signIn("att_a_" + suffix);
        bobJwt = signIn("att_b_" + suffix);
        charlieJwt = signIn("att_c_" + suffix);

        long reqId = objectMapper.readTree(
                mockMvc.perform(post("/api/connections/requests/" + bob.getId())
                                .header("Authorization", "Bearer " + aliceJwt))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(post("/api/connections/requests/" + reqId + "/accept")
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk());

        conversationId = objectMapper.readTree(
                mockMvc.perform(post("/api/messages/conversations/with/" + bob.getId())
                                .header("Authorization", "Bearer " + aliceJwt))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString()).get("id").asLong();
    }

    private User createUser(String username) {
        return userRepository.save(User.builder()
                .username(username)
                .fullName(username)
                .email(username + "@devconnect.local")
                .password(passwordEncoder.encode("StrongPass@123"))
                .role("USER")
                .build());
    }

    private String signIn(String username) throws Exception {
        LoginRequest req = new LoginRequest();
        req.setUsername(username);
        req.setPassword("StrongPass@123");
        MvcResult res = mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    void uploadSendAndDownloadAttachments_imageAndDocumentOnlyMessages_succeedsForParticipantsAndBlocksOutsiders() throws Exception {
        // 1. Image upload with unsafe traversal filename gets sanitized & stored under opaque UUID key
        MockMultipartFile pngFile = new MockMultipartFile(
                "file",
                "../../secret/../architecture.png",
                "image/png",
                MINIMAL_PNG);

        MvcResult imgUploadRes = mockMvc.perform(multipart("/api/messages/conversations/" + conversationId + "/attachments")
                        .file(pngFile)
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.category").value("IMAGE"))
                .andExpect(jsonPath("$.fileExtension").value("png"))
                .andExpect(jsonPath("$.originalFilename").value("architecture.png"))
                .andReturn();

        long pngId = objectMapper.readTree(imgUploadRes.getResponse().getContentAsString()).get("id").asLong();
        var persistedAtt = attachmentRepository.findById(pngId).orElseThrow();
        assertFalse(persistedAtt.getStorageObjectKey().contains("architecture.png"),
                "Storage object key must be opaque UUID, never raw user filename");
        assertTrue(persistedAtt.getStorageObjectKey().startsWith("dm-attachments/conv-" + conversationId + "/"));

        // 2. Send attachment WITHOUT caption text (WhatsApp-style media only)
        DirectMessageRequest imageOnlyMsg = DirectMessageRequest.builder()
                .content("")
                .clientMessageId("img-only-" + UUID.randomUUID())
                .attachmentIds(List.of(pngId))
                .build();

        mockMvc.perform(post("/api/messages/conversations/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + aliceJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(imageOnlyMsg)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attachments.length()").value(1))
                .andExpect(jsonPath("$.attachments[0].id").value(pngId));

        // 3. Reusing already-sent attachment in a DIFFERENT message must fail with 409 Conflict
        DirectMessageRequest reuseAttempt = DirectMessageRequest.builder()
                .content("Trying to replay same attachment")
                .clientMessageId("img-replay-" + UUID.randomUUID())
                .attachmentIds(List.of(pngId))
                .build();
        mockMvc.perform(post("/api/messages/conversations/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + aliceJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reuseAttempt)))
                .andExpect(status().isConflict());

        // 4. Document upload + text caption
        MockMultipartFile pdfFile = new MockMultipartFile(
                "file",
                "roadmap.pdf",
                "application/pdf",
                MINIMAL_PDF);
        long pdfId = objectMapper.readTree(
                mockMvc.perform(multipart("/api/messages/conversations/" + conversationId + "/attachments")
                                .file(pdfFile)
                                .header("Authorization", "Bearer " + aliceJwt))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.category").value("DOCUMENT"))
                        .andReturn().getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(post("/api/messages/conversations/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + aliceJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(DirectMessageRequest.builder()
                                .content("Updated roadmap attached")
                                .clientMessageId("doc-msg-" + UUID.randomUUID())
                                .attachmentIds(List.of(pdfId))
                                .build())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attachments[0].originalFilename").value("roadmap.pdf"));

        // 5. Recipient Bob downloads attachment with JWT -> succeeds
        MvcResult bobDownload = mockMvc.perform(get("/api/messages/attachments/" + pdfId + "/download")
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn();
        assertArrayEquals(MINIMAL_PDF, bobDownload.getResponse().getContentAsByteArray());

        // 6. Unauthorized outsider Charlie & unauthenticated user are blocked (403)
        mockMvc.perform(get("/api/messages/attachments/" + pdfId + "/download")
                        .header("Authorization", "Bearer " + charlieJwt))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/messages/attachments/" + pdfId + "/download"))
                .andExpect(status().isForbidden());
    }

    @Test
    void uploadValidation_rejectsExecutablesSpoofedFilesAndOversizedUploads() throws Exception {
        // 1. Blocked executable extension
        MockMultipartFile exeFile = new MockMultipartFile(
                "file", "payload.exe", "application/octet-stream", new byte[]{0x4D, 0x5A, 0x00, 0x01});
        mockMvc.perform(multipart("/api/messages/conversations/" + conversationId + "/attachments")
                        .file(exeFile)
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isBadRequest());

        // 2. Spoofed .png containing Windows MZ executable header
        MockMultipartFile spoofedPng = new MockMultipartFile(
                "file", "fake.png", "image/png", new byte[]{0x4D, 0x5A, 0x00, 0x01, 0x02, 0x03, 0x04, 0x05});
        mockMvc.perform(multipart("/api/messages/conversations/" + conversationId + "/attachments")
                        .file(spoofedPng)
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isBadRequest());

        // 3. Oversized image exceeds configured max-image-bytes (2048 in test properties) -> 413
        byte[] oversizedPng = new byte[3000];
        System.arraycopy(MINIMAL_PNG, 0, oversizedPng, 0, MINIMAL_PNG.length);
        MockMultipartFile hugePng = new MockMultipartFile(
                "file", "large.png", "image/png", oversizedPng);
        mockMvc.perform(multipart("/api/messages/conversations/" + conversationId + "/attachments")
                        .file(hugePng)
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isPayloadTooLarge());

        // 4. Outsider Charlie cannot upload into Alice<->Bob conversation
        MockMultipartFile outsiderDoc = new MockMultipartFile(
                "file", "notes.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/messages/conversations/" + conversationId + "/attachments")
                        .file(outsiderDoc)
                        .header("Authorization", "Bearer " + charlieJwt))
                .andExpect(status().isForbidden());
    }

    @Test
    void cancelPendingAttachment_allowsUploaderBeforeSend_andPreventsNonUploader() throws Exception {
        MockMultipartFile doc = new MockMultipartFile(
                "file", "draft.txt", "text/plain", "draft contents".getBytes(StandardCharsets.UTF_8));
        JsonNode uploaded = objectMapper.readTree(
                mockMvc.perform(multipart("/api/messages/conversations/" + conversationId + "/attachments")
                                .file(doc)
                                .header("Authorization", "Bearer " + aliceJwt))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
        long attId = uploaded.get("id").asLong();

        // Bob cannot delete Alice's pending staged attachment
        mockMvc.perform(delete("/api/messages/conversations/" + conversationId + "/attachments/" + attId)
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isForbidden());

        // Alice cancels before sending
        mockMvc.perform(delete("/api/messages/conversations/" + conversationId + "/attachments/" + attId)
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));

        assertTrue(attachmentRepository.findById(attId).isEmpty());
    }
}
