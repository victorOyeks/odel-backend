package com.odel.results.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.files.Csv;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.client.PeerClient;
import com.odel.results.client.PortalGateway;
import com.odel.results.client.PortalGateway.PortalRecord;
import com.odel.results.dto.ChangeDtos.StudentBrief;
import com.odel.results.dto.PeerDtos.*;
import com.odel.results.dto.SyncDtos.*;
import com.odel.results.entity.*;
import com.odel.results.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The university portal (RS-16 …): a batch per publication, release or change with a record per result; every attempt is logged with the
 * portal's reason; a retry reads the student's current matric number, so a correction in Students is picked up.
 */
@Service
public class SyncService {
    private final SyncBatchRepository batches;
    private final SyncRecordRepository records;
    private final SheetRepository sheets;
    private final SheetRowRepository rows;
    private final TermRepository terms;
    private final HoldRepository holds;
    private final PortalGateway portal;
    private final PeerClient peers;
    private final Directory directory;
    private final AccessService access;
    private final AuditService audit;
    private final ObjectMapper json;
    private final Clock clock;

    public SyncService(SyncBatchRepository batches, SyncRecordRepository records, SheetRepository sheets, SheetRowRepository rows, TermRepository terms,
                       HoldRepository holds, PortalGateway portal, PeerClient peers, Directory directory, AccessService access, AuditService audit,
                       ObjectMapper json, Clock clock) {
        this.batches = batches;
        this.records = records;
        this.sheets = sheets;
        this.rows = rows;
        this.terms = terms;
        this.holds = holds;
        this.portal = portal;
        this.peers = peers;
        this.directory = directory;
        this.access = access;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    /** A new batch for these rows, sent at once. */
    public SyncBatch batch(UUID semesterId, String kind, String label, List<SheetRow> list) {
        SyncBatch b = new SyncBatch();
        b.setId(UUID.randomUUID());
        b.setSemesterId(semesterId);
        b.setKind(kind);
        b.setMode(portal.mode());
        b.setLabel(label.length() > 200 ? label.substring(0, 200) : label);
        b.setCreatedAt(clock.instant());
        batches.saveAndFlush(b);
        Map<UUID, Sheet> byId = sheets.findAllInTenant(list.stream().map(SheetRow::getSheetId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Sheet::getId, s -> s));
        List<SyncRecord> out = new ArrayList<>();
        for (SheetRow r : list) {
            Sheet s = byId.get(r.getSheetId());
            if (s == null) continue;
            SyncRecord x = new SyncRecord();
            x.setId(UUID.randomUUID());
            x.setBatchId(b.getId());
            x.setStudentId(r.getStudentId());
            x.setSheetId(s.getId());
            x.setMatricNumber(r.getMatricNumber());
            x.setFullName(r.getFullName());
            x.setCourseCode(s.getCourseCode());
            x.setStatus("PENDING");
            x.setAttempts(0);
            x.setLog("[]");
            out.add(x);
        }
        records.saveAll(out);
        Map<UUID, StudentRef> roster = directory.roster();
        for (SyncRecord x : out) send(x, roster);
        return b;
    }

    /** One attempt: the record as it stands now (current matric number from student-service). */
    void send(SyncRecord x, Map<UUID, StudentRef> roster) {
        Sheet s = sheets.findInTenant(x.getSheetId()).orElse(null);
        SheetRow r = s == null ? null : rows.find(s.getId(), x.getStudentId()).orElse(null);
        if (s == null || r == null) return;
        StudentRef st = roster.get(x.getStudentId());
        if (st != null && st.matricNumber() != null) x.setMatricNumber(st.matricNumber());
        PortalGateway.Outcome o = portal.send(payload(s, r, x.getMatricNumber()));
        Instant now = clock.instant();
        x.setAttempts(x.getAttempts() + 1);
        x.setLastAttemptAt(now);
        String status = o.status();
        x.setStatus(status);
        x.setReason(o.reason());
        x.setFix(o.fix());
        if ("ACCEPTED".equals(status)) x.setAcceptedAt(now);
        List<Attempt> log = attempts(x);
        log.add(new Attempt(now, status, o.reason()));
        try {
            x.setLog(json.writeValueAsString(log));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        records.save(x);
    }

    PortalRecord payload(Sheet s, SheetRow r, String matric) {
        Term t = terms.find(r.getStudentId(), s.getSemesterId()).orElse(null);
        return new PortalRecord(matric, r.getFullName(), s.getSessionName(), s.getSemesterNumber(), s.getCourseCode(), s.getCourseTitle(), s.getUnits(),
                Labels.score(r.getCa()), Labels.score(r.getExam()), r.getTotal(), r.getGrade(), r.getPoint(), t == null ? null : Labels.gpa(t.getGpa()),
                t == null ? null : Labels.gpa(t.getCgpa()));
    }

    List<Attempt> attempts(SyncRecord x) {
        try {
            return new ArrayList<>(json.readValue(x.getLog() == null ? "[]" : x.getLog(), new TypeReference<List<Attempt>>() {}));
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    // ------------------------------------------------------------------ RS-16 views and retries

    private static final Role[] READERS = {Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.REGISTRY, Role.MANAGEMENT};

    @Transactional(readOnly = true)
    public SyncList list(CurrentUser cu, UUID semesterId) {
        AccessService.requireAny(cu, READERS);
        SemesterItem sem = directory.require(semesterId);
        List<BatchItem> items = batches.forSemester(sem.id()).stream().map(this::item).toList();
        int withheld = (int) holds.forSemester(sem.id()).stream().filter(h -> h.getStatus() == Hold.Status.ACTIVE)
                .filter(h -> terms.find(h.getStudentId(), sem.id()).isPresent()).count();
        return new SyncList(items, withheld, withheld == 0 ? null : Labels.plural(withheld, "withheld record is", "withheld records are") + " sent when released.");
    }

    BatchItem item(SyncBatch b) {
        List<SyncRecord> rs = records.forBatch(b.getId());
        Map<String, Long> c = rs.stream().collect(Collectors.groupingBy(SyncRecord::getStatus, Collectors.counting()));
        return new BatchItem(b.getId(), b.getKind(), b.getCreatedAt(), b.getLabel(), rs.size(), c.getOrDefault("ACCEPTED", 0L).intValue(),
                c.getOrDefault("REJECTED", 0L).intValue(), c.getOrDefault("PENDING", 0L).intValue(), c.getOrDefault("SENT_BY_FILE", 0L).intValue(), b.getMode());
    }

    @Transactional(readOnly = true)
    public BatchView batchView(CurrentUser cu, UUID id, String status) {
        AccessService.requireAny(cu, READERS);
        SyncBatch b = batches.findInTenant(id).orElseThrow(ApiException::notFound);
        List<RecordView> list = records.forBatch(id).stream().filter(r -> status == null || status.isBlank() || r.getStatus().equalsIgnoreCase(status))
                .map(this::recordView).toList();
        return new BatchView(item(b), list, null);
    }

    RecordView recordView(SyncRecord r) {
        return new RecordView(r.getId(), new StudentBrief(r.getStudentId(), r.getMatricNumber(), r.getFullName()), r.getCourseCode(), r.getStatus(), r.getReason(),
                r.getFix(), r.getAttempts(), r.getLastAttemptAt(), r.getAcceptedAt(), attempts(r));
    }

    @Transactional(readOnly = true)
    public RecordDetail record(CurrentUser cu, UUID id) {
        AccessService.requireAny(cu, READERS);
        SyncRecord r = records.findInTenant(id).orElseThrow(ApiException::notFound);
        Sheet s = sheets.findInTenant(r.getSheetId()).orElseThrow(ApiException::notFound);
        SheetRow row = rows.find(s.getId(), r.getStudentId()).orElseThrow(ApiException::notFound);
        return new RecordDetail(recordView(r), payload(s, row, r.getMatricNumber()));
    }

    @Transactional
    public BatchView retryBatch(CurrentUser cu, UUID id) {
        AccessService.requireAny(cu, Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.REGISTRY);
        SyncBatch b = batches.findInTenant(id).orElseThrow(ApiException::notFound);
        List<SyncRecord> rejected = records.forBatch(id).stream().filter(r -> r.getStatus().equals("REJECTED") || r.getStatus().equals("PENDING")).toList();
        if (rejected.isEmpty()) {
            BatchItem it = item(b);
            return new BatchView(it, List.of(), "Nothing to send · all " + String.format(Locale.UK, "%,d", it.accepted()) + " accepted");
        }
        peers.forget("roster");
        Map<UUID, StudentRef> roster = directory.roster();
        for (SyncRecord r : rejected) send(r, roster);
        AuditService.Actor actor = access.actor(cu);
        long still = rejected.stream().filter(r -> r.getStatus().equals("REJECTED")).count();
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_SYNC_RETRIED", "sync_batch", b.getId(),
                actor.name() + " sent " + Labels.plural(rejected.size(), "record", "records") + " to the portal again (" + still + " still rejected)", null,
                Map.of("semesterId", b.getSemesterId().toString(), "retried", rejected.size(), "stillRejected", still)));
        return new BatchView(item(b), rejected.stream().map(this::recordView).toList(),
                still == 0 ? Labels.plural(rejected.size(), "record", "records") + " accepted" : still + " still rejected: see each record's fix");
    }

    @Transactional
    public RecordView retryRecord(CurrentUser cu, UUID id) {
        AccessService.requireAny(cu, Role.ODEL_DIRECTOR, Role.ODEL_ADMIN, Role.REGISTRY);
        SyncRecord r = records.findInTenant(id).orElseThrow(ApiException::notFound);
        if ("ACCEPTED".equals(r.getStatus())) throw new ApiException(HttpStatus.CONFLICT, "already_accepted", "The portal has already accepted this record.");
        peers.forget("roster");
        send(r, directory.roster());
        AuditService.Actor actor = access.actor(cu);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_SYNC_RETRIED", "sync_record", r.getId(),
                actor.name() + " sent " + r.getMatricNumber() + " · " + r.getCourseCode() + " to the portal again (" + r.getStatus().toLowerCase(Locale.UK) + ")", null,
                Map.of("status", r.getStatus())));
        return recordView(r);
    }

