package com.odel.results.service;

import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.files.Csv;
import com.odel.common.files.StorageService;
import com.odel.common.files.StoredFiles;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.dto.MiscDtos.*;
import com.odel.results.dto.PeerDtos.StudentRef;
import com.odel.results.dto.SheetDtos.UploadLink;
import com.odel.results.dto.SheetDtos.UploadLinkIn;
import com.odel.results.entity.HistoryResult;
import com.odel.results.repository.HistoryResultRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.util.*;

/** Earlier results (before the platform), for CGPA history and graduation: by CSV or typed rows; a student's earlier semester is replaced as a whole. */
@Service
public class HistoryService {
    static final List<String> COLUMNS = List.of("matric_number", "session", "semester", "course_code", "course_title", "units", "grade", "point", "total");
    private final HistoryResultRepository history;
    private final Directory directory;
    private final AccessService access;
    private final AuditService audit;
    private final StorageService storage;
    private final StoredFiles files;
    private final Clock clock;

    public HistoryService(HistoryResultRepository history, Directory directory, AccessService access, AuditService audit, StorageService storage,
                          StoredFiles files, Clock clock) {
        this.history = history;
        this.directory = directory;
        this.access = access;
        this.audit = audit;
        this.storage = storage;
        this.files = files;
        this.clock = clock;
    }

    public UploadLink uploadLink(CurrentUser cu, UploadLinkIn in) {
        AccessService.requireAny(cu, Role.ODEL_ADMIN, Role.REGISTRY);
        String name = in.fileName() == null ? "" : in.fileName().trim();
        if (!name.toLowerCase(Locale.ROOT).endsWith(".csv")) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Upload a .csv file.", Map.of("fileName", "Upload a .csv file."));
        if (in.size() != null && in.size() > 10L * 1024 * 1024) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "The file is over 10 MB.", Map.of("size", "The file is over 10 MB."));
        String key = "imports/" + TenantContext.require() + "/results-history-" + UUID.randomUUID() + ".csv";
        Duration ttl = Duration.ofMinutes(15);
        return new UploadLink(key, storage.presignPut(key, ttl), "PUT", Map.of("Content-Type", "text/csv"), clock.instant().plus(ttl));
    }

    @Transactional
    public com.odel.results.dto.MiscDtos.HistoryResult importRows(CurrentUser cu, HistoryIn in) {
        AccessService.requireAny(cu, Role.ODEL_ADMIN, Role.REGISTRY);
        List<HistoryRowIn> list = new ArrayList<>();
        List<Integer> numbers = new ArrayList<>();
        if (in.rows() != null && !in.rows().isEmpty()) {
            for (int i = 0; i < in.rows().size(); i++) { list.add(in.rows().get(i)); numbers.add(i + 1); }
        } else {
            String key = in.key() == null ? "" : in.key().trim();
            if (!key.startsWith("imports/" + TenantContext.require() + "/results-history-") || key.contains("..")) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "file_missing", "We could not find the uploaded file. Upload it again.");
            }
            List<List<String>> parsed = Csv.parse(files.read(key, 10L * 1024 * 1024));
            if (!Csv.headerMatches(parsed, COLUMNS)) {
                throw ApiException.badRequest("bad_header", "The columns must be " + String.join(",", COLUMNS) + ".");
            }
            for (Csv.Row r : Csv.dataRows(parsed)) {
                list.add(new HistoryRowIn(r.get(0), r.get(1), toInt(r.get(2)), r.get(3), r.get(4), toInt(r.get(5)), r.get(6), toInt(r.get(7)), toInt(r.get(8))));
                numbers.add(r.number());
            }
        }
        if (list.isEmpty()) throw ApiException.badRequest("empty_file", "There are no rows to import.");
        Map<String, StudentRef> byMatric = new HashMap<>();
        for (StudentRef s : directory.roster().values()) byMatric.put(SheetService.norm(s.matricNumber()), s);
        List<Problem> problems = new ArrayList<>();
        Map<String, List<HistoryResult>> bySemester = new LinkedHashMap<>();
        AuditService.Actor actor = access.actor(cu);
        for (int i = 0; i < list.size(); i++) {
            HistoryRowIn r = list.get(i);
            int no = numbers.get(i);
            StudentRef st = byMatric.get(SheetService.norm(r.matricNumber()));
            if (st == null) { problems.add(new Problem(no, "Unknown matric number " + r.matricNumber())); continue; }
            if (r.session() == null || !r.session().trim().matches("\\d{4}/\\d{4}")) { problems.add(new Problem(no, "Write the session as 2025/2026")); continue; }
            if (r.semester() == null || (r.semester() != 1 && r.semester() != 2)) { problems.add(new Problem(no, "Semester must be 1 or 2")); continue; }
            if (r.courseCode() == null || r.courseCode().isBlank()) { problems.add(new Problem(no, "Enter the course code")); continue; }
            if (r.units() == null || r.units() < 1 || r.units() > 12) { problems.add(new Problem(no, "Units must be 1 to 12")); continue; }
            if (r.grade() == null || r.grade().isBlank() || r.point() == null || r.point() < 0 || r.point() > 7) { problems.add(new Problem(no, "Enter the grade and its point (0 to 7)")); continue; }
            HistoryResult h = new HistoryResult();
            h.setId(UUID.randomUUID());
            h.setStudentId(st.id());
            h.setSessionName(r.session().trim());
            h.setSemesterNumber(r.semester());
            h.setCourseCode(r.courseCode().trim().toUpperCase(Locale.ROOT));
            h.setCourseTitle(r.courseTitle());
            h.setUnits(r.units());
            h.setGrade(r.grade().trim().toUpperCase(Locale.ROOT));
            h.setPoint(r.point());
            h.setTotal(r.total());
            h.setImportedAt(clock.instant());
            h.setImportedByName(actor.name());
            bySemester.computeIfAbsent(st.id() + "|" + h.getSessionName() + "|" + h.getSemesterNumber(), k -> new ArrayList<>()).add(h);
        }
        int added = 0, replaced = 0;
        for (Map.Entry<String, List<HistoryResult>> e : bySemester.entrySet()) {
            HistoryResult first = e.getValue().get(0);
            List<HistoryResult> old = history.forStudent(first.getStudentId()).stream()
                    .filter(h -> h.getSessionName().equals(first.getSessionName()) && h.getSemesterNumber() == first.getSemesterNumber()).toList();
            if (!old.isEmpty()) { replaced++; history.deleteAll(old); history.flush(); }
            history.saveAll(e.getValue());
            added += e.getValue().size();
        }
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "RESULTS_HISTORY_IMPORTED", "history_results", null,
                actor.name() + " imported " + added + " earlier course results (" + problems.size() + " rows skipped)", null,
                Map.of("added", added, "replacedSemesters", replaced, "fileName", String.valueOf(in.fileName()))));
        return new com.odel.results.dto.MiscDtos.HistoryResult(added, replaced, problems);
    }

    static Integer toInt(String s) {
        try {
            return s == null || s.isBlank() ? null : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
