package com.devconnect.backend.service;

import com.devconnect.backend.event.DirectMessageSentEvent;
import com.devconnect.backend.dto.DirectConversationResponse;
import com.devconnect.backend.dto.DirectMessageAttachmentResponse;
import com.devconnect.backend.dto.DirectMessageRequest;
import com.devconnect.backend.dto.DirectMessageResponse;
import com.devconnect.backend.dto.PublicUserProfileResponse;
import com.devconnect.backend.model.AttachmentCategory;
import com.devconnect.backend.model.DirectConversation;
import com.devconnect.backend.model.DirectMessage;
import com.devconnect.backend.model.DirectMessageAttachment;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.DirectConversationRepository;
import com.devconnect.backend.repository.DirectMessageAttachmentRepository;
import com.devconnect.backend.repository.DirectMessageRepository;
import com.devconnect.backend.repository.FriendshipRepository;
import com.devconnect.backend.repository.UserRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class DirectMessageService {

    public record SentDirectMessage(
            DirectMessageResponse payload,
            String senderUsername,
            String recipientUsername) {}

    public record MarkReadResult(
            Long conversationId,
            int markedCount,
            long totalUnreadCount,
            String readerUsername,
            String peerUsername) {}

    private final DirectConversationRepository conversationRepository;
    private final DirectMessageRepository messageRepository;
    private final DirectMessageAttachmentRepository attachmentRepository;
    private final FriendshipRepository friendshipRepository;
    private final UserRepository userRepository;
    private final PeopleService peopleService;
    private final ApplicationEventPublisher eventPublisher;

    public DirectMessageService(
            DirectConversationRepository conversationRepository,
            DirectMessageRepository messageRepository,
            DirectMessageAttachmentRepository attachmentRepository,
            FriendshipRepository friendshipRepository,
            UserRepository userRepository,
            PeopleService peopleService,
            ApplicationEventPublisher eventPublisher) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.attachmentRepository = attachmentRepository;
        this.friendshipRepository = friendshipRepository;
        this.userRepository = userRepository;
        this.peopleService = peopleService;
        this.eventPublisher = eventPublisher;
    }

    @Transactional(readOnly = true)
    public boolean isParticipant(Long conversationId, String username) {
        Optional<User> userOpt = userRepository.findByUsername(username);
        Optional<DirectConversation> convOpt = conversationRepository.findById(conversationId);
        if (userOpt.isEmpty() || convOpt.isEmpty()) {
            return false;
        }
        Long userId = userOpt.get().getId();
        DirectConversation conv = convOpt.get();
        return conv.getUser1().getId().equals(userId) || conv.getUser2().getId().equals(userId);
    }

    @Transactional
    public DirectConversationResponse openOrCreateConversation(Long targetUserId, String currentUsername) {
        User currentUser = peopleService.requireUserByUsername(currentUsername);
        User targetUser = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Target user not found"));

        if (currentUser.getId().equals(targetUser.getId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot start a conversation with yourself.");
        }

        User first = currentUser.getId() < targetUser.getId() ? currentUser : targetUser;
        User second = currentUser.getId() < targetUser.getId() ? targetUser : currentUser;

        if (!friendshipRepository.existsByUser1IdAndUser2Id(first.getId(), second.getId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You must be connected with this user before starting a private conversation.");
        }

        DirectConversation conv = conversationRepository
                .findByUser1IdAndUser2Id(first.getId(), second.getId())
                .orElseGet(() -> conversationRepository.save(DirectConversation.builder()
                        .user1(first)
                        .user2(second)
                        .build()));

        return toConversationResponse(conv, currentUser.getId());
    }

    @Transactional(readOnly = true)
    public List<DirectConversationResponse> listConversations(String currentUsername) {
        User currentUser = peopleService.requireUserByUsername(currentUsername);
        return conversationRepository.findAllForUserOrderByRecent(currentUser.getId())
                .stream()
                .map(conv -> toConversationResponse(conv, currentUser.getId()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<DirectMessageResponse> getMessages(
            Long conversationId, Long beforeId, Long afterId, int limit, String currentUsername) {
        User currentUser = peopleService.requireUserByUsername(currentUsername);
        DirectConversation conv = requireAuthorizedConversation(conversationId, currentUser.getId());

        int safeLimit = Math.min(Math.max(1, limit), 50);
        PageRequest pageable = PageRequest.of(0, safeLimit);

        List<DirectMessage> messages;
        if (afterId != null && afterId > 0) {
            messages = messageRepository.findByConversationIdAndIdGreaterThanOrderByIdAsc(
                    conv.getId(), afterId, pageable);
            return mapMessagesWithAttachments(messages);
        }

        messages = (beforeId != null && beforeId > 0)
                ? messageRepository.findByConversationIdAndIdLessThanOrderByIdDesc(conv.getId(), beforeId, pageable)
                : messageRepository.findByConversationIdOrderByIdDesc(conv.getId(), pageable);

        List<DirectMessageResponse> result = new ArrayList<>(mapMessagesWithAttachments(messages));
        Collections.reverse(result);
        return result;
    }

    @Transactional
    public SentDirectMessage sendMessage(Long conversationId, DirectMessageRequest request, String currentUsername) {
        User sender = peopleService.requireUserByUsername(currentUsername);
        DirectConversation conv = requireAuthorizedConversation(conversationId, sender.getId());

        if (!friendshipRepository.existsByUser1IdAndUser2Id(conv.getUser1().getId(), conv.getUser2().getId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Direct messaging requires an active connection between both users.");
        }

        User recipient = conv.getUser1().getId().equals(sender.getId()) ? conv.getUser2() : conv.getUser1();

        String clientMessageId = request.getClientMessageId() != null ? request.getClientMessageId().trim() : "";
        if (clientMessageId.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "clientMessageId is required.");
        }

        Optional<DirectMessage> existing = messageRepository
                .findByConversationIdAndSenderIdAndClientMessageId(conv.getId(), sender.getId(), clientMessageId);
        if (existing.isPresent()) {
            List<DirectMessageAttachment> existingAttachments =
                    attachmentRepository.findByMessageIdOrderByIdAsc(existing.get().getId());
            return new SentDirectMessage(
                    toMessageResponse(existing.get(), existingAttachments),
                    sender.getUsername(),
                    recipient.getUsername());
        }

        String rawContent = request.getContent() != null ? request.getContent().trim() : "";
        String sanitized = ChatService.stripHtmlTags(rawContent);
        if (sanitized.length() > 4000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message content cannot exceed 4000 characters.");
        }

        List<Long> requestedAttachmentIds = request.getAttachmentIds() == null
                ? List.of()
                : new ArrayList<>(new LinkedHashSet<>(
                        request.getAttachmentIds().stream().filter(id -> id != null && id > 0).toList()));

        if (sanitized.isEmpty() && requestedAttachmentIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message content or an attachment is required.");
        }

        List<DirectMessageAttachment> validatedAttachments = List.of();
        if (!requestedAttachmentIds.isEmpty()) {
            validatedAttachments = resolveAndValidatePendingAttachments(conv.getId(), sender.getId(), requestedAttachmentIds);
        }

        Instant now = Instant.now();
        DirectMessage saved = messageRepository.save(DirectMessage.builder()
                .conversation(conv)
                .sender(sender)
                .content(sanitized)
                .clientMessageId(clientMessageId)
                .read(false)
                .createdAt(now)
                .build());

        if (!validatedAttachments.isEmpty()) {
            for (DirectMessageAttachment att : validatedAttachments) {
                att.setMessage(saved);
            }
            attachmentRepository.saveAll(validatedAttachments);
        }

        conv.setLastMessageAt(saved.getCreatedAt() != null ? saved.getCreatedAt() : now);
        conversationRepository.save(conv);

        eventPublisher.publishEvent(
                new DirectMessageSentEvent(
                        recipient.getId(),
                        sender.getFullName(),
                        conv.getId()));

return new SentDirectMessage(
                toMessageResponse(saved, validatedAttachments),
                sender.getUsername(),
                recipient.getUsername());
    }

    @Transactional
    public MarkReadResult markConversationRead(Long conversationId, String currentUsername) {
        User currentUser = peopleService.requireUserByUsername(currentUsername);
        DirectConversation conv = requireAuthorizedConversation(conversationId, currentUser.getId());
        User peer = conv.getUser1().getId().equals(currentUser.getId()) ? conv.getUser2() : conv.getUser1();

        int marked = messageRepository.markConversationAsRead(conv.getId(), currentUser.getId(), Instant.now());
        long remainingUnread = messageRepository.countTotalUnreadForUser(currentUser.getId());

        return new MarkReadResult(
                conv.getId(),
                marked,
                remainingUnread,
                currentUser.getUsername(),
                peer.getUsername());
    }

    @Transactional(readOnly = true)
    public long getTotalUnreadCount(String currentUsername) {
        User currentUser = peopleService.requireUserByUsername(currentUsername);
        return messageRepository.countTotalUnreadForUser(currentUser.getId());
    }

    private List<DirectMessageAttachment> resolveAndValidatePendingAttachments(
            Long conversationId, Long senderId, List<Long> attachmentIds) {
        List<DirectMessageAttachment> found = attachmentRepository.findAllById(attachmentIds);
        if (found.size() != attachmentIds.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "One or more attachments were not found.");
        }

        Map<Long, DirectMessageAttachment> byId = found.stream()
                .collect(Collectors.toMap(DirectMessageAttachment::getId, a -> a));

        List<DirectMessageAttachment> ordered = new ArrayList<>(attachmentIds.size());
        for (Long id : attachmentIds) {
            DirectMessageAttachment att = byId.get(id);
            if (!att.getConversation().getId().equals(conversationId)
                    || !att.getUploader().getId().equals(senderId)) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "You do not have permission to attach file #" + id + " to this conversation.");
            }
            if (att.getMessage() != null) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Attachment '" + att.getOriginalFilename() + "' has already been sent in another message.");
            }
            ordered.add(att);
        }
        return ordered;
    }

    private DirectConversation requireAuthorizedConversation(Long conversationId, Long userId) {
        DirectConversation conv = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));

        if (!conv.getUser1().getId().equals(userId) && !conv.getUser2().getId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this conversation.");
        }
        return conv;
    }

    private List<DirectMessageResponse> mapMessagesWithAttachments(List<DirectMessage> messages) {
        if (messages.isEmpty()) {
            return List.of();
        }
        List<Long> messageIds = messages.stream().map(DirectMessage::getId).toList();
        Map<Long, List<DirectMessageAttachment>> byMessageId = attachmentRepository
                .findByMessageIdInOrderByIdAsc(messageIds)
                .stream()
                .collect(Collectors.groupingBy(att -> att.getMessage().getId()));

        return messages.stream()
                .map(msg -> toMessageResponse(msg, byMessageId.getOrDefault(msg.getId(), List.of())))
                .toList();
    }

    private DirectConversationResponse toConversationResponse(DirectConversation conv, Long currentUserId) {
        User peerUser = conv.getUser1().getId().equals(currentUserId) ? conv.getUser2() : conv.getUser1();
        PublicUserProfileResponse peerProfile = PeopleService.toPublicProfile(
                peerUser, "CONNECTED", null, conv.getId());

        List<DirectMessage> latestList = messageRepository.findByConversationIdOrderByIdDesc(
                conv.getId(), PageRequest.of(0, 1));
        DirectMessage latest = latestList.isEmpty() ? null : latestList.get(0);

        String preview = null;
        if (latest != null) {
            preview = latest.getContent();
            if (preview == null || preview.isBlank()) {
                List<DirectMessageAttachment> atts = attachmentRepository.findByMessageIdOrderByIdAsc(latest.getId());
                if (!atts.isEmpty()) {
                    preview = buildAttachmentPreview(atts.get(0));
                }
            }
        }

        long unreadCount = messageRepository.countByConversationIdAndSenderIdNotAndReadFalse(
                conv.getId(), currentUserId);

        return new DirectConversationResponse(
                conv.getId(),
                peerProfile,
                preview,
                latest != null ? latest.getCreatedAt() : conv.getLastMessageAt(),
                latest != null ? latest.getSender().getId() : null,
                unreadCount,
                conv.getCreatedAt());
    }

    private String buildAttachmentPreview(DirectMessageAttachment att) {
        if (att.getCategory() == AttachmentCategory.IMAGE) {
            return "Photo";
        }
        if (att.getCategory() == AttachmentCategory.VIDEO) {
            return "Video";
        }
        return "Document: " + att.getOriginalFilename();
    }

    private DirectMessageResponse toMessageResponse(DirectMessage msg, List<DirectMessageAttachment> attachments) {
        List<DirectMessageAttachmentResponse> attDtos = attachments == null
                ? List.of()
                : attachments.stream().map(AttachmentService::toResponse).toList();

        return DirectMessageResponse.builder()
                .id(msg.getId())
                .conversationId(msg.getConversation().getId())
                .senderId(msg.getSender().getId())
                .senderUsername(msg.getSender().getUsername())
                .senderFullName(msg.getSender().getFullName())
                .senderAvatar(msg.getSender().getAvatar())
                .content(msg.getContent())
                .clientMessageId(msg.getClientMessageId())
                .read(msg.isRead())
                .readAt(msg.getReadAt())
                .createdAt(msg.getCreatedAt())
                .attachments(attDtos)
                .build();
    }
}
