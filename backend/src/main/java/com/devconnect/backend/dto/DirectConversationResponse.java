package com.devconnect.backend.dto;

import java.time.Instant;

public record DirectConversationResponse(
        Long id,
        PublicUserProfileResponse peer,
        String lastMessagePreview,
        Instant lastMessageAt,
        Long lastMessageSenderId,
        long unreadCount,
        Instant createdAt) {
}
