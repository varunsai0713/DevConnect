package com.devconnect.backend.service;

import com.devconnect.backend.dto.DirectConversationResponse;
import com.devconnect.backend.dto.DirectMessageRequest;
import com.devconnect.backend.dto.DirectMessageResponse;
import com.devconnect.backend.dto.PublicUserProfileResponse;
import com.devconnect.backend.model.DirectConversation;
import com.devconnect.backend.model.DirectMessage;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.DirectConversationRepository;
import com.devconnect.backend.repository.DirectMessageRepository;
import com.devconnect.backend.repository.FriendshipRepository;
import com.devconnect.backend.repository.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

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
    private final FriendshipRepository friendshipRepository;
    private final UserRepository userRepository;
    private final PeopleService peopleService;

    public DirectMessageService(
            DirectConversationRepository conversationRepository,
            DirectMessageRepository messageRepository,
            FriendshipRepository friendshipRepository,
            UserRepository userRepository,
            PeopleService peopleService) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.friendshipRepository = friendshipRepository;
        this.userRepository = userRepository;
        this.peopleService = peopleService;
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
    public List<DirectMessageResponse> getMessages(Long conversationId, Long beforeId, int limit, String currentUsername) {
        User currentUser = peopleService.requireUserByUsername(currentUsername);
        DirectConversation conv = requireAuthorizedConversation(conversationId, currentUser.getId());

        int safeLimit = Math.min(Math.max(1, limit), 50);
        PageRequest pageable = PageRequest.of(0, safeLimit);

        List<DirectMessage> messages = (beforeId != null && beforeId > 0)
                ? messageRepository.findByConversationIdAndIdLessThanOrderByIdDesc(conv.getId(), beforeId, pageable)
                : messageRepository.findByConversationIdOrderByIdDesc(conv.getId(), pageable);

        List<DirectMessageResponse> result = new java.util.ArrayList<>(
                messages.stream().map(this::toMessageResponse).toList());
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

        String rawContent = request.getContent() != null ? request.getContent().trim() : "";
        String sanitized = ChatService.stripHtmlTags(rawContent);
        if (sanitized.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message content cannot be empty.");
        }
        if (sanitized.length() > 4000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message content cannot exceed 4000 characters.");
        }

        String clientMessageId = request.getClientMessageId() != null ? request.getClientMessageId().trim() : "";
        if (clientMessageId.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "clientMessageId is required.");
        }

        Optional<DirectMessage> existing = messageRepository
                .findByConversationIdAndSenderIdAndClientMessageId(conv.getId(), sender.getId(), clientMessageId);
        if (existing.isPresent()) {
            return new SentDirectMessage(
                    toMessageResponse(existing.get()),
                    sender.getUsername(),
                    recipient.getUsername());
        }

        DirectMessage saved = messageRepository.save(DirectMessage.builder()
                .conversation(conv)
                .sender(sender)
                .content(sanitized)
                .clientMessageId(clientMessageId)
                .read(false)
                .build());

        conv.setLastMessageAt(saved.getCreatedAt() != null ? saved.getCreatedAt() : LocalDateTime.now());
        conversationRepository.save(conv);

        return new SentDirectMessage(
                toMessageResponse(saved),
                sender.getUsername(),
                recipient.getUsername());
    }

    @Transactional
    public MarkReadResult markConversationRead(Long conversationId, String currentUsername) {
        User currentUser = peopleService.requireUserByUsername(currentUsername);
        DirectConversation conv = requireAuthorizedConversation(conversationId, currentUser.getId());
        User peer = conv.getUser1().getId().equals(currentUser.getId()) ? conv.getUser2() : conv.getUser1();

        int marked = messageRepository.markConversationAsRead(conv.getId(), currentUser.getId(), LocalDateTime.now());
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

    private DirectConversation requireAuthorizedConversation(Long conversationId, Long userId) {
        DirectConversation conv = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));

        if (!conv.getUser1().getId().equals(userId) && !conv.getUser2().getId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this conversation.");
        }
        return conv;
    }

    private DirectConversationResponse toConversationResponse(DirectConversation conv, Long currentUserId) {
        User peerUser = conv.getUser1().getId().equals(currentUserId) ? conv.getUser2() : conv.getUser1();
        PublicUserProfileResponse peerProfile = PeopleService.toPublicProfile(
                peerUser, "CONNECTED", null, conv.getId());

        List<DirectMessage> latestList = messageRepository.findByConversationIdOrderByIdDesc(
                conv.getId(), PageRequest.of(0, 1));
        DirectMessage latest = latestList.isEmpty() ? null : latestList.get(0);

        long unreadCount = messageRepository.countByConversationIdAndSenderIdNotAndReadFalse(
                conv.getId(), currentUserId);

        return new DirectConversationResponse(
                conv.getId(),
                peerProfile,
                latest != null ? latest.getContent() : null,
                latest != null ? latest.getCreatedAt() : conv.getLastMessageAt(),
                latest != null ? latest.getSender().getId() : null,
                unreadCount,
                conv.getCreatedAt());
    }

    private DirectMessageResponse toMessageResponse(DirectMessage msg) {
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
                .build();
    }
}
