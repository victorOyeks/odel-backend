package com.odel.assessment.service;

import com.odel.assessment.client.PeerClient;
import com.odel.assessment.dto.AssessmentDtos.CourseRef;
import com.odel.assessment.dto.AssessmentDtos.CourseView;
import com.odel.assessment.dto.AssessmentDtos.WeightIn;
import com.odel.assessment.dto.AssessmentDtos.WeightsIn;
import com.odel.assessment.dto.GradebookDtos.*;
import com.odel.assessment.dto.PeerDtos.CaApplied;
import com.odel.assessment.dto.PeerDtos.CaIn;
import com.odel.assessment.dto.PeerDtos.CaItem;
import com.odel.assessment.dto.PeerDtos.CourseStudent;
import com.odel.assessment.entity.Assessment;
import com.odel.assessment.entity.CourseworkSent;
import com.odel.assessment.repository.AssessmentRepository;
import com.odel.assessment.repository.CourseworkSentRepository;
import com.odel.assessment.service.CourseAccess.CourseSeat;
import com.odel.assessment.service.CourseAccess.Term;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * Coursework weights (AB-06, AB-06b), the gradebook (MK-06 … MK-06d) with its Excel export, and sending each student's CA to the B6
 * score sheet (MK-07) through results-service's coursework hook.
 */
