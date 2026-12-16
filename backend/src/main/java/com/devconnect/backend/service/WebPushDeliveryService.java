package com.devconnect.backend.service;

import com.devconnect.backend.model.PushSubscription;
import com.devconnect.backend.repository.PushSubscriptionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import nl.martijndwars.webpush.Encoding;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import org.apache.http.Header;
import org.apache.http.HttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.jose4j.lang.JoseException;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.Security;
import java.util.List;
import java.util.Map;

@Service
public class WebPushDeliveryService {

    private static final Logger log =
            LoggerFactory.getLogger(WebPushDeliveryService.class);

    private final PushSubscriptionRepository subscriptionRepository;
    private final ObjectMapper objectMapper;
    private final String publicKey;
    private final String privateKey;
    private final String subject;

    public WebPushDeliveryService(
            PushSubscriptionRepository subscriptionRepository,
            ObjectMapper objectMapper,
            @Value("${VAPID_PUBLIC_KEY:}") String publicKey,
            @Value("${VAPID_PRIVATE_KEY:}") String privateKey,
            @Value("${VAPID_SUBJECT:mailto:varunsaiv0713@gmail.com}") String subject) {

        this.subscriptionRepository = subscriptionRepository;
        this.objectMapper = objectMapper;
        this.publicKey = publicKey;
        this.privateKey = privateKey;
        this.subject = subject;
    }

    public void sendNewMessageNotification(
            Long recipientUserId,
            String senderName,
            Long conversationId) {

        log.info("Web Push delivery started for conversation {}.", conversationId);

        if (publicKey == null || publicKey.isBlank()
                || privateKey == null || privateKey.isBlank()) {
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
            if (Security.getProvider("BC") == null) {
                Security.addProvider(new BouncyCastleProvider());
            }

            PushService pushService =
                    new PushService(publicKey, privateKey, subject) {

                @Override
                public HttpPost preparePost(
                        Notification notification,
                        Encoding encoding)
                        throws GeneralSecurityException, IOException, JoseException {

                    HttpPost request = super.preparePost(notification, encoding);

                    Header cryptoKeyHeader = request.getFirstHeader("Crypto-Key");

                    if (cryptoKeyHeader != null) {
                        String normalizedValue = cryptoKeyHeader.getValue()
                                .replaceAll("(p256ecdsa=[A-Za-z0-9_-]+)={1,2}", "$1");

                        request.setHeader("Crypto-Key", normalizedValue);
                    }

                    return request;
                }
            };

            String safeSenderName =
                    senderName == null || senderName.isBlank()
                            ? "A developer"
                            : senderName;

            String payload = objectMapper.writeValueAsString(Map.of(
                    "title", "New message from " + safeSenderName,
                    "body", "You received a new direct message.",
                    "url", "/messages?conversationId=" + conversationId
            ));

            for (PushSubscription subscription : subscriptions) {
                try {
                    Notification notification = new Notification(
                            subscription.getEndpoint(),
                            subscription.getP256dh(),
                            subscription.getAuth(),
                            payload
                    );

                    HttpResponse response = pushService.send(notification);
                    int status = response.getStatusLine().getStatusCode();

                    log.info("Push provider response HTTP {}.", status);

                    if (status == 404 || status == 410) {
                        subscriptionRepository.deleteByEndpoint(
                                subscription.getEndpoint());

                        log.info("Removed expired push subscription.");

                    } else if (status < 200 || status >= 300) {
                        log.warn("Push provider returned HTTP {}.", status);
                    }

                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    log.warn("Web Push delivery was interrupted.");
                    return;

                } catch (Exception ex) {
                    log.warn("Push delivery failed: {}", ex.getMessage());
                }
            }

        } catch (Exception ex) {
            log.error("Unable to initialize Web Push delivery: {}",
                    ex.getMessage());
        }
    }
}