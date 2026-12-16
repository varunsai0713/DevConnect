package com.devconnect.backend.service;

import com.devconnect.backend.event.DirectMessageSentEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class DirectMessagePushNotificationListener {

    private static final Logger log =
            LoggerFactory.getLogger(DirectMessagePushNotificationListener.class);

    private final WebPushDeliveryService webPushDeliveryService;

    public DirectMessagePushNotificationListener(
            WebPushDeliveryService webPushDeliveryService) {
        this.webPushDeliveryService = webPushDeliveryService;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleDirectMessageSent(DirectMessageSentEvent event) {
        try {
            webPushDeliveryService.sendNewMessageNotification(
                    event.recipientUserId(),
                    event.senderName(),
                    event.conversationId()
            );
        } catch (Exception ex) {
            log.warn("Push notification failed without affecting message delivery: {}",
                    ex.getMessage());
        }
    }
}