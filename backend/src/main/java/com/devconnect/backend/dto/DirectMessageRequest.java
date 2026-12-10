package com.devconnect.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DirectMessageRequest {

    @Size(max = 4000, message = "Message content cannot exceed 4000 characters")
    private String content;

    @NotBlank(message = "clientMessageId is required for deduplication")
    @Size(max = 100, message = "clientMessageId cannot exceed 100 characters")
    private String clientMessageId;

    @Size(max = 10, message = "Cannot attach more than 10 files in a single message")
    private List<Long> attachmentIds;
}
