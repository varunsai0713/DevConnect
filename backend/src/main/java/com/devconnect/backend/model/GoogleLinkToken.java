package com.devconnect.backend.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Stores single-use, short-lived, SHA-256 hashed tokens for explicitly linking
 * a verified Google identity (sub) to an existing email/password User after password verification.
 */
@Entity
@Table(name = "google_link_tokens", indexes = {
        @Index(name = "idx_google_link_token_hash", columnList = "tokenHash", unique = true)
})
@Data
@NoArgsConstructor
public class GoogleLinkToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "google_sub", nullable = false)
    private String googleSub;

    @Column(name = "google_email", nullable = false)
    private String googleEmail;

    @Column(name = "google_full_name")
    private String googleFullName;

    @Column(name = "google_avatar", columnDefinition = "TEXT")
    private String googleAvatar;

    @Column(nullable = false)
    private Instant expiresAt;

    @Column(nullable = false)
    private boolean used = false;

    private Instant usedAt;

    @Column(nullable = false)
    private int attemptCount = 0;

    @Column(nullable = false)
    private Instant createdAt;
}
