package com.devconnect.backend.event;

public record DirectMessageSentEvent(
        Long recipientUserId,
        String senderName,
        Long conversationId) {
}