package com.odel.academic.service;

import com.odel.academic.client.IdentityClient;
import com.odel.academic.client.NotificationClient;
import com.odel.academic.dto.PeerDtos.Staff;
import com.odel.academic.dto.StaffingDtos.*;
import com.odel.academic.entity.AcademicSession;
import com.odel.academic.entity.Centre;
import com.odel.academic.entity.StaffAssignment;
import com.odel.academic.repository.CentreRepository;
import com.odel.academic.repository.SessionRepository;
import com.odel.academic.repository.StaffAssignmentRepository;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.tenancy.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Clock;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Centre coordinators: the staffing (centre → coordinator, per session) is the one source of truth that registration,
 * content and live use for a coordinator's centres. Every change here also makes the person's Centre coordinator roles in
 * identity-service list exactly the centres they coordinate in the live sessions (the active one and the one being set up),
 * in the same transaction: if identity-service refuses, the staffing change rolls back.
 */
@Service
public class CoordinatorService {
    private static final Logger log = LoggerFactory.getLogger(CoordinatorService.class);
    private final StaffAssignmentRepository assignments;
    private final CentreRepository centres;
    private final SessionRepository sessionRepo;
    private final SessionService sessions;
    private final IdentityClient identity;
    private final NotificationClient notifications;
    private final AuditService audit;
    private final Clock clock;

    public CoordinatorService(StaffAssignmentRepository assignments, CentreRepository centres, SessionRepository sessionRepo, SessionService sessions,
                              IdentityClient identity, NotificationClient notifications, AuditService audit, Clock clock) {
        this.assignments = assignments;
        this.centres = centres;
        this.sessionRepo = sessionRepo;
        this.sessions = sessions;
        this.identity = identity;
        this.notifications = notifications;
        this.audit = audit;
        this.clock = clock;
    }

    /** Raised when the live sessions change (a session made active or added); the roles follow after commit. */
    public record SessionsChanged(UUID tenantId) {}

    // ---- reading

    /** The active session and the one being set up. */
    Set<UUID> liveSessions() {
        Set<UUID> out = new LinkedHashSet<>();
        sessionRepo.findFirstByStatus(AcademicSession.Status.ACTIVE).ifPresent(s -> out.add(s.getId()));
        sessions.current().ifPresent(s -> out.add(s.getId()));
        return out;
    }

    private List<CoordinatorRules.Seat> seats() {
        return assignments.findByKind(StaffAssignment.Kind.COORDINATOR).stream()
                .map(a -> new CoordinatorRules.Seat(a.getSessionId(), a.getCentreId(), a.getUserId())).toList();
    }

    Map<UUID, UUID> coordinatorByCentre(UUID sessionId) {
        return assignments.findBySessionId(sessionId).stream().filter(a -> a.getKind() == StaffAssignment.Kind.COORDINATOR && a.getCentreId() != null)
                .collect(Collectors.toMap(StaffAssignment::getCentreId, StaffAssignment::getUserId, (a, b) -> a));
    }

    /** What each person's Centre coordinator roles must be: one per centre they coordinate in a live session. */
    @Transactional(readOnly = true)
    public List<CoordinatorRoles> mirror(Collection<UUID> userIds) {
        Map<UUID, Set<UUID>> by = CoordinatorRules.centresByUser(seats(), liveSessions());
        Map<UUID, Centre> centreById = centres.findAll().stream().collect(Collectors.toMap(Centre::getId, c -> c));
        List<CoordinatorRoles> out = new ArrayList<>();
        for (UUID u : new LinkedHashSet<>(userIds)) {
            if (u == null) continue;
            out.add(new CoordinatorRoles(u, by.getOrDefault(u, Set.of()).stream().map(centreById::get).filter(Objects::nonNull)
                    .sorted(Comparator.comparing(Centre::getName)).map(c -> new CentreLabel(c.getId(), c.getName())).toList()));
        }
        return out;
    }

    /** The signed-in coordinator's centres (live sessions), for the centre switcher on her lists. */
    @Transactional(readOnly = true)
    public MyCentres mine(UUID userId) {
        Set<UUID> ids = CoordinatorRules.centresByUser(seats(), liveSessions()).getOrDefault(userId, Set.of());
        return new MyCentres(centres.sorted().stream().filter(c -> ids.contains(c.getId())).map(c -> new CentreRef(c.getId(), c.getName(), c.getCode())).toList());
    }

