package com.devconnect.backend.people;

import com.devconnect.backend.dto.DirectConversationResponse;
import com.devconnect.backend.dto.DirectMessageRequest;
import com.devconnect.backend.dto.DirectMessageResponse;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.UserRepository;
import com.devconnect.backend.security.JwtUtil;
import com.devconnect.backend.service.ConnectionService;
import com.devconnect.backend.service.DirectMessageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.time.Instant;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public class DirectMessageWebSocketIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private DirectMessageService directMessageService;

    @Autowired
    private JwtUtil jwtUtil;

    private User alice;
    private User bob;
    private User eve;
    private Long conversationId;
    private String aliceJwt;
    private String bobJwt;
    private String eveJwt;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        alice = createUser("ws_dm_alice_" + suffix);
        bob = createUser("ws_dm_bob_" + suffix);
        eve = createUser("ws_dm_eve_" + suffix);

        var req = connectionService.sendRequest(bob.getId(), alice.getUsername());
        connectionService.acceptRequest(req.id(), bob.getUsername());
        DirectConversationResponse conv = directMessageService.openOrCreateConversation(bob.getId(), alice.getUsername());
        conversationId = conv.id();

        aliceJwt = generateJwt(alice.getUsername());
        bobJwt = generateJwt(bob.getUsername());
        eveJwt = generateJwt(eve.getUsername());
    }

    private User createUser(String username) {
        return userRepository.save(User.builder()
                .username(username)
                .fullName(username)
                .email(username + "@devconnect.local")
                .password(passwordEncoder.encode("Pass@123"))
                .role("USER")
                .build());
    }

    private String generateJwt(String username) {
        var auth = new UsernamePasswordAuthenticationToken(
                org.springframework.security.core.userdetails.User
                        .withUsername(username)
                        .password("")
                        .authorities(Collections.singletonList(new SimpleGrantedAuthority("ROLE_USER")))
                        .build(),
                null,
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_USER")));
        return jwtUtil.generateJwtToken(auth);
    }

    private WebSocketStompClient createStompClient() {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        MappingJackson2MessageConverter converter = new MappingJackson2MessageConverter();
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        converter.setObjectMapper(mapper);
        client.setMessageConverter(converter);
        return client;
    }

    private StompHeaders connectHeaders(String jwt) {
        StompHeaders headers = new StompHeaders();
        headers.add("Authorization", "Bearer " + jwt);
        return headers;
    }

    @Test
    void connectedUsers_exchangeRealTimeDirectMessages_whileUnauthorizedOutsiderIsBlocked() throws Exception {
        String wsUrl = "ws://127.0.0.1:" + port + "/ws";

        CompletableFuture<DirectMessageResponse> bobReceived = new CompletableFuture<>();
        CompletableFuture<DirectMessageResponse> eveReceived = new CompletableFuture<>();

        WebSocketStompClient bobClient = createStompClient();
        StompSession bobSession = bobClient.connectAsync(
                wsUrl, new WebSocketHttpHeaders(), connectHeaders(bobJwt), new StompSessionHandlerAdapter() {}
        ).get(10, TimeUnit.SECONDS);

        bobSession.subscribe("/topic/dm/" + conversationId, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return DirectMessageResponse.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                bobReceived.complete((DirectMessageResponse) payload);
            }
        });

        // Eve (non-participant) attempts to subscribe to Alice<->Bob DM topic
        WebSocketStompClient eveClient = createStompClient();
        StompSession eveSession = eveClient.connectAsync(
                wsUrl, new WebSocketHttpHeaders(), connectHeaders(eveJwt), new StompSessionHandlerAdapter() {}
        ).get(10, TimeUnit.SECONDS);

        eveSession.subscribe("/topic/dm/" + conversationId, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return DirectMessageResponse.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                eveReceived.complete((DirectMessageResponse) payload);
            }
        });

        // Alice connects and sends a real-time DM
        WebSocketStompClient aliceClient = createStompClient();
        StompSession aliceSession = aliceClient.connectAsync(
                wsUrl, new WebSocketHttpHeaders(), connectHeaders(aliceJwt), new StompSessionHandlerAdapter() {}
        ).get(10, TimeUnit.SECONDS);

        Thread.sleep(300);

        DirectMessageRequest request = DirectMessageRequest.builder()
                .content("Real-time private hello!")
                .clientMessageId("ws-dm-" + UUID.randomUUID())
                .build();
        aliceSession.send("/app/dm/" + conversationId + "/send", request);

        DirectMessageResponse delivered = bobReceived.get(10, TimeUnit.SECONDS);
        assertNotNull(delivered);
        assertEquals(conversationId, delivered.getConversationId());
        assertEquals(alice.getId(), delivered.getSenderId());
        assertEquals("Real-time private hello!", delivered.getContent());

        // Ensure Eve never received any message on the private topic
        assertFalse(eveReceived.isDone(), "Unauthorized user must not receive private DM frames");
        assertNotNull(delivered.getCreatedAt(), "Delivered WebSocket message must include UTC timestamp");

        // Simulate Bob disconnecting, missing a message sent while offline, syncing via ?after=,
        // then reconnecting and verifying raw JSON STOMP createdAt ISO-8601 UTC serialization
        if (bobSession.isConnected()) bobSession.disconnect();

        var sentWhileOffline = directMessageService.sendMessage(
                conversationId,
                DirectMessageRequest.builder()
                        .content("Missed while offline")
                        .clientMessageId("offline-" + UUID.randomUUID())
                        .build(),
                alice.getUsername());
        var missedList = directMessageService.getMessages(
                conversationId, null, delivered.getId(), 50, bob.getUsername());
        assertTrue(missedList.stream().anyMatch(m -> m.getId().equals(sentWhileOffline.payload().getId())));

        CompletableFuture<JsonNode> reconnectedJson = new CompletableFuture<>();
        StompSession bobReconnectedSession = createStompClient().connectAsync(
                wsUrl, new WebSocketHttpHeaders(), connectHeaders(bobJwt), new StompSessionHandlerAdapter() {}
        ).get(10, TimeUnit.SECONDS);

        bobReconnectedSession.subscribe("/topic/dm/" + conversationId, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return JsonNode.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                reconnectedJson.complete((JsonNode) payload);
            }
        });
        Thread.sleep(300);

        DirectMessageRequest rawCheckReq = DirectMessageRequest.builder()
                .content("Verify UTC Z serialization")
                .clientMessageId("ws-dm-utc-" + UUID.randomUUID())
                .build();
        aliceSession.send("/app/dm/" + conversationId + "/send", rawCheckReq);

        JsonNode jsonFrame = reconnectedJson.get(10, TimeUnit.SECONDS);
        assertTrue(jsonFrame.get("createdAt").isTextual(), "createdAt must serialize as ISO-8601 text, not numeric timestamp");
        String createdAtText = jsonFrame.get("createdAt").asText();
        assertTrue(createdAtText.endsWith("Z"), "STOMP JSON createdAt must end in 'Z', got: " + createdAtText);
        assertNotNull(Instant.parse(createdAtText));

        if (bobReconnectedSession.isConnected()) bobReconnectedSession.disconnect();
        if (aliceSession.isConnected()) aliceSession.disconnect();
        if (eveSession.isConnected()) eveSession.disconnect();
    }
}
