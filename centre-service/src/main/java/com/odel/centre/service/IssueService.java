package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.dto.OperationsDtos.IssueDetail;
import com.odel.centre.dto.OperationsDtos.IssueHistory;
import com.odel.centre.dto.OperationsDtos.IssueIn;
import com.odel.centre.dto.OperationsDtos.IssuePage;
import com.odel.centre.dto.OperationsDtos.IssueRow;
import com.odel.centre.dto.OperationsDtos.IssueUpdateIn;
import com.odel.centre.dto.OperationsDtos.Ref;
import com.odel.centre.dto.PeerDtos.CbtRoom;
import com.odel.centre.dto.PeerDtos.CentreCoordinator;
import com.odel.centre.dto.PeerDtos.CentreRef;
import com.odel.centre.dto.PeerDtos.StaffMember;
import com.odel.centre.dto.PeerDtos.StaffView;
import com.odel.centre.entity.CentreIssue;
import com.odel.centre.entity.CentreIssueUpdate;
import com.odel.centre.repository.CentreIssueRepository;
import com.odel.centre.repository.CentreIssueUpdateRepository;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * CT-03 … CT-05b centre issues log (power, internet, equipment, security, other): the coordinator logs an issue at her centre; the ODeL
 * office (admin, director) and the exam officers see every centre's issues and reply; each update may move the issue to assigned or
 * resolved (or reopen it) and is kept in its history. An issue that affects exams tells the ODeL admins and the exam officers at once.
 * Management reads.
 */
@Service
public class IssueService {
    static final Set<Role> SEE_ALL = EnumSet.of(Role.ODEL_ADMIN, Role.ODEL_DIRECTOR, Role.MANAGEMENT, Role.EXAM_OFFICER);
    static final Set<Role> REPLY_ALL = EnumSet.of(Role.ODEL_ADMIN, Role.ODEL_DIRECTOR, Role.EXAM_OFFICER);

    private final CentreIssueRepository issues;
    private final CentreIssueUpdateRepository updates;
    private final CentreAccess access;
    private final Directory directory;
    private final PeerClient peers;
    private final Notifier notifier;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    public IssueService(CentreIssueRepository issues, CentreIssueUpdateRepository updates, CentreAccess access, Directory directory, PeerClient peers,
                        Notifier notifier, AuditService audit, TransactionTemplate tx, Clock clock) {
        this.issues = issues;
        this.updates = updates;
        this.access = access;
        this.directory = directory;
        this.peers = peers;
        this.notifier = notifier;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    /** CT-03 (one centre) and CT-05 (every centre the caller sees): by status (ACTIVE = open or assigned, the default), newest first. */
    public IssuePage list(CurrentUser cu, UUID centreId, String status, Boolean affectsExams, String q, int page, int size) {
        List<UUID> centreIds = centresSeen(cu, centreId);
        List<String> statuses = statuses(status);
        int pageSize = Math.min(Math.max(size, 1), 100);
        int pageNumber = Math.max(page, 0);
        String pattern = "%" + (q == null ? "" : q.trim().toLowerCase(Locale.ROOT)) + "%";
        boolean examsOnly = Boolean.TRUE.equals(affectsExams);
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String known : IssueRules.STATUSES) {
            counts.put(known, 0L);
        }
        if (centreIds.isEmpty()) {
            return new IssuePage(List.of(), pageNumber, pageSize, 0, counts);
        }
        Page<CentreIssue> found = issues.search(centreIds, statuses, examsOnly, pattern, PageRequest.of(pageNumber, pageSize));
        List<IssueRow> rows = new ArrayList<>();
        for (CentreIssue issue : found.getContent()) {
            rows.add(row(issue));
        }
        for (Object[] count : issues.countByStatus(centreIds)) {
            counts.put((String) count[0], (Long) count[1]);
        }
        return new IssuePage(rows, pageNumber, pageSize, found.getTotalElements(), counts);
    }

