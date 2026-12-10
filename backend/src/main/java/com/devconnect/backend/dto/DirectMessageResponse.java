package com.devconnect.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DirectMessageResponse {
    private Long id;
    private Long conversationId;
    private Long senderId;
    private String senderUsername;
    private String senderFullName;
    private String senderAvatar;
    private String content;
    private String clientMessageId;
    private boolean read;
    private Instant readAt;
    private Instant createdAt;
    @Builder.Default
    private List<DirectMessageAttachmentResponse> attachments = List.of();
}
