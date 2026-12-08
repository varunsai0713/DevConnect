package com.devconnect.backend.controller;

import com.devconnect.backend.dto.DirectConversationResponse;
import com.devconnect.backend.dto.DirectMessageRequest;
import com.devconnect.backend.dto.DirectMessageResponse;
import com.devconnect.backend.dto.DirectTypingNotification;
import com.devconnect.backend.dto.TypingEvent;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.UserRepository;
import com.devconnect.backend.service.DirectMessageService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
public class DirectMessageController {

    private final DirectMessageService directMessageService;
    private final SimpMessagingTemplate messagingTemplate;
    private final UserRepository userRepository;

    public DirectMessageController(
            DirectMessageService directMessageService,
            SimpMessagingTemplate messagingTemplate,
            UserRepository userRepository) {
        this.directMessageService = directMessageService;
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
            @RequestParam(defaultValue = "30") int limit,
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(
                directMessageService.getMessages(conversationId, before, limit, principal.getUsername()));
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
