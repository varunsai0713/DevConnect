package com.devconnect.backend.repository;

import com.devconnect.backend.model.DirectMessageAttachment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface DirectMessageAttachmentRepository extends JpaRepository<DirectMessageAttachment, Long> {

    List<DirectMessageAttachment> findByMessageIdOrderByIdAsc(Long messageId);

    List<DirectMessageAttachment> findByMessageIdInOrderByIdAsc(Collection<Long> messageIds);

    List<DirectMessageAttachment> findByIdInAndConversationIdAndUploaderId(
            Collection<Long> ids, Long conversationId, Long uploaderId);
}
