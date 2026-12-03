package com.devconnect.backend.repository;

import com.devconnect.backend.model.GoogleLinkToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

@Repository
public interface GoogleLinkTokenRepository extends JpaRepository<GoogleLinkToken, Long> {

    Optional<GoogleLinkToken> findByTokenHash(String tokenHash);

    @Modifying
    @Query("UPDATE GoogleLinkToken t SET t.used = true, t.usedAt = :usedAt WHERE t.user.id = :userId AND t.used = false")
    int invalidateActiveTokensForUser(@Param("userId") Long userId, @Param("usedAt") Instant usedAt);
}
