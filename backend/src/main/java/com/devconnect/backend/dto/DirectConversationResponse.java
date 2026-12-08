package com.devconnect.backend.dto;

import java.time.LocalDateTime;

public record DirectConversationResponse(
        Long id,
        PublicUserProfileResponse peer,
        String lastMessagePreview,
        LocalDateTime lastMessageAt,
        Long lastMessageSenderId,
        long unreadCount,
        LocalDateTime createdAt) {
}
