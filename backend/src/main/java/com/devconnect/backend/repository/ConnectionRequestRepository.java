package com.devconnect.backend.repository;

import com.devconnect.backend.model.ConnectionRequest;
import com.devconnect.backend.model.ConnectionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ConnectionRequestRepository extends JpaRepository<ConnectionRequest, Long> {

    List<ConnectionRequest> findByReceiverIdAndStatusOrderByCreatedAtDesc(Long receiverId, ConnectionStatus status);

    List<ConnectionRequest> findBySenderIdAndStatusOrderByCreatedAtDesc(Long senderId, ConnectionStatus status);

    @Query("SELECT r FROM ConnectionRequest r WHERE r.status = :status AND ((r.sender.id = :u1 AND r.receiver.id = :u2) OR (r.sender.id = :u2 AND r.receiver.id = :u1))")
    List<ConnectionRequest> findBetweenUsersWithStatus(
            @Param("u1") Long user1Id,
            @Param("u2") Long user2Id,
            @Param("status") ConnectionStatus status);

    @Query("SELECT r FROM ConnectionRequest r WHERE r.status = 'PENDING' AND (r.sender.id = :userId OR r.receiver.id = :userId)")
    List<ConnectionRequest> findAllPendingForUser(@Param("userId") Long userId);
}
