package com.devconnect.backend.repository;

import com.devconnect.backend.model.DirectMessage;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface DirectMessageRepository extends JpaRepository<DirectMessage, Long> {

    List<DirectMessage> findByConversationIdOrderByIdDesc(Long conversationId, Pageable pageable);

    List<DirectMessage> findByConversationIdAndIdLessThanOrderByIdDesc(Long conversationId, Long beforeId, Pageable pageable);

    List<DirectMessage> findByConversationIdAndIdGreaterThanOrderByIdAsc(Long conversationId, Long afterId, Pageable pageable);

    Optional<DirectMessage> findByConversationIdAndSenderIdAndClientMessageId(
            Long conversationId, Long senderId, String clientMessageId);

    long countByConversationIdAndSenderIdNotAndReadFalse(Long conversationId, Long readerId);

    @Query("SELECT COUNT(m) FROM DirectMessage m " +
           "WHERE (m.conversation.user1.id = :userId OR m.conversation.user2.id = :userId) " +
           "AND m.sender.id <> :userId AND m.read = false")
    long countTotalUnreadForUser(@Param("userId") Long userId);

    @Modifying
    @Query("UPDATE DirectMessage m SET m.read = true, m.readAt = :readAt " +
           "WHERE m.conversation.id = :conversationId AND m.sender.id <> :readerId AND m.read = false")
    int markConversationAsRead(
            @Param("conversationId") Long conversationId,
            @Param("readerId") Long readerId,
            @Param("readAt") Instant readAt);
}
