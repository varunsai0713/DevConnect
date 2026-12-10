package com.devconnect.backend.dto;

import com.devconnect.backend.model.AttachmentCategory;

import java.time.Instant;

public record DirectMessageAttachmentResponse(
        Long id,
        Long messageId,
        Long conversationId,
        String originalFilename,
        String fileExtension,
        AttachmentCategory category,
        String contentType,
        long fileSize,
        String downloadUrl,
        Instant createdAt) {
}