    /**
     * Before a save: the person would coordinate exactly {@code wanted} in the session. Who is replaced (with the question to
     * ask) and the warning when they would run more than one centre.
     */
    @Transactional(readOnly = true)
    public CoordinatorCheck check(UUID userId, Collection<UUID> wanted, UUID sessionId) {
        AcademicSession s = sessions.resolve(sessionId);
        Map<UUID, Staff> staff = identity.staffById();
        Staff person = staff.get(userId);
        if (person == null) throw ApiException.notFound();
        return check(person.fullName(), userId, new LinkedHashSet<>(wanted), coordinatorByCentre(s.getId()), staff);
    }

    /** The Centres page and Staffing: the person keeps their centres and gains this one. */
    @Transactional(readOnly = true)
    public CoordinatorCheck checkCentre(UUID centreId, UUID userId, UUID sessionId) {
        centres.findById(centreId).orElseThrow(ApiException::notFound);
        AcademicSession s = sessions.resolve(sessionId);
        Map<UUID, UUID> coord = coordinatorByCentre(s.getId());
        Set<UUID> wanted = coord.entrySet().stream().filter(e -> userId.equals(e.getValue())).map(Map.Entry::getKey).collect(Collectors.toCollection(LinkedHashSet::new));
        wanted.add(centreId);
        Map<UUID, Staff> staff = identity.staffById();
        Staff person = staff.get(userId);
        if (person == null) throw ApiException.notFound();
        return check(person.fullName(), userId, wanted, coord, staff);
    }

    private CoordinatorCheck check(String name, UUID userId, Set<UUID> wanted, Map<UUID, UUID> coord, Map<UUID, Staff> staff) {
        Map<UUID, Centre> centreById = centres.findAll().stream().collect(Collectors.toMap(Centre::getId, c -> c));
        List<Replacement> replacements = new ArrayList<>();
        List<String> existing = new ArrayList<>(), added = new ArrayList<>();
        List<CentreRef> also = new ArrayList<>();
        for (Centre c : centres.sorted()) {
            if (!wanted.contains(c.getId())) continue;
            UUID now = coord.get(c.getId());
            if (userId.equals(now)) {
                existing.add(c.getName());
                also.add(new CentreRef(c.getId(), c.getName(), c.getCode()));
                continue;
            }
            added.add(c.getName());
            if (now != null) {
                Person p = Person.of(now, staff);
                replacements.add(new Replacement(new CentreRef(c.getId(), c.getName(), c.getCode()), p, CoordinatorRules.replaceQuestion(c.getName(), p.fullName(), name)));
            }
        }
        wanted.retainAll(centreById.keySet());
        return new CoordinatorCheck(replacements, CoordinatorRules.warning(name, existing, added), also, wanted.size());
    }

    // ---- writing

