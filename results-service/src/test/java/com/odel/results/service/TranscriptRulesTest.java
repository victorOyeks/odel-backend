package com.odel.results.service;

import com.odel.common.ApiException;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.security.SessionData;
import com.odel.results.dto.ApprovalDtos.BroadCourse;
import com.odel.results.dto.ApprovalDtos.BroadStudent;
import com.odel.results.dto.ApprovalDtos.Broadsheet;
import com.odel.results.dto.ApprovalDtos.Cards;
import com.odel.results.dto.ApprovalDtos.Cell;
import com.odel.results.dto.SheetDtos.Named;
import com.odel.results.dto.SheetDtos.SemesterRef;
import com.odel.results.dto.TranscriptDtos.RequestIn;
import com.odel.results.entity.TranscriptRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Transcript requests (what each kind needs, fees, numbers, who may act), the tracking steps, and the broadsheet as a table. */
class TranscriptRulesTest {
    static CurrentUser as(Role role) {
        SessionData data = new SessionData();
        data.userId = UUID.randomUUID();
        data.tenantId = UUID.randomUUID();
        return new CurrentUser("key", data, role, List.of());
    }

    @Test
    void anOfficialTranscriptByEmailNeedsTheReceiver() {
        assertThatThrownBy(() -> TranscriptRules.check(new RequestIn("official", "email", null, "not-an-email", null, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.fields()).containsKeys("receiverName", "receiverEmail"));
        RequestIn ok = TranscriptRules.check(new RequestIn("official", "email", "MTN Foundation Scholarships", "scholarships@mtnfoundation.org", null,
                "Scholarship application"));
        assertThat(ok.type()).isEqualTo("OFFICIAL");
        assertThat(ok.delivery()).isEqualTo("EMAIL");
    }

    @Test
    void aCourierNeedsAnAddressAndCostsMore() {
        assertThatThrownBy(() -> TranscriptRules.check(new RequestIn("OFFICIAL", "COURIER", "University of Ibadan", null, " ", null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.fields()).containsKey("address"));
        assertThat(TranscriptRules.fee("OFFICIAL", "COURIER")).isEqualTo(8500);
        assertThat(TranscriptRules.fee("OFFICIAL", "EMAIL")).isEqualTo(5000);
        assertThat(TranscriptRules.fee("STUDENT_COPY", null)).isEqualTo(2000);
    }

    @Test
    void aStudentCopyHasNoReceiverOrDelivery() {
        RequestIn copy = TranscriptRules.check(new RequestIn("student_copy", "EMAIL", "Someone", "x@y.ng", "Somewhere", null));
        assertThat(copy.delivery()).isNull();
        assertThat(copy.receiverEmail()).isNull();
        assertThatThrownBy(() -> TranscriptRules.check(new RequestIn("DEGREE", null, null, null, null, null))).isInstanceOf(ApiException.class);
    }

    @Test
    void numbersAndLabelsReadLikeTheDesign() {
        assertThat(TranscriptRules.number(312)).isEqualTo("TRN-0312");
        assertThat(TranscriptRules.statusLabel("SIGNED", "OFFICIAL", "EMAIL")).isEqualTo("Signed and sent");
        assertThat(TranscriptRules.statusLabel("SIGNED", "STUDENT_COPY", null)).isEqualTo("Ready to download");
        assertThat(TranscriptRules.statusLabel("ON_HOLD", "OFFICIAL", "EMAIL")).isEqualTo("On hold");
        assertThat(TranscriptRules.deliveryLabel("COLLECT")).isEqualTo("Collect at the Registry");
    }

    @Test
    void theRegistryAndTheAdminActTheDirectorAndManagementRead() {
        TranscriptService.requireAct(as(Role.REGISTRY));
        TranscriptService.requireAct(as(Role.ODEL_ADMIN));
        assertThatThrownBy(() -> TranscriptService.requireAct(as(Role.MANAGEMENT))).extracting(e -> ((ApiException) e).code()).isEqualTo("read_only");
        assertThatThrownBy(() -> TranscriptService.requireAct(as(Role.ODEL_DIRECTOR))).extracting(e -> ((ApiException) e).code()).isEqualTo("read_only");
        TranscriptService.requireRead(as(Role.MANAGEMENT));
        assertThatThrownBy(() -> TranscriptService.requireRead(as(Role.LECTURER))).extracting(e -> ((ApiException) e).code()).isEqualTo("forbidden");
        assertThatThrownBy(() -> TranscriptService.requireRead(as(Role.STUDENT))).extracting(e -> ((ApiException) e).code()).isEqualTo("forbidden");
    }

    @Test
    void theStudentSeesWhereHerRequestIs() {
        TranscriptRequest row = new TranscriptRequest();
        row.setType("OFFICIAL");
        row.setDelivery("EMAIL");
        row.setStatus("SIGNED");
        row.setCreatedAt(Instant.parse("2027-07-05T08:10:00Z"));
        row.setSignedAt(Instant.parse("2027-07-09T10:20:00Z"));
        row.setUpdatedAt(row.getSignedAt());
        assertThat(TranscriptService.steps(row)).extracting(s -> s.label())
                .containsExactly("Requested", "Checked by the Registry", "Signed and sent");
        assertThat(TranscriptService.statuses(null)).containsExactly("TO_CHECK");
        assertThat(TranscriptService.statuses("all")).hasSize(4);
    }

    @Test
    void theBroadsheetBecomesOneRowPerStudent() {
        UUID csc201 = UUID.randomUUID(), mth211 = UUID.randomUUID();
        Broadsheet sheet = new Broadsheet(new Named(UUID.randomUUID(), "Computer Science"), 200,
                new SemesterRef(UUID.randomUUID(), "2026/2027 · 1st semester"), false,
                List.of(new BroadCourse(csc201, "CSC 201", 3, "PUBLISHED", "Published"), new BroadCourse(mth211, "MTH 211", 3, "PUBLISHED", "Published")),
                List.of(new BroadStudent(UUID.randomUUID(), "WU/ODL/24/0153", "Adeola Okafor", "Akure", "BSC-CSC-ODL",
                        List.of(new Cell(csc201, "CSC 201", 72, "A", false), new Cell(mth211, "MTH 211", null, null, true)), 6,
                        new BigDecimal("3.28"), new BigDecimal("3.50"), false, "GOOD", List.of(), null)),
                new Cards(1, 2, 2, 88, 0, 0, null));
        assertThat(BroadsheetFiles.header(sheet)).containsExactly("Matric number", "Name", "Centre", "Programme", "CSC 201", "MTH 211", "Units", "GPA",
                "CGPA", "Standing", "Notes");
        assertThat(BroadsheetFiles.rows(sheet).get(0)).containsExactly("WU/ODL/24/0153", "Adeola Okafor", "Akure", "BSC-CSC-ODL", "72 A", "missing", 6,
                "3.28", "3.50", "Good", "");
        assertThat(BroadsheetFiles.fileName(sheet, "xlsx")).isEqualTo("broadsheet-200-2026-2027-1st-semester.xlsx");
        assertThat(BroadsheetFiles.title(sheet, "B.Sc. Computer Science")).isEqualTo("Broadsheet · B.Sc. Computer Science · 200 level · 2026/2027 · 1st semester");
    }
}
