package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.dto.CentreDtos.*;
import com.odel.centre.dto.PeerDtos.*;
import com.odel.centre.entity.CentreProfile;
import com.odel.centre.entity.ChangeRequest;
import com.odel.centre.repository.CentreProfileRepository;
import com.odel.centre.repository.ChangeRequestRepository;
import com.odel.common.ApiException;
import com.odel.common.audit.AuditService;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.*;

/**
 * The centre profile (CD-07) and its change requests (CD-07b, CD-07c; backlog D7 B17): the coordinator asks, the ODeL admin approves
 * (applied at once) or declines with a reason; the coordinator sees the banner and the outcome. Opening hours and power backup live
 * here; an approved phone is kept here and shown in place of academic-service's until the ODeL office edits the centre (W-14b).
 */
@Service
public class ProfileService {
    private final CentreProfileRepository profiles;
    private final ChangeRequestRepository requests;
    private final Directory directory;
    private final PeerClient peers;
    private final Notifier notifier;
    private final AuditService audit;
    private final Clock clock;

    public ProfileService(CentreProfileRepository profiles, ChangeRequestRepository requests, Directory directory, PeerClient peers, Notifier notifier,
                          AuditService audit, Clock clock) {
        this.profiles = profiles;
        this.requests = requests;
        this.directory = directory;
        this.peers = peers;
        this.notifier = notifier;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> profile(CentreRef centre) {
        CentreProfile p = profiles.findInTenant(centre.id()).orElse(null);
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("id", centre.id());
        c.put("code", centre.code());
        c.put("name", centre.name());
        c.put("phone", current(centre, p, ChangeRequest.Field.PHONE));
        out.put("centre", c);
        directory.coordinatorOf(centre.id()).ifPresent(u -> out.put("coordinator", Map.of("id", u, "fullName", Objects.requireNonNullElse(peers.name(u), ""))));
        Optional<CentreRooms> cbt = peers.centreRooms(centre.id());
        Map<UUID, RoomView> working = new HashMap<>();
        cbt.ifPresent(r -> {
            if (r.items() != null) for (RoomView v : r.items()) working.put(v.id(), v);
        });
        int total = 0, ok = 0;
        List<Map<String, Object>> rooms = new ArrayList<>();
        for (CbtRoom r : directory.rooms(centre.id())) {
            RoomView v = working.get(r.id());
            int w = v == null ? r.computers() : v.workingSeats();
            total += r.computers();
            ok += w;
            rooms.add(Map.of("id", r.id(), "name", r.name(), "seats", r.seats(), "computers", r.computers(), "working", w));
        }
        out.put("rooms", rooms);
        out.put("computers", Map.of("total", total, "working", ok));
        cbt.map(CentreRooms::lastCheck).ifPresent(k -> out.put("lastCheck", Map.of("checkedOn", k.checkedOn(), "by", Objects.requireNonNullElse(k.by(), ""),
                "label", "Last checked " + k.checkedOn().getDayOfMonth() + " " + k.checkedOn().getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.UK)
                        + (k.by() == null ? "" : " by " + k.by()))));
        out.put("openingHours", p == null ? null : p.getOpeningHours());
        out.put("powerBackup", p == null ? null : p.getPowerBackup());
        List<ChangeRequest> rs = requests.forCentre(centre.id());
        List<Map<String, Object>> shown = new ArrayList<>();
        rs.stream().filter(r -> r.getStatus() == ChangeRequest.Status.PENDING).forEach(r -> shown.add(view(r)));
        rs.stream().filter(r -> r.getStatus() != ChangeRequest.Status.PENDING).limit(5).forEach(r -> shown.add(view(r)));
        out.put("requests", shown);
        return out;
    }

    static String current(CentreRef centre, CentreProfile p, ChangeRequest.Field f) {
        return switch (f) {
            case OPENING_HOURS -> p == null ? null : p.getOpeningHours();
            case POWER_BACKUP -> p == null ? null : p.getPowerBackup();
            case PHONE -> p != null && p.getPhone() != null ? p.getPhone() : centre.phone();
        };
    }