    /** The batch as the portal's CSV (the manual exchange); in csv mode the records are then marked sent by file. */
    @Transactional
    public String csv(CurrentUser cu, UUID id) {
        AccessService.requireAny(cu, READERS);
        SyncBatch b = batches.findInTenant(id).orElseThrow(ApiException::notFound);
        StringBuilder sb = new StringBuilder(Csv.line(List.of("matric_number", "full_name", "session", "semester", "course_code", "course_title", "units",
                "ca", "exam", "total", "grade", "point", "gpa", "cgpa")));
        Map<UUID, StudentRef> roster = directory.roster();
        for (SyncRecord r : records.forBatch(id)) {
            Sheet s = sheets.findInTenant(r.getSheetId()).orElse(null);
            SheetRow row = s == null ? null : rows.find(s.getId(), r.getStudentId()).orElse(null);
            if (row == null) continue;
            StudentRef st = roster.get(r.getStudentId());
            PortalRecord p = payload(s, row, st == null ? r.getMatricNumber() : st.matricNumber());
            sb.append(Csv.line(Arrays.asList(p.matricNumber(), p.fullName(), p.session(), Integer.toString(p.semester()), p.courseCode(), p.courseTitle(),
                    Integer.toString(p.units()), p.ca(), p.exam(), p.total() == null ? "" : p.total().toString(), p.grade(),
                    p.point() == null ? "" : p.point().toString(), p.gpa(), p.cgpa())));
            if ("csv".equals(b.getMode()) && "PENDING".equals(r.getStatus())) {
                r.setStatus("SENT_BY_FILE");
                records.save(r);
            }
        }
        return sb.toString();
    }

    /** The job: records still pending in push mode are tried again. */
    @Transactional
    public int retryPending() {
        if (!portal.mode().equals("fake")) return 0;
        List<SyncRecord> pending = records.withStatus("PENDING");
        if (pending.isEmpty()) return 0;
        Map<UUID, StudentRef> roster = directory.roster();
        pending.forEach(r -> send(r, roster));
        return pending.size();
    }
}