@Service
public class GradebookService {
    private final AssessmentRepository assessments;
    private final CourseworkSentRepository sent;
    private final CourseAccess access;
    private final AssessmentService assessmentService;
    private final CourseworkMarks marks;
    private final PeerClient peers;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public GradebookService(AssessmentRepository assessments, CourseworkSentRepository sent, CourseAccess access, AssessmentService assessmentService,
                            CourseworkMarks marks, PeerClient peers, AuditService audit, TransactionTemplate tx, Clock clock) {
        this.assessments = assessments;
        this.sent = sent;
        this.access = access;
        this.assessmentService = assessmentService;
        this.marks = marks;
        this.peers = peers;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ weights

    /** Sets how much each assessment counts; the weights must add up to the course's CA total (lecturer). */
    public CourseView setWeights(CurrentUser cu, UUID courseId, WeightsIn in) {
        CourseSeat seat = access.seat(cu, courseId);
        CourseAccess.requireLecturer(seat);
        Term term = access.currentTerm();
        int caTotal = access.caTotal(courseId, term.sessionId());
        List<Assessment> list = assessments.forCourse(courseId, term.semesterId());
        Map<UUID, BigDecimal> wanted = wantedWeights(list, in, caTotal);
        checkTotal(list, wanted, caTotal);
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(status -> {
            for (Assessment assessment : assessments.forCourse(courseId, term.semesterId())) {
                if (wanted.containsKey(assessment.getId())) {
                    assessment.setWeight(wanted.get(assessment.getId()));
                    assessment.setUpdatedAt(clock.instant());
                    assessments.save(assessment);
                }
            }
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "ASSESSMENT_WEIGHTS_SET", "course", courseId,
                    actor.name() + " set the coursework weights of " + seat.code(), null, weightsByTitle(list, wanted)));
        });
        return assessmentService.course(cu, courseId);
    }

    /** The new weights by assessment id; each 0 … CA total in halves, and each one of this course. */
    private static Map<UUID, BigDecimal> wantedWeights(List<Assessment> list, WeightsIn in, int caTotal) {
        Set<UUID> ofCourse = new HashSet<>();
        for (Assessment assessment : list) {
            ofCourse.add(assessment.getId());
        }
        Map<UUID, BigDecimal> wanted = new HashMap<>();
        Map<String, String> problems = new LinkedHashMap<>();
        for (WeightIn item : in == null || in.items() == null ? List.<WeightIn>of() : in.items()) {
            if (item.assessmentId() == null || !ofCourse.contains(item.assessmentId())) {
                throw ApiException.notFound();
            }
            BigDecimal weight = item.weight();
            boolean bad = weight == null || weight.signum() < 0 || weight.compareTo(BigDecimal.valueOf(caTotal)) > 0 || !QuestionBankService.isHalf(weight);
            if (bad) {
                problems.put(item.assessmentId().toString(), "Enter 0 to " + caTotal + " (halves allowed).");
            } else {
                wanted.put(item.assessmentId(), weight);
            }
        }
        if (!problems.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", problems.values().iterator().next(), problems);
        }
        return wanted;
    }

    /** 400 weights_do_not_add_up with the fields that pushed it over (or the sentence that says how much is missing). */
    static void checkTotal(List<Assessment> list, Map<UUID, BigDecimal> wanted, int caTotal) {
        BigDecimal total = BigDecimal.ZERO;
        for (Assessment assessment : list) {
            BigDecimal weight = wanted.containsKey(assessment.getId()) ? wanted.get(assessment.getId()) : assessment.getWeight();
            if (weight != null) {
                total = total.add(weight);
            }
        }
        BigDecimal target = BigDecimal.valueOf(caTotal);
        int difference = total.compareTo(target);
        if (difference == 0) {
            return;
        }
        String totalText = Labels.mark(total);
        String gap = Labels.mark(total.subtract(target).abs());
        String message;
        Map<String, String> fields = new LinkedHashMap<>();
        if (difference > 0) {
            message = "The weights add up to " + totalText + ", but coursework is out of " + caTotal + ". Lower one of them by " + gap + ".";
            for (UUID id : wanted.keySet()) {
                fields.put(id.toString(), message);
            }
        } else {
            message = "The weights add up to " + totalText + ", but coursework is out of " + caTotal + ". Add " + gap + " more.";
        }
        throw ApiException.fields(HttpStatus.BAD_REQUEST, "weights_do_not_add_up", message, fields);
    }

    private static Map<String, Object> weightsByTitle(List<Assessment> list, Map<UUID, BigDecimal> wanted) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Assessment assessment : list) {
            if (wanted.containsKey(assessment.getId())) {
                out.put(assessment.getTitle(), Labels.mark(wanted.get(assessment.getId())));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ gradebook (MK-06)

    /** One page of the class with each mark, what it counts for, the CA, and what was last sent to the score sheet. */
    public Gradebook gradebook(CurrentUser cu, UUID courseId, String search, UUID centreId, int page, int size) {
        CourseSeat seat = access.seat(cu, courseId);
        Term term = access.currentTerm();
        int caTotal = access.caTotal(courseId, term.sessionId());
        List<Assessment> columns = columns(courseId, term.semesterId());
        List<CourseStudent> students = visibleStudents(seat, peers.classList(courseId, term.semesterId()), search, centreId);
        int pageSize = Paging.size(size);
        int from = Math.min(Math.max(page, 0) * pageSize, students.size());
        int to = Math.min(from + pageSize, students.size());
        List<CourseStudent> pageStudents = students.subList(from, to);
        Map<UUID, CourseworkSent> sentByStudent = sentByStudent(courseId, term.semesterId());
        List<Row> rows = rows(columns, pageStudents, sentByStudent);
        int changes = changesSinceSending(columns, students, sentByStudent);
        return new Gradebook(new CourseRef(seat.courseId(), seat.code(), seat.title()), caTotal, weightsAddUp(courseId, term, caTotal),
                columnViews(columns), rows, Math.max(page, 0), pageSize, students.size(), sentSummary(sentByStudent), changes);
    }

    /** The published assessments of the course this semester, in due order. */
    private List<Assessment> columns(UUID courseId, UUID semesterId) {
        List<Assessment> out = new ArrayList<>();
        for (Assessment assessment : assessments.forCourse(courseId, semesterId)) {
            if (!assessment.isDraft()) {
                out.add(assessment);
            }
        }
        out.sort(Comparator.comparing(Assessment::getClosesAt));
        return out;
    }

    /** Every assessment of the course (drafts too) counts towards the total of the weights. */
    private boolean weightsAddUp(UUID courseId, Term term, int caTotal) {
        List<Rollup.Column> all = new ArrayList<>();
        for (Assessment assessment : assessments.forCourse(courseId, term.semesterId())) {
            all.add(CourseworkMarks.column(assessment));
        }
        return Rollup.weightsAddUp(all, caTotal);
    }

    private static List<CourseStudent> visibleStudents(CourseSeat seat, List<CourseStudent> classList, String search, UUID centreId) {
        String needle = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        List<CourseStudent> out = new ArrayList<>();
        for (CourseStudent student : classList) {
            if (!seat.marksOrViews(student.centreId())) {
                continue;
            }
            if (centreId != null && !centreId.equals(student.centreId())) {
                continue;
            }
            boolean matches = needle.isEmpty() || student.fullName().toLowerCase(Locale.ROOT).contains(needle)
                    || student.matricNumber().toLowerCase(Locale.ROOT).contains(needle);
            if (matches) {
                out.add(student);
            }
        }
        out.sort(Comparator.comparing(CourseStudent::fullName));
        return out;
    }

    private List<Row> rows(List<Assessment> columns, List<CourseStudent> students, Map<UUID, CourseworkSent> sentByStudent) {
        List<UUID> ids = new ArrayList<>();
        for (CourseStudent student : students) {
            ids.add(student.studentId());
        }
        Map<UUID, Map<UUID, CourseworkMarks.Cell>> cells = marks.cells(columns, ids, clock.instant(), false);
        List<Row> rows = new ArrayList<>();
        for (CourseStudent student : students) {
            Map<UUID, CourseworkMarks.Cell> row = cells.getOrDefault(student.studentId(), Map.of());
            List<CellView> cellViews = new ArrayList<>();
            for (Assessment assessment : columns) {
                CourseworkMarks.Cell cell = row.get(assessment.getId());
                cellViews.add(new CellView(assessment.getId(), cell.mark(), cell.counts(), cell.tag()));
            }
            BigDecimal ca = CourseworkMarks.ca(row);
            CourseworkSent last = sentByStudent.get(student.studentId());
            BigDecimal sentCa = last == null ? null : last.getCa();
            boolean changed = sentCa != null && sentCa.compareTo(ca) != 0;
            StudentRef ref = new StudentRef(student.studentId(), student.matricNumber(), student.fullName(), student.centreName());
            rows.add(new Row(ref, cellViews, ca, sentCa, changed));
        }
        return rows;
    }

    /** How many students' CA differs from what was last sent (worked out for the whole class in three queries). */
    private int changesSinceSending(List<Assessment> columns, List<CourseStudent> students, Map<UUID, CourseworkSent> sentByStudent) {
        if (sentByStudent.isEmpty()) {
            return 0;
        }
        Map<UUID, BigDecimal> current = classCa(columns, students);
        int changes = 0;
        for (Map.Entry<UUID, CourseworkSent> last : sentByStudent.entrySet()) {
            BigDecimal now = current.get(last.getKey());
            if (now != null && now.compareTo(last.getValue().getCa()) != 0) {
                changes++;
            }
        }
        return changes;
    }

    private Map<UUID, BigDecimal> classCa(List<Assessment> columns, List<CourseStudent> students) {
        List<UUID> ids = new ArrayList<>();
        for (CourseStudent student : students) {
            ids.add(student.studentId());
        }
        Map<UUID, Map<UUID, CourseworkMarks.Cell>> cells = marks.cells(columns, ids, clock.instant(), false);
        Map<UUID, BigDecimal> out = new HashMap<>();
        for (UUID id : ids) {
            out.put(id, CourseworkMarks.ca(cells.get(id)));
        }
        return out;
    }

    private Map<UUID, CourseworkSent> sentByStudent(UUID courseId, UUID semesterId) {
        Map<UUID, CourseworkSent> out = new HashMap<>();
        for (CourseworkSent row : sent.forCourse(courseId, semesterId)) {
            out.put(row.getStudentId(), row);
        }
        return out;
    }

    private static Sent sentSummary(Map<UUID, CourseworkSent> sentByStudent) {
        if (sentByStudent.isEmpty()) {
            return null;
        }
        Instant latest = null;
        for (CourseworkSent row : sentByStudent.values()) {
            if (latest == null || row.getSentAt().isAfter(latest)) {
                latest = row.getSentAt();
            }
        }
        return new Sent(latest, Labels.at(latest), sentByStudent.size());
    }

    private static List<Column> columnViews(List<Assessment> columns) {
        List<Column> out = new ArrayList<>();
        for (Assessment assessment : columns) {
            out.add(new Column(assessment.getId(), assessment.getTitle(), assessment.getWeight(), assessment.getTotalMarks()));
        }
        return out;
    }

    /** The whole gradebook as an Excel file: matric number, name, centre, each assessment's mark, CA. */
    public byte[] excel(CurrentUser cu, UUID courseId) {
        CourseSeat seat = access.seat(cu, courseId);
        Term term = access.currentTerm();
        List<Assessment> columns = columns(courseId, term.semesterId());
        List<CourseStudent> students = visibleStudents(seat, peers.classList(courseId, term.semesterId()), null, null);
        List<Row> rows = rows(columns, students, Map.of());
        List<String> header = new ArrayList<>(List.of("Matric number", "Name", "Centre"));
        for (Assessment assessment : columns) {
            header.add(assessment.getTitle() + " (of " + Labels.mark(assessment.getTotalMarks()) + ")");
        }
        header.add("Coursework (CA)");
        List<List<Object>> lines = new ArrayList<>();
        for (Row row : rows) {
            List<Object> line = new ArrayList<>();
            line.add(row.student().matricNumber());
            line.add(row.student().fullName());
            line.add(row.student().centreName());
            for (CellView cell : row.cells()) {
                line.add(cellText(cell));
            }
            line.add(row.ca());
            lines.add(line);
        }
        return Xlsx.sheet(seat.code() + " gradebook", header, lines);
    }

    private static Object cellText(CellView cell) {
        if (cell.mark() == null) {
            return cell.tag() == null ? "" : cell.tag();
        }
        if (cell.tag() == null) {
            return cell.mark();
        }
        return Labels.mark(cell.mark()) + " (" + cell.tag() + ")";
    }

    // ------------------------------------------------------------------ send to the score sheet (MK-07)

    /** Sends every student's CA to the B6 score sheet (source "From assessments") and remembers what was sent. */
    public SendResult send(CurrentUser cu, UUID courseId) {
        CourseSeat seat = access.seat(cu, courseId);
        CourseAccess.requireLecturer(seat);
        Term term = access.currentTerm();
        int caTotal = access.caTotal(courseId, term.sessionId());
        if (!weightsAddUp(courseId, term, caTotal)) {
            throw new ApiException(HttpStatus.CONFLICT, "weights_do_not_add_up",
                    "The weights do not add up to " + caTotal + " yet. Fix them under Coursework weighting, then send.");
        }
        List<Assessment> columns = columns(courseId, term.semesterId());
        List<CourseStudent> students = peers.classList(courseId, term.semesterId());
        Map<UUID, BigDecimal> caByStudent = classCa(columns, students);
        List<CaItem> items = new ArrayList<>();
        for (CourseStudent student : students) {
            items.add(new CaItem(student.studentId(), caByStudent.get(student.studentId())));
        }
        CaApplied applied = pushToScoreSheet(seat, courseId, term, items);
        Instant now = clock.instant();
        AuditService.Actor actor = access.actor(cu);
        tx.executeWithoutResult(status -> remember(courseId, term.semesterId(), caByStudent, now, actor, seat, applied));
        return new SendResult(applied.applied(), applied.skipped(), now);
    }

    private CaApplied pushToScoreSheet(CourseSeat seat, UUID courseId, Term term, List<CaItem> items) {
        try {
            return peers.sendCa(new CaIn(courseId, term.semesterId(), "COURSEWORK", items));
        } catch (ApiException e) {
            if (e.status() == HttpStatus.CONFLICT) {
                throw new ApiException(HttpStatus.CONFLICT, "sheet_locked",
                        "The " + seat.code() + " score sheet is already submitted. Ask for a change on the score sheet instead.");
            }
            throw e;
        }
    }

    private void remember(UUID courseId, UUID semesterId, Map<UUID, BigDecimal> caByStudent, Instant now, AuditService.Actor actor,
                          CourseSeat seat, CaApplied applied) {
        Map<UUID, CourseworkSent> existing = sentByStudent(courseId, semesterId);
        List<CourseworkSent> rows = new ArrayList<>();
        for (Map.Entry<UUID, BigDecimal> entry : caByStudent.entrySet()) {
            CourseworkSent row = existing.get(entry.getKey());
            if (row == null) {
                row = new CourseworkSent();
                row.setId(UUID.randomUUID());
                row.setCourseId(courseId);
                row.setSemesterId(semesterId);
                row.setStudentId(entry.getKey());
            }
            row.setCa(entry.getValue());
            row.setSentAt(now);
            rows.add(row);
        }
        sent.saveAll(rows);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "ASSESSMENT_CA_SENT", "course", courseId,
                actor.name() + " sent " + seat.code() + " coursework to the score sheet (" + applied.applied() + " students)", null,
                Map.of("applied", applied.applied(), "skipped", applied.skipped())));
    }
}
