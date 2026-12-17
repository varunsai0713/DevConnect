package com.devconnect.backend.people;

import com.devconnect.backend.dto.DirectMessageRequest;
import com.devconnect.backend.dto.LoginRequest;
import com.devconnect.backend.model.PushSubscription;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.PushSubscriptionRepository;
import com.devconnect.backend.repository.UserRepository;
import com.devconnect.backend.service.ConnectionService;
import com.devconnect.backend.service.DirectMessageService;
import com.devconnect.backend.service.WebPushDeliveryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import nl.martijndwars.webpush.Encoding;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import nl.martijndwars.webpush.Urgency;
import nl.martijndwars.webpush.Utils;
import org.apache.http.HttpResponse;
import org.apache.http.ProtocolVersion;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.StringEntity;
import org.apache.http.message.BasicHttpResponse;
import org.apache.http.message.BasicStatusLine;
import org.bouncycastle.jce.ECNamedCurveTable;
import org.bouncycastle.jce.interfaces.ECPrivateKey;
import org.bouncycastle.jce.interfaces.ECPublicKey;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Security;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class WebPushDeliveryAndSubscriptionIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PushSubscriptionRepository subscriptionRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private DirectMessageService directMessageService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @SpyBean
    private WebPushDeliveryService webPushDeliveryService;

    private User alice;
    private User bob;
    private String aliceJwt;
    private String bobJwt;
    private Long conversationId;

    @BeforeEach
    void setUp() throws Exception {
        if (Security.getProvider("BC") == null) {
            Security.addProvider(new BouncyCastleProvider());
        }

        String suffix = UUID.randomUUID().toString().substring(0, 6);
        alice = createUser("push_a_" + suffix, "Alice Sender");
        bob = createUser("push_b_" + suffix, "Bob Recipient");

        aliceJwt = signIn(alice.getUsername());
        bobJwt = signIn(bob.getUsername());

        var req = connectionService.sendRequest(bob.getId(), alice.getUsername());
        connectionService.acceptRequest(req.id(), bob.getUsername());
        conversationId = directMessageService.openOrCreateConversation(bob.getId(), alice.getUsername()).id();
        clearInvocations(webPushDeliveryService);
    }

    private User createUser(String username, String fullName) {
        return userRepository.save(User.builder()
                .username(username)
                .fullName(fullName)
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

    private KeyPair generateEphemeralP256KeyPair() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("ECDH", "BC");
        gen.initialize(ECNamedCurveTable.getParameterSpec("prime256v1"));
        return gen.generateKeyPair();
    }

    @Test
    void subscriptionLifecycle_supportsMultipleDevicesAndUnsubscribe_andRejectsUnauthenticated() throws Exception {
        // Unauthenticated requests blocked by Spring Security
        mockMvc.perform(get("/api/push/public-key"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/push/public-key")
                        .header("Authorization", "Bearer " + bobJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").isBoolean());

        KeyPair dev1Key = generateEphemeralP256KeyPair();
        KeyPair dev2Key = generateEphemeralP256KeyPair();

        String p256dh1 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Utils.encode((ECPublicKey) dev1Key.getPublic()));
        String p256dh2 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Utils.encode((ECPublicKey) dev2Key.getPublic()));
        String authSecret = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[16]);

        String laptopEndpoint = "https://fcm.googleapis.com/fcm/send/laptop-" + UUID.randomUUID();
        String androidEndpoint = "https://fcm.googleapis.com/fcm/send/android-" + UUID.randomUUID();

        // Register two devices for Bob
        mockMvc.perform(post("/api/push/subscribe")
                        .header("Authorization", "Bearer " + bobJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "endpoint", laptopEndpoint,
                                "keys", Map.of("p256dh", p256dh1, "auth", authSecret)))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/push/subscribe")
                        .header("Authorization", "Bearer " + bobJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "endpoint", androidEndpoint,
                                "keys", Map.of("p256dh", p256dh2, "auth", authSecret)))))
                .andExpect(status().isOk());

        // Re-subscribing same endpoint updates idempotently without duplicate rows
        mockMvc.perform(post("/api/push/subscribe")
                        .header("Authorization", "Bearer " + bobJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "endpoint", androidEndpoint,
                                "keys", Map.of("p256dh", p256dh2, "auth", authSecret)))))
                .andExpect(status().isOk());

        List<PushSubscription> saved = subscriptionRepository.findByUserId(bob.getId());
        assertEquals(2, saved.size());

        // Alice cannot unsubscribe Bob's endpoint
        mockMvc.perform(post("/api/push/unsubscribe")
                        .header("Authorization", "Bearer " + aliceJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("endpoint", androidEndpoint))))
                .andExpect(status().isOk());
        assertEquals(2, subscriptionRepository.findByUserId(bob.getId()).size());

        // Bob unsubscribes his laptop device
        mockMvc.perform(post("/api/push/unsubscribe")
                        .header("Authorization", "Bearer " + bobJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("endpoint", laptopEndpoint))))
                .andExpect(status().isOk());
        assertEquals(1, subscriptionRepository.findByUserId(bob.getId()).size());
    }

    @Test
    void directMessageAfterCommit_triggersListenerOnceForNewMessages_andSkipsDuplicateClientMessageId() throws Exception {
        String cid = "push-dedup-" + UUID.randomUUID();
        DirectMessageRequest request = DirectMessageRequest.builder()
                .content("Secret chat text must stay private")
                .clientMessageId(cid)
                .build();

        mockMvc.perform(post("/api/messages/conversations/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + aliceJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk());

        // Duplicate clientMessageId retry must not re-fire push notification
        mockMvc.perform(post("/api/messages/conversations/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + aliceJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk());

        verify(webPushDeliveryService, times(1))
                .sendNewMessageNotification(bob.getId(), "Alice Sender", conversationId);
    }

    @Test
    void webPushDelivery_usesUnpaddedAes128GcmVapidHeaders_notifiesAllRecipientDevices_andDeletes410Expired() throws Exception {
        KeyPair vapidKeys = generateEphemeralP256KeyPair();
        String vapidPublic = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Utils.encode((ECPublicKey) vapidKeys.getPublic()));
        String vapidPrivate = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Utils.encode((ECPrivateKey) vapidKeys.getPrivate()));

        KeyPair dev1 = generateEphemeralP256KeyPair();
        KeyPair dev2 = generateEphemeralP256KeyPair();
        String p256dh1 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Utils.encode((ECPublicKey) dev1.getPublic()));
        String p256dh2 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Utils.encode((ECPublicKey) dev2.getPublic()));
        String auth = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[16]);

        String activeEndpoint = "https://fcm.googleapis.com/fcm/send/active-" + UUID.randomUUID();
        String expiredEndpoint = "https://fcm.googleapis.com/fcm/send/expired-" + UUID.randomUUID();

        subscriptionRepository.save(PushSubscription.builder()
                .user(bob).endpoint(activeEndpoint).p256dh(p256dh1).auth(auth).build());
        subscriptionRepository.save(PushSubscription.builder()
                .user(bob).endpoint(expiredEndpoint).p256dh(p256dh2).auth(auth).build());

        List<HttpPost> capturedPosts = new ArrayList<>();

        WebPushDeliveryService deliveryService = new WebPushDeliveryService(
                subscriptionRepository,
                objectMapper,
                transactionTemplate,
                vapidPublic,
                vapidPrivate,
                "mailto:test@devconnect.local") {

            @Override
            protected HttpResponse executeSend(PushService pushService, Notification notification)
                    throws java.security.GeneralSecurityException, java.io.IOException, org.jose4j.lang.JoseException {
                HttpPost post = pushService.preparePost(notification, Encoding.AES128GCM);
                capturedPosts.add(post);

                int statusCode = notification.getEndpoint().contains("expired-") ? 410 : 201;
                BasicHttpResponse response = new BasicHttpResponse(
                        new BasicStatusLine(new ProtocolVersion("HTTP", 1, 1), statusCode, ""));
                if (statusCode == 410) {
                    response.setEntity(new StringEntity("Subscription expired", StandardCharsets.UTF_8));
                }
                return response;
            }
        };

        deliveryService.sendNewMessageNotification(bob.getId(), "Alice Sender", conversationId);

        assertEquals(2, capturedPosts.size(), "Both recipient devices must receive the push request");

        for (HttpPost post : capturedPosts) {
            String authHeader = post.getFirstHeader("Authorization").getValue();
            assertTrue(authHeader.startsWith("vapid t="), "Must use RFC 8292 VAPID Authorization header");
            assertTrue(authHeader.contains(", k=" + vapidPublic), "Public key k= must be unpadded and match server key");
            String tokenPart = authHeader.substring("vapid t=".length(), authHeader.indexOf(", k="));
            String keyPart = authHeader.substring(authHeader.indexOf(", k=") + ", k=".length());
            assertFalse(tokenPart.contains("="), "VAPID JWT token must not contain base64 '=' padding");
            assertFalse(keyPart.contains("="), "VAPID public key parameter must not contain base64 '=' padding");
            assertEquals("aes128gcm", post.getFirstHeader("Content-Encoding").getValue());
            assertEquals(Urgency.HIGH.getHeaderValue(), post.getFirstHeader("Urgency").getValue());
        }

        // Expired 410 endpoint must be removed cleanly while active endpoint remains
        List<PushSubscription> remaining = subscriptionRepository.findByUserId(bob.getId());
        assertEquals(1, remaining.size());
        assertEquals(activeEndpoint, remaining.get(0).getEndpoint());
    }
}
