package com.devconnect.backend.service;

import com.devconnect.backend.model.PushSubscription;
import com.devconnect.backend.repository.PushSubscriptionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import nl.martijndwars.webpush.Encoding;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import nl.martijndwars.webpush.Urgency;
import nl.martijndwars.webpush.Utils;
import org.apache.http.Header;
import org.apache.http.HttpEntity;
import org.apache.http.HttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.util.EntityUtils;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.jose4j.lang.JoseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Security;
import java.util.List;
import java.util.Map;

@Service
public class WebPushDeliveryService {

    private static final Logger log =
            LoggerFactory.getLogger(WebPushDeliveryService.class);
    private static final int DEFAULT_TTL_SECONDS = 86400;

    private final PushSubscriptionRepository subscriptionRepository;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final String publicKey;
    private final String privateKey;
    private final String subject;

    public WebPushDeliveryService(
            PushSubscriptionRepository subscriptionRepository,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate,
            @Value("${VAPID_PUBLIC_KEY:}") String publicKey,
            @Value("${VAPID_PRIVATE_KEY:}") String privateKey,
            @Value("${VAPID_SUBJECT:mailto:varunsaiv0713@gmail.com}") String subject) {

        this.subscriptionRepository = subscriptionRepository;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
        this.publicKey = publicKey != null ? publicKey.trim() : "";
        this.privateKey = privateKey != null ? privateKey.trim() : "";
        this.subject = (subject != null && !subject.isBlank())
                ? subject.trim()
                : "mailto:varunsaiv0713@gmail.com";
    }

    public boolean isConfigured() {
        return !publicKey.isBlank() && !privateKey.isBlank();
    }

    public String getPublicKey() {
        return publicKey;
    }

    public void sendNewMessageNotification(
            Long recipientUserId,
            String senderName,
            Long conversationId) {

        log.info("Web Push delivery started for conversation {}.", conversationId);

        if (!isConfigured()) {
            log.warn("Web Push is not configured. Notification skipped.");
            return;
        }

        List<PushSubscription> subscriptions =
                subscriptionRepository.findByUserId(recipientUserId);

        log.info("Found {} registered push subscription(s) for recipient.",
                subscriptions.size());

        if (subscriptions.isEmpty()) {
            log.info("No registered push subscriptions found. Notification skipped.");
            return;
        }

        try {
            PushService pushService = createPushService();

            String safeSenderName =
                    senderName == null || senderName.isBlank()
                            ? "A developer"
                            : senderName.trim();

            String payload = objectMapper.writeValueAsString(Map.of(
                    "title", "New message from " + safeSenderName,
                    "body", "You received a new direct message.",
                    "url", "/messages?conversationId=" + conversationId,
                    "tag", "devconnect-dm-" + conversationId
            ));

            byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);

            for (PushSubscription subscription : subscriptions) {
                deliverToSubscription(pushService, subscription, payloadBytes);
            }
        } catch (Exception ex) {
            log.error("Unable to initialize Web Push delivery: {}",
                    ex.getMessage());
        }
    }

    protected PushService createPushService() throws GeneralSecurityException {
        if (Security.getProvider("BC") == null) {
            Security.addProvider(new BouncyCastleProvider());
        }

        var loadedPublicKey = Utils.loadPublicKey(publicKey);
        var loadedPrivateKey = Utils.loadPrivateKey(privateKey);
        if (!Utils.verifyKeyPair(loadedPrivateKey, loadedPublicKey)) {
            throw new IllegalStateException("VAPID public key and private key do not match.");
        }

        return new PushService(publicKey, privateKey, subject) {
            @Override
            public HttpPost preparePost(Notification notification, Encoding encoding)
                    throws GeneralSecurityException, IOException, JoseException {
                HttpPost request = super.preparePost(notification, encoding);
                normalizeCryptoKeyHeader(request);
                return request;
            }
        };
    }

    protected HttpResponse executeSend(PushService pushService, Notification notification)
            throws GeneralSecurityException, IOException, JoseException, java.util.concurrent.ExecutionException, InterruptedException {
        // Use RFC 8291 standard AES128GCM (unpadded VAPID Authorization header) for desktop & Android Chrome
        return pushService.send(notification, Encoding.AES128GCM);
    }

    private void deliverToSubscription(
            PushService pushService,
            PushSubscription subscription,
            byte[] payloadBytes) {
        try {
            Notification notification = Notification.builder()
                    .endpoint(subscription.getEndpoint())
                    .userPublicKey(subscription.getP256dh())
                    .userAuth(subscription.getAuth())
                    .payload(payloadBytes)
                    .ttl(DEFAULT_TTL_SECONDS)
                    .urgency(Urgency.HIGH)
                    .build();

            HttpResponse response = executeSend(pushService, notification);
            int status = response.getStatusLine().getStatusCode();
            String responseSnippet = readSanitizedResponseBody(response.getEntity());

            if (status >= 200 && status < 300) {
                log.info("Push provider response HTTP {}. Notification delivered.", status);
                return;
            }

            if (status == 404 || status == 410) {
                deleteExpiredSubscription(subscription.getEndpoint());
                log.info("Removed expired push subscription after HTTP {}.", status);
                return;
            }

            if (responseSnippet.isEmpty()) {
                log.warn("Push provider returned HTTP {}.", status);
            } else {
                log.warn("Push provider returned HTTP {}: {}", status, responseSnippet);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Web Push delivery was interrupted.");
        } catch (Exception ex) {
            log.warn("Push delivery failed: {}", ex.getMessage());
        }
    }

    private void deleteExpiredSubscription(String endpoint) {
        transactionTemplate.executeWithoutResult(status ->
                subscriptionRepository.deleteByEndpoint(endpoint));
    }

    private static void normalizeCryptoKeyHeader(HttpPost request) {
        Header cryptoKeyHeader = request.getFirstHeader("Crypto-Key");
        if (cryptoKeyHeader != null && cryptoKeyHeader.getValue() != null) {
            String normalizedValue = cryptoKeyHeader.getValue()
                    .replaceAll("([A-Za-z0-9_-])={1,2}(?=$|;|,)", "$1");
            request.setHeader("Crypto-Key", normalizedValue);
        }
    }

    private static String readSanitizedResponseBody(HttpEntity entity) {
        if (entity == null) {
            return "";
        }
        try {
            String raw = EntityUtils.toString(entity, StandardCharsets.UTF_8);
            if (raw == null || raw.isBlank()) {
                return "";
            }
            String singleLine = raw.replaceAll("[\\r\\n\\t]+", " ")
                    .replaceAll("https?://\\S+", "[redacted-url]")
                    .trim();
            return singleLine.length() > 240
                    ? singleLine.substring(0, 240) + "..."
                    : singleLine;
        } catch (Exception ex) {
            EntityUtils.consumeQuietly(entity);
            return "";
        }
    }
}
