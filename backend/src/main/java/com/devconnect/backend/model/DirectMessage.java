package com.devconnect.backend.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(
    name = "direct_messages",
    indexes = {
        @Index(name = "idx_dm_msg_conv_id_desc", columnList = "conversation_id, id DESC"),
        @Index(name = "idx_dm_msg_conv_unread", columnList = "conversation_id, is_read, sender_id")
    },
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_dm_msg_client_dedup", columnNames = {"conversation_id", "sender_id", "client_message_id"})
    }
)
public class DirectMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id", nullable = false)
    private DirectConversation conversation;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sender_id", nullable = false)
    private User sender;

    @Column(nullable = false, length = 4000)
    private String content;

    @Column(name = "client_message_id", nullable = false, length = 100)
    private String clientMessageId;

    @Builder.Default
    @Column(name = "is_read", nullable = false)
    private boolean read = false;

    @Builder.Default
    @OneToMany(mappedBy = "message", fetch = FetchType.LAZY)
    @OrderBy("id ASC")
    private List<DirectMessageAttachment> attachments = new ArrayList<>();

    @Column(name = "read_at")
    private Instant readAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    public void ensureCreatedAt() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }
}
