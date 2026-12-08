package com.devconnect.backend.repository;

import com.devconnect.backend.model.Friendship;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface FriendshipRepository extends JpaRepository<Friendship, Long> {

    boolean existsByUser1IdAndUser2Id(Long user1Id, Long user2Id);

    Optional<Friendship> findByUser1IdAndUser2Id(Long user1Id, Long user2Id);

    @Query("SELECT f FROM Friendship f JOIN FETCH f.user1 JOIN FETCH f.user2 WHERE f.user1.id = :userId OR f.user2.id = :userId ORDER BY f.createdAt DESC")
    List<Friendship> findAllForUser(@Param("userId") Long userId);
}
