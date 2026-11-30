package com.odel.reporting.service;

import com.odel.common.ApiException;
import com.odel.common.PageResponse;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import com.odel.reporting.client.PeerClient;
import com.odel.reporting.dto.ViewDtos.Column;
import com.odel.reporting.entity.Snapshot.SemesterInfo;
import com.odel.reporting.repository.StoreRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * B10 NUC-ready report pack (RP-04, RP-06): one zip with every report the NUC asks for (enrolment, engagement, attendance, assessment
 * completion and results, each by centre and by programme, and course readiness) as PDF and Excel, plus a contents page. The zip is kept,
 * so a past pack downloads exactly as it was built. The director, the ODeL admin and management (reading only) may build and download.
 */
@Service
public class NucPackService {
    static final List<String> TYPES = List.of("ENROLMENT", "ENGAGEMENT", "ATTENDANCE", "ASSESSMENT_COMPLETION", "RESULTS");
    static final List<String> GROUPS = List.of("CENTRE", "PROGRAMME");

    public record Pack(UUID id, String sessionLabel, String semesterLabel, int files, long sizeBytes, String builtBy, Instant builtAt, String fileName) {}

    private final ReportService reports;
    private final AccessService access;
    private final StoreRepository store;
    private final PeerClient peers;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public NucPackService(ReportService reports, AccessService access, StoreRepository store, PeerClient peers, AuditService audit, JdbcTemplate jdbc,
                          Clock clock) {
        this.reports = reports;
        this.access = access;
        this.store = store;
        this.peers = peers;
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Builds the pack from the store as it is now, keeps it and returns it as a zip download (audited). */
    public ReportService.File build(CurrentUser cu) {
        access.requireWide(cu);
        Optional<StoreRepository.Stored> stored = store.university();
        if (stored.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "no_data", "The reports are being worked out for the first time. Try again in a few minutes.");
        }
        SemesterInfo semester = stored.get().university().semester();
        String sessionLabel = semester == null ? null : semester.sessionName();
        String semesterLabel = semester == null ? null : semester.label();
        String university = peers.universityName();
        String subtitle = (semesterLabel == null ? "" : semesterLabel + " · ") + "NUC report pack · worked out " + Labels.when(stored.get().computedAt(), clock.instant());
        List<String> names = new ArrayList<>();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (String type : TYPES) {
                for (String group : GROUPS) {
                    ReportService.Table table = reports.build(cu, type, params(group));
                    addTable(zip, names, table, university, subtitle);
                }
            }
            ReportService.Table readiness = reports.build(cu, "COURSES", params(null));
            addTable(zip, names, readiness, university, subtitle);
            String contents = contents(university, sessionLabel, semesterLabel, names);
            put(zip, "00-contents.txt", contents.getBytes(StandardCharsets.UTF_8));
            names.add(0, "00-contents.txt");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        byte[] zipped = bytes.toByteArray();
        AuditService.Actor actor = access.actor(cu);
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        jdbc.update("""
                insert into nuc_packs (id, tenant_id, session_label, semester_label, files, size_bytes, content, built_by_name, built_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                id, TenantContext.require(), sessionLabel, semesterLabel, names.size(), zipped.length, zipped, actor.name(), Timestamp.from(now));
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "NUC_PACK_BUILT", "nuc_pack", id,
                "Built the NUC report pack" + (sessionLabel == null ? "" : " for " + sessionLabel), null, Map.of("files", names.size(), "bytes", zipped.length)));
        return new ReportService.File(zipped, fileName(sessionLabel), "application/zip");
    }

    /** RP-06 Past packs, newest first. */
    public PageResponse<Pack> list(CurrentUser cu, int page, int size) {
        access.requireWide(cu);
        int pageSize = Math.min(Math.max(size, 1), 100);
        int pageNumber = Math.max(page, 0);
        UUID tenantId = TenantContext.require();
        Long total = jdbc.queryForObject("select count(*) from nuc_packs where tenant_id = ?", Long.class, tenantId);
        List<Pack> items = jdbc.query("""
                select id, session_label, semester_label, files, size_bytes, built_by_name, built_at from nuc_packs
                where tenant_id = ? order by built_at desc limit ? offset ?""",
                (row, index) -> new Pack(
                        row.getObject(1, UUID.class),
                        row.getString(2),
                        row.getString(3),
                        row.getInt(4),
                        row.getLong(5),
                        row.getString(6),
                        row.getTimestamp(7).toInstant(),
                        fileName(row.getString(2))),
                tenantId, pageSize, (long) pageNumber * pageSize);
        return new PageResponse<>(items, pageNumber, pageSize, total == null ? 0 : total);
    }

    /** A past pack, exactly as it was built. Another university's pack is not found. */
    public ReportService.File download(CurrentUser cu, UUID id) {
        access.requireWide(cu);
        List<ReportService.File> found = jdbc.query("select content, session_label from nuc_packs where id = ? and tenant_id = ?",
                (row, index) -> new ReportService.File(row.getBytes(1), fileName(row.getString(2)), "application/zip"),
                id, TenantContext.require());
        if (found.isEmpty()) {
            throw ApiException.notFound();
        }
        return found.get(0);
    }

    static ReportService.Params params(String groupBy) {
        return new ReportService.Params(groupBy, null, null, null, null, null, null, null, null, null, null);
    }

    private static void addTable(ZipOutputStream zip, List<String> names, ReportService.Table table, String university, String subtitle) throws IOException {
        List<String> header = new ArrayList<>();
        for (Column column : table.columns()) {
            header.add(column.label());
        }
        int number = names.size() / 2 + 1;
        String base = String.format("%02d-%s", number, table.fileName());
        byte[] pdf = PdfTable.write(university, table.title(), subtitle, header, table.rows(), table.totals());
        List<List<Object>> sheetRows = new ArrayList<>(table.rows());
        if (table.totals() != null) {
            sheetRows.add(table.totals());
        }
        byte[] xlsx = XlsxWriter.write(table.title(), header, sheetRows);
        put(zip, base + ".pdf", pdf);
        put(zip, base + ".xlsx", xlsx);
        names.add(base + ".pdf");
        names.add(base + ".xlsx");
    }

    static String contents(String university, String sessionLabel, String semesterLabel, List<String> names) {
        StringBuilder text = new StringBuilder();
        text.append(university == null ? "" : university).append(" · NUC report pack\n");
        text.append("Session: ").append(sessionLabel == null ? "not set" : sessionLabel).append('\n');
        text.append("Semester: ").append(semesterLabel == null ? "not set" : semesterLabel).append("\n\n");
        text.append("Files (each report as PDF and Excel):\n");
        for (String name : names) {
            text.append("  ").append(name).append('\n');
        }
        text.append("\nFees are shown as paid or not paid only. Assessment completion shows \"–\" until quizzes and assignments are in use.\n");
        return text.toString();
    }

    static String fileName(String sessionLabel) {
        if (sessionLabel == null) {
            return "nuc-pack.zip";
        }
        return "nuc-pack-" + sessionLabel.replace('/', '-') + ".zip";
    }

    private static void put(ZipOutputStream zip, String name, byte[] body) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(body);
        zip.closeEntry();
    }
}
