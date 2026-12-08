package com.devconnect.backend.service;

import com.devconnect.backend.dto.ConnectionRequestResponse;
import com.devconnect.backend.dto.PublicUserProfileResponse;
import com.devconnect.backend.model.ConnectionRequest;
import com.devconnect.backend.model.ConnectionStatus;
import com.devconnect.backend.model.DirectConversation;
import com.devconnect.backend.model.Friendship;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.ConnectionRequestRepository;
import com.devconnect.backend.repository.DirectConversationRepository;
import com.devconnect.backend.repository.FriendshipRepository;
import com.devconnect.backend.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class ConnectionService {

    private final ConnectionRequestRepository connectionRequestRepository;
    private final FriendshipRepository friendshipRepository;
    private final DirectConversationRepository directConversationRepository;
    private final UserRepository userRepository;
    private final PeopleService peopleService;
    private final NotificationService notificationService;

    public ConnectionService(
            ConnectionRequestRepository connectionRequestRepository,
            FriendshipRepository friendshipRepository,
            DirectConversationRepository directConversationRepository,
            UserRepository userRepository,
            PeopleService peopleService,
            NotificationService notificationService) {
        this.connectionRequestRepository = connectionRequestRepository;
        this.friendshipRepository = friendshipRepository;
        this.directConversationRepository = directConversationRepository;
        this.userRepository = userRepository;
        this.peopleService = peopleService;
        this.notificationService = notificationService;
    }

    @Transactional
    public ConnectionRequestResponse sendRequest(Long targetUserId, String currentUsername) {
        User sender = peopleService.requireUserByUsername(currentUsername);
        User receiver = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Target user not found"));

        if (sender.getId().equals(receiver.getId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You cannot send a connection request to yourself.");
        }

        Long minId = Math.min(sender.getId(), receiver.getId());
        Long maxId = Math.max(sender.getId(), receiver.getId());

        if (friendshipRepository.existsByUser1IdAndUser2Id(minId, maxId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You are already connected with this user.");
        }

        List<ConnectionRequest> pending = connectionRequestRepository.findBetweenUsersWithStatus(
                sender.getId(), receiver.getId(), ConnectionStatus.PENDING);
        if (!pending.isEmpty()) {
            ConnectionRequest existing = pending.get(0);
            if (existing.getSender().getId().equals(sender.getId())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection request already sent.");
            }
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This user has already sent you a connection request. Please accept or reject it.");
        }

        ConnectionRequest saved = connectionRequestRepository.save(ConnectionRequest.builder()
                .sender(sender)
                .receiver(receiver)
                .status(ConnectionStatus.PENDING)
                .build());

        notificationService.createNotification(
                receiver,
                "CONNECTION_REQUEST_RECEIVED",
                sender.getFullName() + " (@" + sender.getUsername() + ") sent you a connection request.");

        return new ConnectionRequestResponse(
                saved.getId(),
                saved.getStatus().name(),
                saved.getCreatedAt(),
                saved.getUpdatedAt(),
                PeopleService.toPublicProfile(receiver, "PENDING_SENT", saved.getId(), null));
    }

    @Transactional(readOnly = true)
    public List<ConnectionRequestResponse> getIncomingRequests(String currentUsername) {
        User currentUser = peopleService.requireUserByUsername(currentUsername);
        return connectionRequestRepository
                .findByReceiverIdAndStatusOrderByCreatedAtDesc(currentUser.getId(), ConnectionStatus.PENDING)
                .stream()
                .map(req -> new ConnectionRequestResponse(
                        req.getId(),
                        req.getStatus().name(),
                        req.getCreatedAt(),
                        req.getUpdatedAt(),
                        PeopleService.toPublicProfile(req.getSender(), "PENDING_RECEIVED", req.getId(), null)))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ConnectionRequestResponse> getOutgoingRequests(String currentUsername) {
        User currentUser = peopleService.requireUserByUsername(currentUsername);
        return connectionRequestRepository
                .findBySenderIdAndStatusOrderByCreatedAtDesc(currentUser.getId(), ConnectionStatus.PENDING)
                .stream()
                .map(req -> new ConnectionRequestResponse(
                        req.getId(),
                        req.getStatus().name(),
                        req.getCreatedAt(),
                        req.getUpdatedAt(),
                        PeopleService.toPublicProfile(req.getReceiver(), "PENDING_SENT", req.getId(), null)))
                .toList();
    }

    @Transactional
    public ConnectionRequestResponse acceptRequest(Long requestId, String currentUsername) {
        User currentUser = peopleService.requireUserByUsername(currentUsername);
        ConnectionRequest request = connectionRequestRepository.findById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection request not found"));

        if (!request.getReceiver().getId().equals(currentUser.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the recipient can accept this request.");
        }
        if (request.getStatus() != ConnectionStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This connection request is no longer pending.");
        }

        request.setStatus(ConnectionStatus.ACCEPTED);
        ConnectionRequest saved = connectionRequestRepository.save(request);

        User sender = request.getSender();
        User first = sender.getId() < currentUser.getId() ? sender : currentUser;
        User second = sender.getId() < currentUser.getId() ? currentUser : sender;

        if (!friendshipRepository.existsByUser1IdAndUser2Id(first.getId(), second.getId())) {
            friendshipRepository.save(Friendship.builder()
                    .user1(first)
                    .user2(second)
                    .build());
        }

        notificationService.createNotification(
                sender,
                "CONNECTION_REQUEST_ACCEPTED",
                currentUser.getFullName() + " (@" + currentUser.getUsername() + ") accepted your connection request.");

        Long existingConvId = directConversationRepository
                .findByUser1IdAndUser2Id(first.getId(), second.getId())
                .map(DirectConversation::getId)
                .orElse(null);

        return new ConnectionRequestResponse(
                saved.getId(),
                saved.getStatus().name(),
                saved.getCreatedAt(),
                saved.getUpdatedAt(),
                PeopleService.toPublicProfile(sender, "CONNECTED", null, existingConvId));
    }

    @Transactional
    public ConnectionRequestResponse rejectRequest(Long requestId, String currentUsername) {
        User currentUser = peopleService.requireUserByUsername(currentUsername);
        ConnectionRequest request = connectionRequestRepository.findById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection request not found"));

        if (!request.getReceiver().getId().equals(currentUser.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the recipient can reject this request.");
        }
        if (request.getStatus() != ConnectionStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This connection request is no longer pending.");
        }

        request.setStatus(ConnectionStatus.REJECTED);
        ConnectionRequest saved = connectionRequestRepository.save(request);

        return new ConnectionRequestResponse(
                saved.getId(),
                saved.getStatus().name(),
                saved.getCreatedAt(),
                saved.getUpdatedAt(),
                PeopleService.toPublicProfile(request.getSender(), "NONE", null, null));
    }

    @Transactional
    public ConnectionRequestResponse cancelRequest(Long requestId, String currentUsername) {
        User currentUser = peopleService.requireUserByUsername(currentUsername);
        ConnectionRequest request = connectionRequestRepository.findById(requestId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection request not found"));

        if (!request.getSender().getId().equals(currentUser.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the sender can cancel this request.");
        }
        if (request.getStatus() != ConnectionStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This connection request is no longer pending.");
        }

        request.setStatus(ConnectionStatus.CANCELLED);
        ConnectionRequest saved = connectionRequestRepository.save(request);

        return new ConnectionRequestResponse(
                saved.getId(),
                saved.getStatus().name(),
                saved.getCreatedAt(),
                saved.getUpdatedAt(),
                PeopleService.toPublicProfile(request.getReceiver(), "NONE", null, null));
    }

    @Transactional(readOnly = true)
    public List<PublicUserProfileResponse> getConnections(String currentUsername) {
        User currentUser = peopleService.requireUserByUsername(currentUsername);
        Map<Long, Long> convByPeer = new HashMap<>();
        for (DirectConversation conv : directConversationRepository.findAllForUserOrderByRecent(currentUser.getId())) {
            Long peerId = conv.getUser1().getId().equals(currentUser.getId())
                    ? conv.getUser2().getId()
                    : conv.getUser1().getId();
            convByPeer.put(peerId, conv.getId());
        }

        return friendshipRepository.findAllForUser(currentUser.getId()).stream()
                .map(f -> {
                    User peer = f.getUser1().getId().equals(currentUser.getId()) ? f.getUser2() : f.getUser1();
                    return PeopleService.toPublicProfile(peer, "CONNECTED", null, convByPeer.get(peer.getId()));
                })
                .toList();
    }
}