    /**
     * Centres page / Staffing: one centre's coordinator in a session. The previous coordinator is replaced and loses the
     * centre's scope; both are audited; the roles of both follow.
     */
    @Transactional
    public CentreRow assign(AcademicSession s, Centre c, UUID userId, boolean notify, Map<UUID, Staff> staff, AuditService.Actor actor, long students) {
        List<StaffAssignment> before = assignments.findBySessionIdAndCentreIdAndKind(s.getId(), c.getId(), StaffAssignment.Kind.COORDINATOR);
        UUID prev = before.stream().map(StaffAssignment::getUserId).findFirst().orElse(null);
        boolean same = userId != null && userId.equals(prev);
        List<String> others = userId == null ? List.of() : coordinatorByCentre(s.getId()).entrySet().stream()
                .filter(e -> userId.equals(e.getValue()) && !e.getKey().equals(c.getId())).map(e -> centres.findById(e.getKey()).map(Centre::getName).orElse(null))
                .filter(Objects::nonNull).sorted().toList();
        assignments.deleteAll(before);
        assignments.flush();
        if (userId != null) assignments.saveAndFlush(seat(s, c.getId(), userId, actor));
        String newName = userId == null ? null : staff.get(userId).fullName();
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "STAFFING_CENTRE_SET", "centre", c.getId(),
                userId == null ? "Removed the coordinator of " + c.getName() + " for " + s.getName()
                        : newName + " coordinates " + c.getName() + " in " + s.getName()
                        + (others.isEmpty() ? "" : " (also " + String.join(", ", others) + ")"), null, null));
        Person replaced = null;
        if (prev != null && !same) {
            replaced = Person.of(prev, staff);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "COORDINATOR_REPLACED", "user", prev,
                    replaced.fullName() + " is no longer coordinator of " + c.getName() + " in " + s.getName()
                            + (newName == null ? "" : ": replaced by " + newName), Map.of("centre", c.getName()), newName == null ? null : Map.of("coordinator", newName)));
        }
        identity.syncCoordinators(mirror(Arrays.asList(userId, same ? null : prev)), actor);
        String warning = userId == null || same ? null : CoordinatorRules.warning(newName, others, List.of(c.getName()));
        if (userId != null && !same && notify) {
            notifications.assigned(staff.get(userId), "Centre coordinator for " + c.getName() + (others.isEmpty() ? "" : " (you also coordinate " + CoordinatorRules.and(others) + ")"), s.getName());
        }
        Person p = userId == null ? null : Person.of(userId, staff);
        return new CentreRow(new CentreRef(c.getId(), c.getName(), c.getCode()), p, students, p == null, replaced, warning);
    }

    /**
     * People & roles (Edit roles, invite): the person coordinates exactly these centres. In the session being set up each
     * centre changes hands to them (the previous coordinator is replaced); centres they no longer want are left without a
     * coordinator in every live session. Answers the roles of everyone affected; identity-service writes them.
     */
    @Transactional
    public CoordinatorMirror setForUser(UUID userId, String fullName, Collection<UUID> wantedIn, boolean notify, AuditService.Actor actor) {
        Set<UUID> wanted = new LinkedHashSet<>(wantedIn == null ? List.of() : wantedIn);
        Map<UUID, Centre> centreById = centres.findAll().stream().collect(Collectors.toMap(Centre::getId, c -> c));
        if (!centreById.keySet().containsAll(wanted)) throw ApiException.notFound();
        Optional<AcademicSession> cur = sessions.current();
        if (cur.isEmpty()) {
            // No session to staff yet: the roles stay as asked; the coordinator is assigned when there is a session.
            return new CoordinatorMirror(false, List.of(new CoordinatorRoles(userId, wanted.stream().map(centreById::get)
                    .sorted(Comparator.comparing(Centre::getName)).map(c -> new CentreLabel(c.getId(), c.getName())).toList())));
        }
        AcademicSession s = cur.get();
        Map<UUID, UUID> coord = coordinatorByCentre(s.getId());
        CoordinatorRules.Plan plan = CoordinatorRules.plan(userId, wanted, coord);
        Map<UUID, Staff> staff = plan.replaced().isEmpty() ? Map.of() : identity.staffById();
        List<String> kept = coord.entrySet().stream().filter(e -> userId.equals(e.getValue()) && wanted.contains(e.getKey()))
                .map(e -> centreById.get(e.getKey()).getName()).sorted().toList();
        for (UUID c : plan.add()) {
            List<StaffAssignment> before = assignments.findBySessionIdAndCentreIdAndKind(s.getId(), c, StaffAssignment.Kind.COORDINATOR);
            assignments.deleteAll(before);
            assignments.flush();
            assignments.saveAndFlush(seat(s, c, userId, actor));
            Centre ce = centreById.get(c);
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "STAFFING_CENTRE_SET", "centre", c,
                    fullName + " coordinates " + ce.getName() + " in " + s.getName() + " (from People & roles)", null, null));
            UUID prev = plan.replaced().get(c);
            if (prev != null) {
                String prevName = Person.of(prev, staff).fullName();
                audit.record(new AuditService.Entry(TenantContext.require(), actor, "COORDINATOR_REPLACED", "user", prev,
                        prevName + " is no longer coordinator of " + ce.getName() + " in " + s.getName() + ": replaced by " + fullName,
                        Map.of("centre", ce.getName()), Map.of("coordinator", fullName)));
            }
        }
        Set<UUID> live = liveSessions();
        List<StaffAssignment> drop = assignments.findByUserId(userId).stream()
                .filter(a -> a.getKind() == StaffAssignment.Kind.COORDINATOR && live.contains(a.getSessionId()) && !wanted.contains(a.getCentreId())).toList();
        for (StaffAssignment a : drop) {
            Centre ce = centreById.get(a.getCentreId());
            audit.record(new AuditService.Entry(TenantContext.require(), actor, "STAFFING_CENTRE_SET", "centre", a.getCentreId(),
                    "Removed " + fullName + " as coordinator of " + (ce == null ? "a centre" : ce.getName()) + " (from People & roles)", null, null));
        }
        assignments.deleteAll(drop);
        assignments.flush();
        if (notify && !plan.add().isEmpty()) {
            Staff me = identity.staffById().get(userId);
            List<String> addedNames = plan.add().stream().map(c -> centreById.get(c).getName()).sorted().toList();
            if (me != null) notifications.assigned(me, "Centre coordinator for " + CoordinatorRules.and(addedNames)
                    + (kept.isEmpty() ? "" : " (you also coordinate " + CoordinatorRules.and(kept) + ")"), s.getName());
        }
        List<UUID> affected = new ArrayList<>();
        affected.add(userId);
        affected.addAll(plan.replaced().values());
        return new CoordinatorMirror(true, mirror(affected));
    }

    /** After staffing is copied from an earlier session: the copied coordinators' roles follow. */
    @Transactional
    public void push(Collection<UUID> userIds, AuditService.Actor actor) {
        identity.syncCoordinators(mirror(userIds), actor);
    }

    /**
     * Brings the roles in line with the staffing for the whole university. With {@code adopt} (the one-off repair), a role on
     * a centre that has no coordinator in the session being set up makes the person its coordinator; otherwise the staffing
     * wins and the role goes. Answers how many people were synced.
     */
    @Transactional
    public int reconcile(boolean adopt, AuditService.Actor actor) {
        Optional<AcademicSession> cur = sessions.current();
        if (cur.isEmpty()) return 0; // nothing staffed yet: leave the roles as given
        List<Staff> holders = identity.staff("CENTRE_COORDINATOR");
        Map<UUID, Set<UUID>> roleCentres = new LinkedHashMap<>();
        for (Staff st : holders) {
            for (var r : st.roles()) {
                if (r.role().equals("CENTRE_COORDINATOR") && "CENTRE".equals(r.scopeType()) && r.scopeId() != null) {
                    roleCentres.computeIfAbsent(st.id(), k -> new LinkedHashSet<>()).add(r.scopeId());
                }
            }
        }
        Map<UUID, Set<UUID>> staffed = CoordinatorRules.centresByUser(seats(), liveSessions());
        if (adopt) {
            Set<UUID> known = centres.findAll().stream().map(Centre::getId).collect(Collectors.toSet());
            Map<UUID, String> names = holders.stream().collect(Collectors.toMap(Staff::id, Staff::fullName));
            var plan = CoordinatorRules.repair(roleCentres, staffed, coordinatorByCentre(cur.get().getId()));
            plan.forEach((user, byCentre) -> byCentre.forEach((centre, what) -> {
                if (what != CoordinatorRules.Repair.ADOPT || !known.contains(centre)) return;
                Staff st = holders.stream().filter(h -> h.id().equals(user)).findFirst().orElse(null);
                if (st == null || st.suspended()) return;
                assignments.saveAndFlush(seat(cur.get(), centre, user, actor));
                audit.record(new AuditService.Entry(TenantContext.require(), actor, "STAFFING_CENTRE_SET", "centre", centre,
                        names.get(user) + " coordinates " + centres.findById(centre).map(Centre::getName).orElse("a centre") + " in " + cur.get().getName()
                                + " (matched to their Centre coordinator role)", null, null));
            }));
            staffed = CoordinatorRules.centresByUser(seats(), liveSessions());
        }
        Set<UUID> users = new LinkedHashSet<>(roleCentres.keySet());
        users.addAll(staffed.keySet());
        List<CoordinatorRoles> m = mirror(users);
        identity.syncCoordinators(m, actor);
        return m.size();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onSessionsChanged(SessionsChanged e) {
        try {
            // Adopt: a coordinator whose centre is still free in the new session keeps it (and so keeps their role).
            reconcile(true, new AuditService.Actor(null, e.tenantId(), "System", null));
        } catch (RuntimeException ex) {
            log.warn("Could not bring the coordinator roles in line after a session change: {}", ex.getMessage());
        }
    }

    private StaffAssignment seat(AcademicSession s, UUID centreId, UUID userId, AuditService.Actor actor) {
        StaffAssignment a = new StaffAssignment();
        a.setId(UUID.randomUUID());
        a.setSessionId(s.getId());
        a.setKind(StaffAssignment.Kind.COORDINATOR);
        a.setCentreId(centreId);
        a.setUserId(userId);
        a.setCreatedAt(clock.instant());
        a.setCreatedBy(actor.userId());
        return a;
    }
}
