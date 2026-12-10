package com.devconnect.backend.controller;

import com.devconnect.backend.dto.DirectConversationResponse;
import com.devconnect.backend.dto.DirectMessageAttachmentResponse;
import com.devconnect.backend.dto.DirectMessageRequest;
import com.devconnect.backend.dto.DirectMessageResponse;
import com.devconnect.backend.dto.DirectTypingNotification;
import com.devconnect.backend.dto.TypingEvent;
import com.devconnect.backend.model.AttachmentCategory;
import com.devconnect.backend.model.DirectMessageAttachment;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.UserRepository;
import com.devconnect.backend.service.AttachmentService;
import com.devconnect.backend.service.DirectMessageService;
import jakarta.validation.Valid;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
public class DirectMessageController {

    private final DirectMessageService directMessageService;
    private final AttachmentService attachmentService;
    private final SimpMessagingTemplate messagingTemplate;
    private final UserRepository userRepository;

    public DirectMessageController(
            DirectMessageService directMessageService,
            AttachmentService attachmentService,
            SimpMessagingTemplate messagingTemplate,
            UserRepository userRepository) {
        this.directMessageService = directMessageService;
        this.attachmentService = attachmentService;
        this.messagingTemplate = messagingTemplate;
        this.userRepository = userRepository;
    }

    // --- STOMP WebSocket Endpoints ---

    @MessageMapping("/dm/{conversationId}/send")
    public void sendDirectMessageWs(
            @DestinationVariable Long conversationId,
            @Valid @Payload DirectMessageRequest request,
            Principal principal) {
        DirectMessageService.SentDirectMessage sent =
                directMessageService.sendMessage(conversationId, request, principal.getName());
        broadcastDirectMessage(conversationId, sent);
    }

    @MessageMapping("/dm/{conversationId}/typing")
    public void sendDirectTypingWs(
            @DestinationVariable Long conversationId,
            @Payload TypingEvent typingEvent,
            Principal principal) {
        String username = principal.getName();
        if (!directMessageService.isParticipant(conversationId, username)) {
            throw new AccessDeniedException("Forbidden: Not a participant of conversation " + conversationId);
        }

        User user = userRepository.findByUsername(username).orElse(null);
        if (user == null) {
            return;
        }

        DirectTypingNotification notification = DirectTypingNotification.builder()
                .conversationId(conversationId)
                .userId(user.getId())
                .username(user.getUsername())
                .fullName(user.getFullName())
                .typing(typingEvent.isTyping())
                .build();

        messagingTemplate.convertAndSend("/topic/dm/" + conversationId + "/typing", notification);
    }

    // --- REST Endpoints ---

    @GetMapping("/api/messages/conversations")
    public ResponseEntity<List<DirectConversationResponse>> listConversations(
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(directMessageService.listConversations(principal.getUsername()));
    }

    @PostMapping("/api/messages/conversations/with/{targetUserId}")
    public ResponseEntity<DirectConversationResponse> openOrCreateConversation(
            @PathVariable Long targetUserId,
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(directMessageService.openOrCreateConversation(targetUserId, principal.getUsername()));
    }

    @GetMapping("/api/messages/conversations/{conversationId}/messages")
    public ResponseEntity<List<DirectMessageResponse>> getConversationMessages(
            @PathVariable Long conversationId,
            @RequestParam(required = false) Long before,
            @RequestParam(required = false) Long after,
            @RequestParam(defaultValue = "30") int limit,
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(
                directMessageService.getMessages(conversationId, before, after, limit, principal.getUsername()));
    }

    @PostMapping("/api/messages/conversations/{conversationId}/messages")
    public ResponseEntity<DirectMessageResponse> sendDirectMessageRest(
            @PathVariable Long conversationId,
            @Valid @RequestBody DirectMessageRequest request,
            @AuthenticationPrincipal UserDetails principal) {
        DirectMessageService.SentDirectMessage sent =
                directMessageService.sendMessage(conversationId, request, principal.getUsername());
        broadcastDirectMessage(conversationId, sent);
        return ResponseEntity.ok(sent.payload());
    }

    @PostMapping(value = "/api/messages/conversations/{conversationId}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DirectMessageAttachmentResponse> uploadAttachment(
            @PathVariable Long conversationId,
            @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(attachmentService.uploadAttachment(conversationId, file, principal.getUsername()));
    }

    @DeleteMapping("/api/messages/conversations/{conversationId}/attachments/{attachmentId}")
    public ResponseEntity<Map<String, Object>> cancelPendingAttachment(
            @PathVariable Long conversationId,
            @PathVariable Long attachmentId,
            @AuthenticationPrincipal UserDetails principal) {
        attachmentService.cancelPendingAttachment(conversationId, attachmentId, principal.getUsername());
        return ResponseEntity.ok(Map.of("deleted", true, "attachmentId", attachmentId));
    }

    @GetMapping("/api/messages/attachments/{attachmentId}/download")
    public ResponseEntity<InputStreamResource> downloadAttachment(
            @PathVariable Long attachmentId,
            @RequestParam(defaultValue = "false") boolean inline,
            @AuthenticationPrincipal UserDetails principal) {
        AttachmentService.AttachmentDownload download =
                attachmentService.loadAttachmentForDownload(attachmentId, principal.getUsername());
        DirectMessageAttachment meta = download.metadata();

        boolean allowInline = inline && (
                meta.getCategory() == AttachmentCategory.IMAGE
                        || meta.getCategory() == AttachmentCategory.VIDEO
                        || "pdf".equals(meta.getFileExtension())
                        || "txt".equals(meta.getFileExtension()));

        ContentDisposition disposition = (allowInline ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(meta.getOriginalFilename(), StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300")
                .contentLength(meta.getFileSize())
                .contentType(MediaType.parseMediaType(meta.getContentType()))
                .body(download.resource());
    }

    @PostMapping("/api/messages/conversations/{conversationId}/read")
    public ResponseEntity<Map<String, Object>> markConversationRead(
            @PathVariable Long conversationId,
            @AuthenticationPrincipal UserDetails principal) {
        DirectMessageService.MarkReadResult result =
                directMessageService.markConversationRead(conversationId, principal.getUsername());
        if (result.markedCount() > 0) {
            messagingTemplate.convertAndSend(
                    "/topic/dm/" + conversationId + "/read",
                    Map.of(
                            "conversationId", result.conversationId(),
                            "readerUsername", result.readerUsername(),
                            "markedCount", result.markedCount()));
        }
        return ResponseEntity.ok(Map.of(
                "conversationId", result.conversationId(),
                "markedCount", result.markedCount(),
                "totalUnreadCount", result.totalUnreadCount()));
    }

    @GetMapping("/api/messages/unread-count")
    public ResponseEntity<Map<String, Long>> getTotalUnreadCount(
            @AuthenticationPrincipal UserDetails principal) {
        long count = directMessageService.getTotalUnreadCount(principal.getUsername());
        return ResponseEntity.ok(Map.of("unreadCount", count));
    }

    private void broadcastDirectMessage(Long conversationId, DirectMessageService.SentDirectMessage sent) {
        messagingTemplate.convertAndSend("/topic/dm/" + conversationId, sent.payload());
        messagingTemplate.convertAndSendToUser(sent.recipientUsername(), "/queue/dm", sent.payload());
        messagingTemplate.convertAndSendToUser(sent.senderUsername(), "/queue/dm", sent.payload());
    }
}
