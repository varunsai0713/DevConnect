package com.devconnect.backend.service;

import com.devconnect.backend.dto.DirectMessageAttachmentResponse;
import com.devconnect.backend.model.AttachmentCategory;
import com.devconnect.backend.model.DirectConversation;
import com.devconnect.backend.model.DirectMessageAttachment;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.DirectConversationRepository;
import com.devconnect.backend.repository.DirectMessageAttachmentRepository;
import com.devconnect.backend.repository.FriendshipRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class AttachmentService {

    public record AttachmentDownload(
            DirectMessageAttachment metadata,
            InputStreamResource resource) {}

    private record AllowedTypeRule(
            AttachmentCategory category,
            String canonicalMime,
            Set<String> acceptedMimes) {}

    private static final Set<String> BLOCKED_EXTENSIONS = Set.of(
            "exe", "msi", "bat", "cmd", "sh", "bash", "ps1", "vbs", "js", "mjs", "cjs",
            "html", "htm", "svg", "xhtml", "php", "jsp", "asp", "aspx", "jar", "war",
            "dll", "so", "dylib", "app", "dmg", "pkg", "deb", "rpm", "apk", "scr", "com", "pif"
    );

    private static final Map<String, AllowedTypeRule> ALLOWED_BY_EXTENSION = Map.ofEntries(
            Map.entry("jpg", new AllowedTypeRule(AttachmentCategory.IMAGE, "image/jpeg", Set.of("image/jpeg", "image/jpg", "image/pjpeg"))),
            Map.entry("jpeg", new AllowedTypeRule(AttachmentCategory.IMAGE, "image/jpeg", Set.of("image/jpeg", "image/jpg", "image/pjpeg"))),
            Map.entry("png", new AllowedTypeRule(AttachmentCategory.IMAGE, "image/png", Set.of("image/png"))),
            Map.entry("webp", new AllowedTypeRule(AttachmentCategory.IMAGE, "image/webp", Set.of("image/webp"))),
            Map.entry("mp4", new AllowedTypeRule(AttachmentCategory.VIDEO, "video/mp4", Set.of("video/mp4", "application/mp4"))),
            Map.entry("webm", new AllowedTypeRule(AttachmentCategory.VIDEO, "video/webm", Set.of("video/webm", "audio/webm"))),
            Map.entry("pdf", new AllowedTypeRule(AttachmentCategory.DOCUMENT, "application/pdf", Set.of("application/pdf"))),
            Map.entry("txt", new AllowedTypeRule(AttachmentCategory.DOCUMENT, "text/plain", Set.of("text/plain"))),
            Map.entry("doc", new AllowedTypeRule(AttachmentCategory.DOCUMENT, "application/msword", Set.of("application/msword", "application/x-msword", "application/octet-stream"))),
            Map.entry("docx", new AllowedTypeRule(AttachmentCategory.DOCUMENT, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", Set.of("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/zip", "application/octet-stream"))),
            Map.entry("xls", new AllowedTypeRule(AttachmentCategory.DOCUMENT, "application/vnd.ms-excel", Set.of("application/vnd.ms-excel", "application/msexcel", "application/octet-stream"))),
            Map.entry("xlsx", new AllowedTypeRule(AttachmentCategory.DOCUMENT, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", Set.of("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/zip", "application/octet-stream"))),
            Map.entry("pptx", new AllowedTypeRule(AttachmentCategory.DOCUMENT, "application/vnd.openxmlformats-officedocument.presentationml.presentation", Set.of("application/vnd.openxmlformats-officedocument.presentationml.presentation", "application/zip", "application/octet-stream")))
    );

    private final DirectMessageAttachmentRepository attachmentRepository;
    private final DirectConversationRepository conversationRepository;
    private final FriendshipRepository friendshipRepository;
    private final PeopleService peopleService;
    private final AttachmentStorageService storageService;
    private final long maxImageBytes;
    private final long maxVideoBytes;
    private final long maxDocumentBytes;

    public AttachmentService(
            DirectMessageAttachmentRepository attachmentRepository,
            DirectConversationRepository conversationRepository,
            FriendshipRepository friendshipRepository,
            PeopleService peopleService,
            AttachmentStorageService storageService,
            @Value("${app.attachments.max-image-bytes:10485760}") long maxImageBytes,
            @Value("${app.attachments.max-video-bytes:26214400}") long maxVideoBytes,
            @Value("${app.attachments.max-document-bytes:15728640}") long maxDocumentBytes) {
        this.attachmentRepository = attachmentRepository;
        this.conversationRepository = conversationRepository;
        this.friendshipRepository = friendshipRepository;
        this.peopleService = peopleService;
        this.storageService = storageService;
        this.maxImageBytes = maxImageBytes;
        this.maxVideoBytes = maxVideoBytes;
        this.maxDocumentBytes = maxDocumentBytes;
    }

    @Transactional
    public DirectMessageAttachmentResponse uploadAttachment(
            Long conversationId, MultipartFile file, String currentUsername) {
        User uploader = peopleService.requireUserByUsername(currentUsername);
        DirectConversation conv = requireAuthorizedParticipant(conversationId, uploader.getId());

        if (!friendshipRepository.existsByUser1IdAndUser2Id(conv.getUser1().getId(), conv.getUser2().getId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Direct messaging attachments require an active connection between both users.");
        }

        if (file == null || file.isEmpty() || file.getSize() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Please select a non-empty file to upload.");
        }

        String sanitizedFilename = sanitizeFilename(file.getOriginalFilename());
        String extension = extractExtension(sanitizedFilename);

        if (!StringUtils.hasText(extension) || BLOCKED_EXTENSIONS.contains(extension)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This file type is blocked for security reasons.");
        }

        AllowedTypeRule rule = ALLOWED_BY_EXTENSION.get(extension);
        if (rule == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported file type '." + extension + "'. Allowed: JPG, JPEG, PNG, WebP, MP4, WebM, PDF, DOC, DOCX, TXT, XLS, XLSX, PPTX.");
        }

        long maxAllowedBytes = getMaxBytesForCategory(rule.category());
        if (file.getSize() > maxAllowedBytes) {
            throw new ResponseStatusException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    String.format(
                            "%s exceeds the maximum allowed %s size limit of %d MB.",
                            sanitizedFilename,
                            rule.category().name().toLowerCase(Locale.ROOT),
                            Math.max(1, maxAllowedBytes / (1024 * 1024))));
        }

        String normalizedMime = normalizeMime(file.getContentType());
        if (StringUtils.hasText(normalizedMime) && !rule.acceptedMimes().contains(normalizedMime)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "File content type '" + normalizedMime + "' does not match extension '." + extension + "'.");
        }

        byte[] contentBytes;
        try {
            contentBytes = file.getBytes();
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unable to read uploaded file.");
        }

        if (contentBytes.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uploaded file is empty.");
        }

        verifyMagicSignature(extension, contentBytes);

        String objectKey = String.format(
                "dm-attachments/conv-%d/%s.%s",
                conv.getId(),
                UUID.randomUUID(),
                extension);

        String storageProvider = storageService.store(
                objectKey,
                new ByteArrayInputStream(contentBytes),
                rule.canonicalMime());

        try {
            DirectMessageAttachment saved = attachmentRepository.save(DirectMessageAttachment.builder()
                    .conversation(conv)
                    .uploader(uploader)
                    .originalFilename(sanitizedFilename)
                    .fileExtension(extension)
                    .category(rule.category())
                    .storageObjectKey(objectKey)
                    .storageProvider(storageProvider)
                    .contentType(rule.canonicalMime())
                    .fileSize(contentBytes.length)
                    .build());

            return toResponse(saved);
        } catch (RuntimeException ex) {
            storageService.deleteQuietly(storageProvider, objectKey);
            throw ex;
        }
    }

    @Transactional
    public void cancelPendingAttachment(Long conversationId, Long attachmentId, String currentUsername) {
        User caller = peopleService.requireUserByUsername(currentUsername);
        requireAuthorizedParticipant(conversationId, caller.getId());

        DirectMessageAttachment attachment = attachmentRepository.findById(attachmentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment not found."));

        if (!attachment.getConversation().getId().equals(conversationId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Attachment does not belong to this conversation.");
        }
        if (!attachment.getUploader().getId().equals(caller.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the uploader can remove this pending attachment.");
        }
        if (attachment.getMessage() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot cancel an attachment that has already been sent.");
        }

        String provider = attachment.getStorageProvider();
        String key = attachment.getStorageObjectKey();
        attachmentRepository.delete(attachment);
        storageService.deleteQuietly(provider, key);
    }

    @Transactional(readOnly = true)
    public AttachmentDownload loadAttachmentForDownload(Long attachmentId, String currentUsername) {
        User caller = peopleService.requireUserByUsername(currentUsername);
        DirectMessageAttachment attachment = attachmentRepository.findById(attachmentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment not found."));

        requireAuthorizedParticipant(attachment.getConversation().getId(), caller.getId());

        var inputStream = storageService.load(attachment.getStorageProvider(), attachment.getStorageObjectKey());
        return new AttachmentDownload(attachment, new InputStreamResource(inputStream));
    }

    public static DirectMessageAttachmentResponse toResponse(DirectMessageAttachment att) {
        return new DirectMessageAttachmentResponse(
                att.getId(),
                att.getMessage() != null ? att.getMessage().getId() : null,
                att.getConversation().getId(),
                att.getOriginalFilename(),
                att.getFileExtension(),
                att.getCategory(),
                att.getContentType(),
                att.getFileSize(),
                "/api/messages/attachments/" + att.getId() + "/download",
                att.getCreatedAt());
    }

    private DirectConversation requireAuthorizedParticipant(Long conversationId, Long userId) {
        DirectConversation conv = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found"));

        if (!conv.getUser1().getId().equals(userId) && !conv.getUser2().getId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this conversation.");
        }
        return conv;
    }

    private long getMaxBytesForCategory(AttachmentCategory category) {
        return switch (category) {
            case IMAGE -> maxImageBytes;
            case VIDEO -> maxVideoBytes;
            case DOCUMENT -> maxDocumentBytes;
        };
    }

    static String sanitizeFilename(String rawFilename) {
        if (!StringUtils.hasText(rawFilename)) {
            return "attachment";
        }
        // Strip any path segments across Windows/Unix and strip control characters
        String normalized = rawFilename.replace('\\', '/');
        int lastSlash = normalized.lastIndexOf('/');
        String base = lastSlash >= 0 ? normalized.substring(lastSlash + 1) : normalized;
        base = base.replaceAll("[\\r\\n\\t\\x00-\\x1F\\x7F]", "").trim();
        base = base.replaceAll("\\.{2,}", ".");
        if (base.isEmpty() || ".".equals(base)) {
            base = "attachment";
        }
        if (base.length() > 255) {
            int dot = base.lastIndexOf('.');
            String ext = dot > 0 ? base.substring(dot) : "";
            base = base.substring(0, Math.max(1, 255 - ext.length())) + ext;
        }
        return base;
    }

    static String extractExtension(String filename) {
        int lastDot = filename.lastIndexOf('.');
        if (lastDot < 0 || lastDot == filename.length() - 1) {
            return "";
        }
        return filename.substring(lastDot + 1).toLowerCase(Locale.ROOT);
    }

    private String normalizeMime(String rawMime) {
        if (!StringUtils.hasText(rawMime)) {
            return "";
        }
        int semicolon = rawMime.indexOf(';');
        String base = semicolon >= 0 ? rawMime.substring(0, semicolon) : rawMime;
        return base.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Basic magic-byte signature validation so disguised executables/HTML cannot masquerade
     * under allowed extensions.
     */
    private void verifyMagicSignature(String extension, byte[] bytes) {
        // Reject Windows PE executables ("MZ") or ELF binaries or shebang scripts regardless of extension
        if (bytes.length >= 2 && bytes[0] == 'M' && bytes[1] == 'Z') {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Executable content is not allowed.");
        }
        if (bytes.length >= 4 && bytes[0] == 0x7F && bytes[1] == 'E' && bytes[2] == 'L' && bytes[3] == 'F') {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Executable binary content is not allowed.");
        }

        switch (extension) {
            case "jpg", "jpeg" -> {
                if (bytes.length < 3 || (bytes[0] & 0xFF) != 0xFF || (bytes[1] & 0xFF) != 0xD8 || (bytes[2] & 0xFF) != 0xFF) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File content is not a valid JPEG image.");
                }
            }
            case "png" -> {
                if (bytes.length < 8
                        || (bytes[0] & 0xFF) != 0x89 || bytes[1] != 'P' || bytes[2] != 'N' || bytes[3] != 'G'
                        || bytes[4] != 0x0D || bytes[5] != 0x0A || bytes[6] != 0x1A || bytes[7] != 0x0A) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File content is not a valid PNG image.");
                }
            }
            case "webp" -> {
                String header = bytes.length >= 12 ? new String(bytes, 0, 12, StandardCharsets.US_ASCII) : "";
                if (!header.startsWith("RIFF") || !header.endsWith("WEBP")) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File content is not a valid WebP image.");
                }
            }
            case "pdf" -> {
                String header = bytes.length >= 5 ? new String(bytes, 0, 5, StandardCharsets.US_ASCII) : "";
                if (!"%PDF-".equals(header)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File content is not a valid PDF document.");
                }
            }
            case "docx", "xlsx", "pptx" -> {
                if (bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K') {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File content is not a valid Office document.");
                }
            }
            case "webm" -> {
                if (bytes.length < 4
                        || (bytes[0] & 0xFF) != 0x1A || (bytes[1] & 0xFF) != 0x45
                        || (bytes[2] & 0xFF) != 0xDF || (bytes[3] & 0xFF) != 0xA3) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File content is not a valid WebM video.");
                }
            }
            case "mp4" -> {
                boolean hasFtyp = bytes.length >= 8 && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p';
                if (!hasFtyp) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File content is not a valid MP4 video.");
                }
            }
            default -> {
                // doc, xls, txt: executable check already ran above
            }
        }
    }
}
