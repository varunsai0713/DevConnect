package com.devconnect.backend.service;

import com.devconnect.backend.dto.PagedPeopleResponse;
import com.devconnect.backend.dto.PublicUserProfileResponse;
import com.devconnect.backend.model.ConnectionRequest;
import com.devconnect.backend.model.DirectConversation;
import com.devconnect.backend.model.Friendship;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.ConnectionRequestRepository;
import com.devconnect.backend.repository.DirectConversationRepository;
import com.devconnect.backend.repository.FriendshipRepository;
import com.devconnect.backend.repository.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class PeopleService {

    private static final int MAX_PAGE_SIZE = 25;

    private final UserRepository userRepository;
    private final FriendshipRepository friendshipRepository;
    private final ConnectionRequestRepository connectionRequestRepository;
    private final DirectConversationRepository directConversationRepository;

    public PeopleService(
            UserRepository userRepository,
            FriendshipRepository friendshipRepository,
            ConnectionRequestRepository connectionRequestRepository,
            DirectConversationRepository directConversationRepository) {
        this.userRepository = userRepository;
        this.friendshipRepository = friendshipRepository;
        this.connectionRequestRepository = connectionRequestRepository;
        this.directConversationRepository = directConversationRepository;
    }

    @Transactional(readOnly = true)
    public PagedPeopleResponse searchUsers(String rawQuery, int page, int size, String currentUsername) {
        User currentUser = requireUserByUsername(currentUsername);

        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(safePage, safeSize);

        String trimmedQuery = rawQuery == null ? "" : rawQuery.trim();
        Page<User> resultPage = trimmedQuery.isEmpty()
                ? userRepository.findByIdNotOrderByUsernameAsc(currentUser.getId(), pageable)
                : userRepository.findByIdNotAndUsernameContainingIgnoreCaseOrderByUsernameAsc(
                        currentUser.getId(), trimmedQuery, pageable);

        Set<Long> friendIds = loadFriendIds(currentUser.getId());
        Map<Long, ConnectionRequest> pendingByPeerId = loadPendingMap(currentUser.getId());
        Map<Long, Long> convIdByPeerId = loadConversationIdsByPeer(currentUser.getId());

        List<PublicUserProfileResponse> items = resultPage.getContent().stream()
                .map(target -> buildProfileForTarget(target, currentUser.getId(), friendIds, pendingByPeerId, convIdByPeerId))
                .toList();

        return new PagedPeopleResponse(
                items,
                resultPage.getNumber(),
                resultPage.getSize(),
                resultPage.getTotalElements(),
                resultPage.getTotalPages(),
                resultPage.isLast());
    }

    @Transactional(readOnly = true)
    public PublicUserProfileResponse getPublicProfile(Long targetUserId, String currentUsername) {
        User currentUser = requireUserByUsername(currentUsername);
        User targetUser = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        if (targetUser.getId().equals(currentUser.getId())) {
            return toPublicProfile(targetUser, "SELF", null, null);
        }

        Set<Long> friendIds = loadFriendIds(currentUser.getId());
        Map<Long, ConnectionRequest> pendingByPeerId = loadPendingMap(currentUser.getId());
        Map<Long, Long> convIdByPeerId = loadConversationIdsByPeer(currentUser.getId());

        return buildProfileForTarget(targetUser, currentUser.getId(), friendIds, pendingByPeerId, convIdByPeerId);
    }

    public User requireUserByUsername(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Authenticated user not found"));
    }

    public static PublicUserProfileResponse toPublicProfile(
            User user,
            String connectionStatus,
            Long connectionRequestId,
            Long conversationId) {
        return new PublicUserProfileResponse(
                user.getId(),
                user.getUsername(),
                user.getFullName(),
                user.getRole(),
                user.getExperience(),
                user.getLocation(),
                user.getAvatar(),
                user.getBio(),
                user.getSkills() == null ? List.of() : List.copyOf(user.getSkills()),
                user.getGithubUrl(),
                user.getLinkedinUrl(),
                user.getPortfolioUrl(),
                connectionStatus,
                connectionRequestId,
                conversationId);
    }

    private Set<Long> loadFriendIds(Long currentUserId) {
        Set<Long> ids = new HashSet<>();
        for (Friendship f : friendshipRepository.findAllForUser(currentUserId)) {
            ids.add(f.getUser1().getId().equals(currentUserId) ? f.getUser2().getId() : f.getUser1().getId());
        }
        return ids;
    }

    private Map<Long, ConnectionRequest> loadPendingMap(Long currentUserId) {
        Map<Long, ConnectionRequest> map = new HashMap<>();
        for (ConnectionRequest req : connectionRequestRepository.findAllPendingForUser(currentUserId)) {
            Long peerId = req.getSender().getId().equals(currentUserId)
                    ? req.getReceiver().getId()
                    : req.getSender().getId();
            map.put(peerId, req);
        }
        return map;
    }

    private Map<Long, Long> loadConversationIdsByPeer(Long currentUserId) {
        Map<Long, Long> map = new HashMap<>();
        for (DirectConversation conv : directConversationRepository.findAllForUserOrderByRecent(currentUserId)) {
            Long peerId = conv.getUser1().getId().equals(currentUserId)
                    ? conv.getUser2().getId()
                    : conv.getUser1().getId();
            map.put(peerId, conv.getId());
        }
        return map;
    }

    private PublicUserProfileResponse buildProfileForTarget(
            User target,
            Long currentUserId,
            Set<Long> friendIds,
            Map<Long, ConnectionRequest> pendingByPeerId,
            Map<Long, Long> convIdByPeerId) {
        if (friendIds.contains(target.getId())) {
            return toPublicProfile(target, "CONNECTED", null, convIdByPeerId.get(target.getId()));
        }
        ConnectionRequest pending = pendingByPeerId.get(target.getId());
        if (pending != null) {
            String status = pending.getSender().getId().equals(currentUserId)
                    ? "PENDING_SENT"
                    : "PENDING_RECEIVED";
            return toPublicProfile(target, status, pending.getId(), null);
        }
        return toPublicProfile(target, "NONE", null, null);
    }
}