    @Transactional
    public Map<String, Object> request(CentreRef centre, ChangeRequestIn in, AuditService.Actor actor) {
        Map<String, String> bad = new LinkedHashMap<>();
        ChangeRequest.Field field = null;
        try {
            field = ChangeRequest.Field.valueOf(in.field() == null ? "" : in.field().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            bad.put("field", "Choose opening hours, phone or power backup.");
        }
        String proposed = in.proposed() == null ? "" : in.proposed().trim();
        if (proposed.isEmpty() || proposed.length() > 200) bad.put("proposed", "Write the new value (up to 200 characters).");
        if (field == ChangeRequest.Field.PHONE && !proposed.isEmpty() && !proposed.matches("^[+0-9 ()-]{7,20}$"))
            bad.put("proposed", "Write the phone number with digits only, like 0803 412 7712.");
        if (in.reason() != null && in.reason().length() > 500) bad.put("reason", "Keep the reason under 500 characters.");
        if (!bad.isEmpty()) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the highlighted fields.", bad);
        CentreProfile p = profiles.findInTenant(centre.id()).orElse(null);
        String cur = current(centre, p, field);
        if (proposed.equals(cur)) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Nothing would change.",
                Map.of("proposed", "That is already the centre's " + label(field).toLowerCase(Locale.ROOT) + "."));
        final ChangeRequest.Field f = field;
        if (requests.forCentre(centre.id()).stream().anyMatch(r -> r.getStatus() == ChangeRequest.Status.PENDING && r.getField() == f))
            throw open(f);
        ChangeRequest r = new ChangeRequest();
        r.setId(UUID.randomUUID());
        r.setCentreId(centre.id());
        r.setCentreName(centre.name());
        r.setField(field);
        r.setCurrentValue(cur);
        r.setProposed(proposed);
        r.setReason(in.reason() == null || in.reason().isBlank() ? null : in.reason().trim());
        r.setStatus(ChangeRequest.Status.PENDING);
        r.setRequestedById(actor.userId());
        r.setRequestedByName(actor.name());
        r.setRequestedAt(clock.instant());
        try {
            requests.saveAndFlush(r);
        } catch (DataIntegrityViolationException e) {
            throw open(f);
        }
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_CHANGE_REQUESTED", "CENTRE", centre.id(),
                centre.name() + ": " + label(field) + " → " + proposed, cur == null ? null : Map.of("value", cur), Map.of("value", proposed)));
        List<Notifier.To> admins = new ArrayList<>();
        for (StaffMember m : peers.staff(Role.ODEL_ADMIN.name())) admins.add(new Notifier.To(m.id(), m.email(), m.fullName()));
        notifier.send(admins, "centre.change_requested", Map.of("centre", centre.name(), "field", label(field), "current", cur == null ? "not set" : cur,
                "proposed", proposed, "by", actor.name(), "reason", r.getReason() == null ? "" : r.getReason()), "/staff/centres/" + centre.id());
        return view(r);
    }

    static ApiException open(ChangeRequest.Field f) {
        return new ApiException(HttpStatus.CONFLICT, "request_open", "There is already a request for " + label(f).toLowerCase(Locale.ROOT)
                + " waiting. Withdraw it first.");
    }

    public ChangeRequest get(UUID id) {
        return requests.findInTenant(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that request."));
    }

    @Transactional
    public Map<String, Object> withdraw(ChangeRequest r, AuditService.Actor actor, boolean admin) {
        if (!admin && !Objects.equals(r.getRequestedById(), actor.userId())) throw new ApiException(HttpStatus.FORBIDDEN, "forbidden",
                "Only the person who asked, or the ODeL office, can withdraw this request.");
        pending(r);
        r.setStatus(ChangeRequest.Status.WITHDRAWN);
        r.setDecidedByName(actor.name());
        r.setDecidedAt(clock.instant());
        requests.saveAndFlush(r);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_CHANGE_WITHDRAWN", "CENTRE", r.getCentreId(),
                r.getCentreName() + ": request for " + label(r.getField()).toLowerCase(Locale.ROOT) + " withdrawn", null, null));
        return view(r);
    }

    @Transactional
    public Map<String, Object> approve(ChangeRequest r, AuditService.Actor actor) {
        pending(r);
        Instant now = clock.instant();
        CentreProfile p = profiles.findInTenant(r.getCentreId()).orElseGet(() -> {
            CentreProfile n = new CentreProfile();
            n.setCentreId(r.getCentreId());
            return n;
        });
        switch (r.getField()) {
            case OPENING_HOURS -> p.setOpeningHours(r.getProposed());
            case POWER_BACKUP -> p.setPowerBackup(r.getProposed());
            case PHONE -> p.setPhone(r.getProposed());
        }
        p.setUpdatedAt(now);
        profiles.saveAndFlush(p);
        r.setStatus(ChangeRequest.Status.APPROVED);
        r.setDecidedByName(actor.name());
        r.setDecidedAt(now);
        requests.saveAndFlush(r);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_CHANGE_APPROVED", "CENTRE", r.getCentreId(),
                r.getCentreName() + ": " + label(r.getField()) + " changed to " + r.getProposed(),
                r.getCurrentValue() == null ? null : Map.of("value", r.getCurrentValue()), Map.of("value", r.getProposed())));
        tellRequester(r, "approved", "It is on the centre profile now.");
        return view(r);
    }

    @Transactional
    public Map<String, Object> decline(ChangeRequest r, DeclineIn in, AuditService.Actor actor) {
        pending(r);
        String reason = in == null || in.reason() == null ? "" : in.reason().trim();
        if (reason.isEmpty() || reason.length() > 500) throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say why it is declined.",
                Map.of("reason", "Give a reason of up to 500 characters; the coordinator sees it."));
        r.setStatus(ChangeRequest.Status.DECLINED);
        r.setDeclineReason(reason);
        r.setDecidedByName(actor.name());
        r.setDecidedAt(clock.instant());
        requests.saveAndFlush(r);
        audit.record(new AuditService.Entry(TenantContext.require(), actor, "CENTRE_CHANGE_DECLINED", "CENTRE", r.getCentreId(),
                r.getCentreName() + ": " + label(r.getField()).toLowerCase(Locale.ROOT) + " change declined (" + reason + ")", null, null));
        tellRequester(r, "declined", "Reason: " + reason);
        return view(r);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(String status, UUID centreId) {
        ChangeRequest.Status st = null;
        if (status != null && !status.isBlank()) {
            try {
                st = ChangeRequest.Status.valueOf(status.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Check the filters.", Map.of("status", "Use PENDING, APPROVED, DECLINED or WITHDRAWN."));
            }
        }
        final ChangeRequest.Status s = st;
        List<Map<String, Object>> items = (centreId == null ? requests.all() : requests.forCentre(centreId)).stream()
                .filter(r -> s == null || r.getStatus() == s).limit(500).map(r -> {
                    Map<String, Object> m = view(r);
                    m.put("centre", Map.of("id", r.getCentreId(), "name", r.getCentreName()));
                    return m;
                }).toList();
        return Map.of("items", items, "pending", items.stream().filter(m -> "PENDING".equals(m.get("status"))).count());
    }

    private void tellRequester(ChangeRequest r, String outcome, String detail) {
        if (r.getRequestedById() == null) return;
        String email = null;
        try {
            StaffView v = peers.user(r.getRequestedById());
            email = v == null ? null : v.email();
        } catch (RuntimeException ignored) { }
        notifier.send(List.of(new Notifier.To(r.getRequestedById(), email, r.getRequestedByName())), "centre.change_decided",
                Map.of("centre", r.getCentreName(), "field", label(r.getField()), "proposed", r.getProposed(), "outcome", outcome, "detail", detail),
                "/staff/centres/" + r.getCentreId() + "/profile");
    }

    private static void pending(ChangeRequest r) {
        if (r.getStatus() != ChangeRequest.Status.PENDING) throw new ApiException(HttpStatus.CONFLICT, "request_closed",
                "This request was already " + r.getStatus().name().toLowerCase(Locale.ROOT) + ".");
    }

    static String label(ChangeRequest.Field f) {
        return switch (f) {
            case OPENING_HOURS -> "Opening hours";
            case PHONE -> "Phone";
            case POWER_BACKUP -> "Power backup";
        };
    }

    public static Map<String, Object> view(ChangeRequest r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("field", r.getField().name());
        m.put("fieldLabel", label(r.getField()));
        m.put("current", r.getCurrentValue());
        m.put("proposed", r.getProposed());
        m.put("reason", r.getReason());
        m.put("status", r.getStatus().name());
        m.put("requestedBy", r.getRequestedByName());
        m.put("requestedAt", r.getRequestedAt());
        m.put("requestedLabel", Labels.shortDay(r.getRequestedAt()));
        m.put("decidedBy", r.getDecidedByName());
        m.put("decidedAt", r.getDecidedAt());
        m.put("declineReason", r.getDeclineReason());
        m.put("banner", switch (r.getStatus()) {
            case PENDING -> label(r.getField()) + ": change requested " + Labels.shortDay(r.getRequestedAt()) + " · waiting for the ODeL office";
            case APPROVED -> label(r.getField()) + ": approved " + Labels.shortDay(r.getDecidedAt()) + " by " + r.getDecidedByName();
            case DECLINED -> label(r.getField()) + ": declined · " + r.getDeclineReason();
            case WITHDRAWN -> label(r.getField()) + ": request withdrawn " + Labels.shortDay(r.getDecidedAt());
        });
        return m;
    }
}
