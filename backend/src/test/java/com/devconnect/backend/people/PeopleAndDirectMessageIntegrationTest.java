package com.devconnect.backend.people;

import com.devconnect.backend.dto.DirectMessageRequest;
import com.devconnect.backend.dto.LoginRequest;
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

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class PeopleAndDirectMessageIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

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

    @BeforeEach
    void setUp() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        alice = createUser("alice_" + suffix, "Alice Dev", "alice_" + suffix + "@devconnect.local", "google-sub-a-" + suffix);
        bob = createUser("bobby_" + suffix, "Bob Builder", "bob_" + suffix + "@devconnect.local", null);
        charlie = createUser("charlie_" + suffix, "Charlie Ops", "charlie_" + suffix + "@devconnect.local", null);

        aliceJwt = signInAndGetJwt(alice.getUsername(), "StrongPass@123");
        bobJwt = signInAndGetJwt(bob.getUsername(), "StrongPass@123");
        charlieJwt = signInAndGetJwt(charlie.getUsername(), "StrongPass@123");
    }

    private User createUser(String username, String fullName, String email, String googleSub) {
        return userRepository.save(User.builder()
                .username(username)
                .fullName(fullName)
                .email(email)
                .password(passwordEncoder.encode("StrongPass@123"))
                .googleSub(googleSub)
                .authProvider(googleSub != null ? "LINKED" : "LOCAL")
                .role("USER")
                .bio("Building distributed systems")
                .skills(List.of("Java", "Spring Boot"))
                .build());
    }

    private String signInAndGetJwt(String username, String password) throws Exception {
        LoginRequest req = new LoginRequest();
        req.setUsername(username);
        req.setPassword(password);
        MvcResult res = mockMvc.perform(post("/api/auth/signin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    void searchUsers_caseInsensitivePartialMatch_excludesCurrentUserAndSensitiveFields() throws Exception {
        // Partial, case-insensitive match for bob's username should find bob and exclude alice
        String bobPrefix = bob.getUsername().substring(0, 5).toUpperCase();

        MvcResult result = mockMvc.perform(get("/api/people/search")
                        .param("query", bobPrefix)
                        .param("page", "0")
                        .param("size", "10")
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        JsonNode content = objectMapper.readTree(body).get("content");

        assertTrue(content.size() >= 1);
        boolean foundBob = false;
        for (JsonNode item : content) {
            assertNotEquals(alice.getId(), item.get("id").asLong(), "Current user must be excluded from search");
            assertNull(item.get("email"), "Public search must not expose email");
            assertNull(item.get("password"), "Public search must not expose password");
            assertNull(item.get("googleSub"), "Public search must not expose googleSub");
            if (item.get("id").asLong() == bob.getId()) {
                foundBob = true;
                assertEquals("Bob Builder", item.get("fullName").asText());
                assertEquals("NONE", item.get("connectionStatus").asText());
            }
        }
        assertTrue(foundBob, "Partial case-insensitive search should match target user");

        // Searching with own full username should exclude self
        MvcResult selfSearch = mockMvc.perform(get("/api/people/search")
                        .param("query", alice.getUsername())
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andReturn();
        for (JsonNode item : objectMapper.readTree(selfSearch.getResponse().getContentAsString()).get("content")) {
            assertNotEquals(alice.getId(), item.get("id").asLong());
        }
    }

    @Test
    void publicProfile_excludesSensitiveFields_andUnauthenticatedAccessIsRejected() throws Exception {
        mockMvc.perform(get("/api/people/" + alice.getId()))
                .andExpect(status().isForbidden());

        MvcResult res = mockMvc.perform(get("/api/people/" + alice.getId())
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(alice.getUsername()))
                .andExpect(jsonPath("$.fullName").value("Alice Dev"))
                .andReturn();

        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        assertNull(json.get("email"));
        assertNull(json.get("password"));
        assertNull(json.get("googleSub"));
    }

    @Test
    void connectionRequestLifecycle_enforcesAllRulesAndPreventsDuplicatesOrSelfRequests() throws Exception {
        // 1. Self request must fail
        mockMvc.perform(post("/api/connections/requests/" + alice.getId())
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isBadRequest());

        // 2. Alice sends request to Bob
        MvcResult sentRes = mockMvc.perform(post("/api/connections/requests/" + bob.getId())
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        long reqId1 = objectMapper.readTree(sentRes.getResponse().getContentAsString()).get("id").asLong();

        // 3. Duplicate outgoing request blocked (409)
        mockMvc.perform(post("/api/connections/requests/" + bob.getId())
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isConflict());

        // 4. Reverse request from Bob while pending blocked (409)
        mockMvc.perform(post("/api/connections/requests/" + alice.getId())
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isConflict());

        // 5. Charlie cannot accept or cancel Alice->Bob request (403)
        mockMvc.perform(post("/api/connections/requests/" + reqId1 + "/accept")
                        .header("Authorization", "Bearer " + charlieJwt))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/connections/requests/" + reqId1 + "/cancel")
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isForbidden());

        // 6. Alice cancels outgoing request -> Bob rejects or Alice resends
        mockMvc.perform(post("/api/connections/requests/" + reqId1 + "/cancel")
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // 7. Alice sends again -> Bob rejects
        MvcResult sentRes2 = mockMvc.perform(post("/api/connections/requests/" + bob.getId())
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andReturn();
        long reqId2 = objectMapper.readTree(sentRes2.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(post("/api/connections/requests/" + reqId2 + "/reject")
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        // 8. Bob sends request to Alice -> Alice sees incoming and accepts
        MvcResult sentRes3 = mockMvc.perform(post("/api/connections/requests/" + alice.getId())
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk())
                .andReturn();
        long reqId3 = objectMapper.readTree(sentRes3.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(get("/api/connections/requests/incoming")
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(reqId3));

        mockMvc.perform(post("/api/connections/requests/" + reqId3 + "/accept")
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        // 9. Both appear in /api/connections and duplicate request between connected users is rejected
        mockMvc.perform(get("/api/connections")
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(bob.getId()))
                .andExpect(jsonPath("$[0].connectionStatus").value("CONNECTED"));

        mockMvc.perform(post("/api/connections/requests/" + bob.getId())
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isConflict());
    }

    @Test
    void directMessaging_requiresAcceptedConnection_enforcesParticipantIsolation_andTracksReadState() throws Exception {
        // 1. Unconnected users cannot open a direct conversation
        mockMvc.perform(post("/api/messages/conversations/with/" + bob.getId())
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isForbidden());

        // Connect Alice and Bob
        MvcResult reqRes = mockMvc.perform(post("/api/connections/requests/" + bob.getId())
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andReturn();
        long reqId = objectMapper.readTree(reqRes.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(post("/api/connections/requests/" + reqId + "/accept")
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk());

        // 2. Open conversation (idempotent if called by Bob too)
        MvcResult convRes = mockMvc.perform(post("/api/messages/conversations/with/" + bob.getId())
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.peer.id").value(bob.getId()))
                .andReturn();
        long convId = objectMapper.readTree(convRes.getResponse().getContentAsString()).get("id").asLong();

        MvcResult convResBob = mockMvc.perform(post("/api/messages/conversations/with/" + alice.getId())
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(convId, objectMapper.readTree(convResBob.getResponse().getContentAsString()).get("id").asLong());

        // 3. Unauthorized outsider (Charlie) cannot read, send, or mark-read by guessing conversationId
        mockMvc.perform(get("/api/messages/conversations/" + convId + "/messages")
                        .header("Authorization", "Bearer " + charlieJwt))
                .andExpect(status().isForbidden());

        DirectMessageRequest outsiderMsg = DirectMessageRequest.builder()
                .content("Sneaky message")
                .clientMessageId("outsider-1")
                .build();
        mockMvc.perform(post("/api/messages/conversations/" + convId + "/messages")
                        .header("Authorization", "Bearer " + charlieJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(outsiderMsg)))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/messages/conversations/" + convId + "/read")
                        .header("Authorization", "Bearer " + charlieJwt))
                .andExpect(status().isForbidden());

        // 4. Alice sends sanitized message -> persisted and unread for Bob
        DirectMessageRequest msg1 = DirectMessageRequest.builder()
                .content("<b>Hello Bob!</b> Let's collaborate.")
                .clientMessageId("alice-msg-1")
                .build();
        mockMvc.perform(post("/api/messages/conversations/" + convId + "/messages")
                        .header("Authorization", "Bearer " + aliceJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(msg1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senderId").value(alice.getId()))
                .andExpect(jsonPath("$.content").value("Hello Bob! Let's collaborate."))
                .andExpect(jsonPath("$.read").value(false));

        // Duplicate clientMessageId is deduplicated cleanly
        mockMvc.perform(post("/api/messages/conversations/" + convId + "/messages")
                        .header("Authorization", "Bearer " + aliceJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(msg1)))
                .andExpect(status().isOk());

        // Bob sees unread count = 1, Alice sees unread count = 0
        mockMvc.perform(get("/api/messages/unread-count")
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(1));

        mockMvc.perform(get("/api/messages/unread-count")
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0));

        // Bob's conversation list shows latest message preview & unread count
        mockMvc.perform(get("/api/messages/conversations")
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(convId))
                .andExpect(jsonPath("$[0].lastMessagePreview").value("Hello Bob! Let's collaborate."))
                .andExpect(jsonPath("$[0].unreadCount").value(1));

        // 5. Bob retrieves messages and marks conversation as read -> unread count drops to 0 and read=true persisted
        MvcResult historyRes = mockMvc.perform(get("/api/messages/conversations/" + convId + "/messages")
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].content").value("Hello Bob! Let's collaborate."))
                .andReturn();

        // Verify ISO-8601 UTC timestamp with trailing 'Z'
        String createdAtStr = objectMapper.readTree(historyRes.getResponse().getContentAsString())
                .get(0).get("createdAt").asText();
        assertTrue(createdAtStr.endsWith("Z"), "createdAt must serialize as ISO-8601 UTC with 'Z', got: " + createdAtStr);
        assertNotNull(Instant.parse(createdAtStr));

        mockMvc.perform(post("/api/messages/conversations/" + convId + "/read")
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markedCount").value(1))
                .andExpect(jsonPath("$.totalUnreadCount").value(0));

        mockMvc.perform(get("/api/messages/conversations/" + convId + "/messages")
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].read").value(true));
    }

    @Test
    void conversationSwitchingAndMissedMessageDeltaSync_retrievesOnlyMissedMessagesWithoutDuplicates() throws Exception {
        // Connect Alice <-> Bob AND Alice <-> Charlie
        long reqBob = objectMapper.readTree(
                mockMvc.perform(post("/api/connections/requests/" + bob.getId())
                                .header("Authorization", "Bearer " + aliceJwt))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString()).get("id").asLong();
        mockMvc.perform(post("/api/connections/requests/" + reqBob + "/accept")
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk());

        long reqCharlie = objectMapper.readTree(
                mockMvc.perform(post("/api/connections/requests/" + charlie.getId())
                                .header("Authorization", "Bearer " + aliceJwt))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString()).get("id").asLong();
        mockMvc.perform(post("/api/connections/requests/" + reqCharlie + "/accept")
                        .header("Authorization", "Bearer " + charlieJwt))
                .andExpect(status().isOk());

        long convAB = objectMapper.readTree(
                mockMvc.perform(post("/api/messages/conversations/with/" + bob.getId())
                                .header("Authorization", "Bearer " + aliceJwt))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString()).get("id").asLong();
        long convAC = objectMapper.readTree(
                mockMvc.perform(post("/api/messages/conversations/with/" + charlie.getId())
                                .header("Authorization", "Bearer " + aliceJwt))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString()).get("id").asLong();

        // Send initial message to Bob, empty conversation for Charlie
        long firstMsgId = objectMapper.readTree(
                mockMvc.perform(post("/api/messages/conversations/" + convAB + "/messages")
                                .header("Authorization", "Bearer " + aliceJwt)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(
                                        DirectMessageRequest.builder().content("Msg 1 for Bob").clientMessageId("sw-1").build())))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString()).get("id").asLong();

        // Switching to Charlie returns empty list cleanly
        mockMvc.perform(get("/api/messages/conversations/" + convAC + "/messages")
                        .header("Authorization", "Bearer " + aliceJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // While Bob is away / switched away, Alice sends two more messages
        mockMvc.perform(post("/api/messages/conversations/" + convAB + "/messages")
                        .header("Authorization", "Bearer " + aliceJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                DirectMessageRequest.builder().content("Msg 2 for Bob").clientMessageId("sw-2").build())))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/messages/conversations/" + convAB + "/messages")
                        .header("Authorization", "Bearer " + aliceJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                DirectMessageRequest.builder().content("Msg 3 for Bob").clientMessageId("sw-3").build())))
                .andExpect(status().isOk());

        // Switching back / syncing missed messages with ?after=firstMsgId fetches only Msg 2 and Msg 3 in order
        mockMvc.perform(get("/api/messages/conversations/" + convAB + "/messages")
                        .param("after", String.valueOf(firstMsgId))
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].content").value("Msg 2 for Bob"))
                .andExpect(jsonPath("$[1].content").value("Msg 3 for Bob"));
    }
}
