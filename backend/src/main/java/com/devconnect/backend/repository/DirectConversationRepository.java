package com.devconnect.backend.repository;

import com.devconnect.backend.model.DirectConversation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface DirectConversationRepository extends JpaRepository<DirectConversation, Long> {

    Optional<DirectConversation> findByUser1IdAndUser2Id(Long user1Id, Long user2Id);

    @Query("SELECT c FROM DirectConversation c JOIN FETCH c.user1 JOIN FETCH c.user2 " +
           "WHERE c.user1.id = :userId OR c.user2.id = :userId " +
           "ORDER BY COALESCE(c.lastMessageAt, c.createdAt) DESC")
    List<DirectConversation> findAllForUserOrderByRecent(@Param("userId") Long userId);
}
