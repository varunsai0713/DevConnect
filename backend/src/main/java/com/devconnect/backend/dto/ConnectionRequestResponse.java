package com.devconnect.backend.dto;

import java.time.LocalDateTime;

public record ConnectionRequestResponse(
        Long id,
        String status,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        PublicUserProfileResponse user) {
}
