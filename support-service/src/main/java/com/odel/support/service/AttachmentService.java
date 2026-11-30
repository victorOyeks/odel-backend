package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.common.files.StorageService;
import com.odel.common.tenancy.TenantContext;
import com.odel.support.dto.TicketDtos.AttachmentIn;
import com.odel.support.dto.TicketDtos.FileLink;
import com.odel.support.dto.TicketDtos.UploadLink;
import com.odel.support.dto.TicketDtos.UploadLinkIn;
import com.odel.support.entity.TicketAttachment;
import com.odel.support.repository.TicketAttachmentRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Files on a ticket (a screenshot, a payment receipt): PDF, JPG or PNG up to 5 MB, at most 3 per message. The browser uploads
 * straight to storage with a signed link; the API only checks the file is there and its size before the message is saved.
 */
@Service
public class AttachmentService {
    static final long MAX_BYTES = 5L * 1024 * 1024;
    static final int MAX_PER_MESSAGE = 3;
    static final Map<String, String> TYPES = Map.of("pdf", "application/pdf", "jpg", "image/jpeg", "jpeg", "image/jpeg", "png", "image/png");

    /** A file checked and ready to attach to a message. */
    public record StoredFile(String key, String fileName, long size) {}

    private final StorageService storage;
    private final TicketAttachmentRepository attachments;
    private final Clock clock;

    public AttachmentService(StorageService storage, TicketAttachmentRepository attachments, Clock clock) {
        this.storage = storage;
        this.attachments = attachments;
        this.clock = clock;
    }

    /** A signed link the browser PUTs the file to. */
    public UploadLink uploadLink(UploadLinkIn in) {
        String fileName = in == null || in.fileName() == null ? "" : in.fileName().trim();
        String extension = extension(fileName);
        Map<String, String> fields = new LinkedHashMap<>();
        if (!TYPES.containsKey(extension)) {
            fields.put("fileName", "Attach a PDF or a photo (JPG or PNG).");
        }
        if (in != null && in.size() != null && in.size() > MAX_BYTES) {
            fields.put("size", "The file is over 5 MB. Attach a smaller one.");
        }
        if (!fields.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", fields.values().iterator().next(), fields);
        }
        String key = "support/" + TenantContext.require() + "/" + UUID.randomUUID() + "." + extension;
        Duration lifetime = Duration.ofMinutes(15);
        Instant expires = clock.instant().plus(lifetime);
        return new UploadLink(key, storage.presignPut(key, lifetime), "PUT", Map.of("Content-Type", TYPES.get(extension)), expires);
    }

    /** Checks the files a message names were uploaded by this university and are not too large (before any transaction). */
    public List<StoredFile> check(List<AttachmentIn> files) {
        List<StoredFile> checked = new ArrayList<>();
        if (files == null || files.isEmpty()) {
            return checked;
        }
        if (files.size() > MAX_PER_MESSAGE) {
            throw ApiException.badRequest("too_many_files", "Attach at most 3 files to one message.");
        }
        String prefix = "support/" + TenantContext.require() + "/";
        for (AttachmentIn file : files) {
            String key = file.key() == null ? "" : file.key().trim();
            if (!key.startsWith(prefix) || key.contains("..")) {
                throw ApiException.badRequest("upload_missing", "We could not find the attached file. Attach it again.");
            }
            OptionalLong size = storage.size(key);
            if (size.isEmpty()) {
                throw ApiException.badRequest("upload_missing", "We could not find the attached file. Attach it again.");
            }
            if (size.getAsLong() > MAX_BYTES) {
                throw ApiException.badRequest("file_too_large", "The file is over 5 MB. Attach a smaller one.");
            }
            checked.add(new StoredFile(key, cleanName(file.fileName(), key), size.getAsLong()));
        }
        return checked;
    }

    /** Saves the checked files against a message (inside the caller's transaction). */
    public void save(UUID ticketId, UUID messageId, List<StoredFile> files) {
        List<TicketAttachment> rows = new ArrayList<>();
        for (StoredFile file : files) {
            TicketAttachment row = new TicketAttachment();
            row.setId(UUID.randomUUID());
            row.setTicketId(ticketId);
            row.setMessageId(messageId);
            row.setFileName(file.fileName());
            row.setStorageKey(file.key());
            row.setSizeBytes(file.size());
            row.setCreatedAt(clock.instant());
            rows.add(row);
        }
        attachments.saveAll(rows);
    }

    public TicketAttachment find(UUID attachmentId) {
        return attachments.findInTenant(attachmentId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that file."));
    }

    /** A 5-minute download link. */
    public FileLink link(TicketAttachment attachment) {
        return new FileLink(storage.presignGet(attachment.getStorageKey(), Duration.ofMinutes(5)), attachment.getFileName());
    }

    static String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String cleanName(String fileName, String key) {
        if (fileName == null || fileName.isBlank()) {
            return key.substring(key.lastIndexOf('/') + 1);
        }
        String name = fileName.trim();
        if (name.length() > 200) {
            return name.substring(name.length() - 200);
        }
        return name;
    }
}