    static List<String> statuses(String status) {
        String wanted = status == null || status.isBlank() ? "ACTIVE" : status.trim().toUpperCase(Locale.ROOT);
        if (wanted.equals("ACTIVE")) {
            return List.of("OPEN", "ASSIGNED");
        }
        if (wanted.equals("ALL")) {
            return IssueRules.STATUSES;
        }
        if (!IssueRules.STATUSES.contains(wanted)) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose a status.", Map.of("status", "Use ACTIVE, OPEN, ASSIGNED, RESOLVED or ALL."));
        }
        return List.of(wanted);
    }

    /** CT-04: the coordinator (or the ODeL admin) logs an issue; when it affects exams the ODeL admins and exam officers are told. */
    public IssueDetail log(CurrentUser cu, UUID centreId, IssueIn in) {
        CentreRef centre = access.centre(cu, centreId, CentreAccess.What.WRITE);
        if (in == null) {
            throw ApiException.badRequest("invalid", "Describe the issue.");
        }
        Map<String, String> problems = new LinkedHashMap<>();
        String type = in.type() == null ? "" : in.type().trim().toUpperCase(Locale.ROOT);
        if (!IssueRules.TYPES.contains(type)) {
            problems.put("type", "Choose power, internet, equipment, security or other.");
        }
        String title = in.title() == null ? "" : in.title().trim();
        if (title.length() < 3 || title.length() > 200) {
            problems.put("title", "Say what is wrong in a few words (up to 200 characters).");
        }
        String description = in.description() == null || in.description().isBlank() ? null : in.description().trim();
        if (description != null && description.length() > 2000) {
            problems.put("description", "Keep the details under 2,000 characters.");
        }
        CbtRoom room = null;
        if (in.roomId() != null) {
            room = roomOf(centre.id(), in.roomId());
            if (room == null) {
                problems.put("roomId", "Choose a room of " + centre.name() + ".");
            }
        }
        if (!problems.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the highlighted fields.", problems);
        }
        AuditService.Actor actor = access.actor(cu);
        Instant now = clock.instant();
        CbtRoom finalRoom = room;
        CentreIssue saved = tx.execute(status -> {
            CentreIssue issue = new CentreIssue();
            issue.setId(UUID.randomUUID());
            issue.setCentreId(centre.id());
            issue.setCentreName(centre.name());
            issue.setType(type);
            issue.setTitle(title);
            issue.setDescription(description);
            issue.setRoomId(finalRoom == null ? null : finalRoom.id());
            issue.setRoomName(finalRoom == null ? null : finalRoom.name());
            issue.setAffectsExams(Boolean.TRUE.equals(in.affectsExams()));
            issue.setStatus("OPEN");
            issue.setLoggedById(cu.userId());
            issue.setLoggedByName(actor.name());
            issue.setCreatedAt(now);
            issue.setUpdatedAt(now);
            issues.save(issue);
            history(issue, null, "OPEN", null, "Logged: " + title, actor, now);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_ISSUE_LOGGED", "centre_issue", issue.getId(),
                    "Logged an issue at " + centre.name() + ": " + title, null, Map.of("type", type, "affectsExams", issue.isAffectsExams())));
            return issue;
        });
        if (saved.isAffectsExams()) {
            tellOffice(saved);
        }
        return detail(cu, saved);
    }

    /** CT-03b / CT-05b: one issue with its history. */
    public IssueDetail one(CurrentUser cu, UUID id) {
        CentreIssue issue = find(id);
        requireSees(cu, issue);
        return detail(cu, issue);
    }

    /** CT-03c "Add an update" / CT-05b "Post reply": a note, and optionally a new status (assigned needs a name); the coordinator is told. */
    public IssueDetail update(CurrentUser cu, UUID id, IssueUpdateIn in) {
        CentreIssue issue = find(id);
        requireSees(cu, issue);
        requireReply(cu, issue);
        String note = in == null || in.note() == null ? "" : in.note().trim();
        if (note.length() < 2) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Write the update.", Map.of("note", "What has changed?"));
        }
        if (note.length() > 2000) {
            note = note.substring(0, 2000);
        }
        String assignedTo = in.assignedTo() == null || in.assignedTo().isBlank() ? null : in.assignedTo().trim();
        String next = IssueRules.next(issue.getStatus(), in.status(), assignedTo);
        AuditService.Actor actor = access.actor(cu);
        Instant now = clock.instant();
        String finalNote = note;
        CentreIssue saved = tx.execute(status -> {
            CentreIssue row = find(id);
            String before = row.getStatus();
            row.setStatus(next);
            if (assignedTo != null) {
                row.setAssignedTo(assignedTo.length() > 200 ? assignedTo.substring(0, 200) : assignedTo);
            }
            if (next.equals("RESOLVED") && !before.equals("RESOLVED")) {
                row.setResolvedAt(now);
            }
            if (!next.equals("RESOLVED")) {
                row.setResolvedAt(null);
            }
            row.setUpdatedAt(now);
            issues.save(row);
            history(row, before, next, assignedTo, finalNote, actor, now);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_ISSUE_UPDATED", "centre_issue", row.getId(),
                    "Updated the issue \"" + row.getTitle() + "\" at " + row.getCentreName() + ": " + IssueRules.statusLabel(next),
                    Map.of("status", before), Map.of("status", next, "note", finalNote)));
            return row;
        });
        if (cu.activeRole() != Role.CENTRE_COORDINATOR) {
            tellCoordinator(saved, actor.name(), finalNote);
        }
        return detail(cu, saved);
    }

    // ------------------------------------------------------------------ access

    /** The centres whose issues the caller sees: every centre for the office and the exam officers, else her centres (or one asked for). */
    private List<UUID> centresSeen(CurrentUser cu, UUID centreId) {
        Role role = cu.activeRole();
        if (role != null && SEE_ALL.contains(role)) {
            if (centreId != null) {
                requireKnown(centreId);
                return List.of(centreId);
            }
            List<UUID> all = new ArrayList<>();
            for (CentreRef centre : directory.centres()) {
                all.add(centre.id());
            }
            return all;
        }
        if (role != Role.CENTRE_COORDINATOR) {
            throw ApiException.forbidden();
        }
        Set<UUID> mine = coordinated(cu.userId());
        if (centreId != null) {
            access.centre(cu, centreId, CentreAccess.What.READ);
            return List.of(centreId);
        }
        return new ArrayList<>(mine);
    }

    private void requireSees(CurrentUser cu, CentreIssue issue) {
        Role role = cu.activeRole();
        if (role != null && SEE_ALL.contains(role)) {
            return;
        }
        if (role != Role.CENTRE_COORDINATOR) {
            throw ApiException.forbidden();
        }
        if (!coordinated(cu.userId()).contains(issue.getCentreId())) {
            throw CentreAccess.notYourCentre(issue.getCentreName());
        }
    }

    /** Replying: the office and exam officers anywhere, the coordinator at her centres; management is read-only. */
    static void requireReply(CurrentUser cu, CentreIssue issue) {
        Role role = cu.activeRole();
        if (role == Role.CENTRE_COORDINATOR || (role != null && REPLY_ALL.contains(role))) {
            return;
        }
        throw CentreAccess.readOnly();
    }

    private Set<UUID> coordinated(UUID userId) {
        Set<UUID> mine = new LinkedHashSet<>();
        for (CentreCoordinator coordinator : peers.coordinators()) {
            if (userId.equals(coordinator.userId())) {
                mine.add(coordinator.centreId());
            }
        }
        return mine;
    }

    private void requireKnown(UUID centreId) {
        if (access.find(centreId).isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that study centre.");
        }
    }

    // ------------------------------------------------------------------ views and messages

    /** "Centre coordinator" for the stored CENTRE_COORDINATOR (people read the history, not role codes). */
    private static String roleLabel(String roleName) {
        if (roleName == null) {
            return null;
        }
        for (Role role : Role.values()) {
            if (role.name().equals(roleName)) {
                return role.label();
            }
        }
        return roleName;
    }

    private IssueDetail detail(CurrentUser cu, CentreIssue issue) {
        List<IssueHistory> history = new ArrayList<>();
        for (CentreIssueUpdate update : updates.forIssue(issue.getId())) {
            history.add(new IssueHistory(
                    update.getAt(),
                    update.getByName(),
                    roleLabel(update.getByRole()),
                    update.getStatusFrom(),
                    update.getStatusTo(),
                    update.getAssignedTo(),
                    update.getNote()));
        }
        Role role = cu.activeRole();
        boolean canUpdate = role == Role.CENTRE_COORDINATOR || (role != null && REPLY_ALL.contains(role));
        return new IssueDetail(row(issue), issue.getDescription(), history, canUpdate);
    }

    static IssueRow row(CentreIssue issue) {
        return new IssueRow(
                issue.getId(),
                new Ref(issue.getCentreId(), issue.getCentreName()),
                issue.getType(),
                IssueRules.typeLabel(issue.getType()),
                issue.getTitle(),
                issue.getRoomName(),
                issue.isAffectsExams(),
                issue.getStatus(),
                IssueRules.statusLabel(issue.getStatus()),
                issue.getAssignedTo(),
                issue.getLoggedByName(),
                issue.getCreatedAt(),
                issue.getUpdatedAt());
    }

    private void history(CentreIssue issue, String from, String to, String assignedTo, String note, AuditService.Actor actor, Instant at) {
        CentreIssueUpdate update = new CentreIssueUpdate();
        update.setId(UUID.randomUUID());
        update.setIssueId(issue.getId());
        update.setStatusFrom(from);
        update.setStatusTo(to);
        update.setAssignedTo(assignedTo);
        update.setNote(note);
        update.setByName(actor.name());
        update.setByRole(actor.role());
        update.setAt(at);
        updates.save(update);
    }

    /** "The exams unit is told when an issue affects an exam room": the ODeL admins and the exam officers, by email and bell. */
    private void tellOffice(CentreIssue issue) {
        List<Notifier.To> to = new ArrayList<>();
        Set<UUID> seen = new LinkedHashSet<>();
        List<StaffMember> staff = new ArrayList<>(peers.staff("ODEL_ADMIN"));
        staff.addAll(peers.staff("EXAM_OFFICER"));
        for (StaffMember member : staff) {
            if (seen.add(member.id())) {
                to.add(new Notifier.To(member.id(), member.email(), member.fullName()));
            }
        }
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("centre", issue.getCentreName());
        vars.put("issue", issue.getTitle());
        vars.put("type", IssueRules.typeLabel(issue.getType()));
        vars.put("affects", "It affects exams in the next 7 days.");
        vars.put("description", issue.getDescription() == null ? "" : issue.getDescription());
        vars.put("loggedBy", issue.getLoggedByName());
        notifier.send(to, "centre.issue_logged", vars, "/staff/centres/issues/" + issue.getId());
    }

    /** The coordinator of the issue's centre hears about the office's reply. */
    private void tellCoordinator(CentreIssue issue, String by, String note) {
        List<Notifier.To> to = new ArrayList<>();
        for (CentreCoordinator coordinator : peers.coordinators()) {
            if (coordinator.centreId().equals(issue.getCentreId()) && coordinator.userId() != null) {
                StaffView person = peers.user(coordinator.userId());
                String email = person == null ? null : person.email();
                String name = person == null ? null : person.fullName();
                to.add(new Notifier.To(coordinator.userId(), email, name));
            }
        }
        if (to.isEmpty()) {
            return;
        }
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("centre", issue.getCentreName());
        vars.put("issue", issue.getTitle());
        vars.put("status", IssueRules.statusLabel(issue.getStatus()));
        vars.put("by", by);
        vars.put("note", note);
        notifier.send(to, "centre.issue_updated", vars, "/staff/centres/issues/" + issue.getId());
    }

    private CbtRoom roomOf(UUID centreId, UUID roomId) {
        for (CbtRoom room : directory.rooms(centreId)) {
            if (room.id().equals(roomId)) {
                return room;
            }
        }
        return null;
    }

    private CentreIssue find(UUID id) {
        return issues.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that issue."));
    }
}
