package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.common.files.StorageService;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.support.dto.TicketDtos.AttachmentIn;
import com.odel.support.dto.TicketDtos.UploadLink;
import com.odel.support.dto.TicketDtos.UploadLinkIn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AttachmentAndHelpTest {
    final UUID wesley = UUID.randomUUID();
    StorageService storage;
    AttachmentService attachments;

    @BeforeEach
    void setUp() {
        TenantContext.set(wesley);
        storage = mock(StorageService.class);
        when(storage.presignPut(anyString(), any())).thenReturn("/upload");
        attachments = new AttachmentService(storage, null, Clock.systemUTC());
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void onlyPdfsAndPhotosUpToFiveMegabytes() {
        UploadLink link = attachments.uploadLink(new UploadLinkIn("Screen Shot.PNG", 120_000L));
        assertThat(link.key()).startsWith("support/" + wesley + "/").endsWith(".png");
        assertThat(link.headers()).containsEntry("Content-Type", "image/png");
        assertThatThrownBy(() -> attachments.uploadLink(new UploadLinkIn("setup.exe", 10L)))
                .extracting(e -> ((ApiException) e).fields()).satisfies(fields -> assertThat(fields.toString()).contains("PDF or a photo"));
        assertThatThrownBy(() -> attachments.uploadLink(new UploadLinkIn("receipt.pdf", 6L * 1024 * 1024)))
                .hasMessageContaining("over 5 MB");
    }

    @Test
    void aFileMustHaveBeenUploadedByThisUniversity() {
        String mine = "support/" + wesley + "/a.png";
        when(storage.size(mine)).thenReturn(OptionalLong.of(1000));
        assertThat(attachments.check(List.of(new AttachmentIn(mine, "a.png")))).hasSize(1);
        String theirs = "support/" + UUID.randomUUID() + "/b.png";
        assertThatThrownBy(() -> attachments.check(List.of(new AttachmentIn(theirs, "b.png"))))
                .extracting(e -> ((ApiException) e).code()).isEqualTo("upload_missing");
        String missing = "support/" + wesley + "/gone.png";
        when(storage.size(missing)).thenReturn(OptionalLong.empty());
        assertThatThrownBy(() -> attachments.check(List.of(new AttachmentIn(missing, "gone.png"))))
                .extracting(e -> ((ApiException) e).code()).isEqualTo("upload_missing");
        AttachmentIn one = new AttachmentIn(mine, "a.png");
        assertThatThrownBy(() -> attachments.check(List.of(one, one, one, one)))
                .extracting(e -> ((ApiException) e).code()).isEqualTo("too_many_files");
    }

    @Test
    void studentsReadStudentArticlesAndStaffReadStaffArticles() {
        Caller adeola = new Caller(UUID.randomUUID(), wesley, Role.STUDENT, "Adeola", null, null, Set.of());
        Caller ade = new Caller(UUID.randomUUID(), wesley, Role.CENTRE_COORDINATOR, "Mrs Ade", null, null, Set.of());
        assertThat(HelpService.audiencesFor(adeola)).containsExactly("STUDENTS", "EVERYONE");
        assertThat(HelpService.audiencesFor(ade)).containsExactly("STAFF", "EVERYONE");
        assertThat(HelpService.scope(TenantContext.PLATFORM_TENANT_ID)).isEqualTo("PLATFORM");
        assertThat(HelpService.scope(wesley)).isEqualTo("UNIVERSITY");
    }
}
