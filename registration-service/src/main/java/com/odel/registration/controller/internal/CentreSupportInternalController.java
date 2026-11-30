package com.odel.registration.controller.internal;

import com.odel.common.tenancy.TenantContext;
import com.odel.registration.entity.Registration;
import com.odel.registration.repository.RegistrationRepository;
import com.odel.registration.service.CalendarService;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * centre-service (B7 · CD-02): registered or not for many students at once (a whole study centre's list), read-only. The semester is the
 * one given, else the current one.
 */
@RestController
@RequestMapping("/internal/registration")
public class CentreSupportInternalController {
    public record StatusIn(UUID semesterId, List<UUID> studentIds) {}

    public record StudentStatus(UUID studentId, boolean registered, int courseCount, int totalUnits) {}

    public record Statuses(UUID semesterId, List<StudentStatus> items) {}

    private final RegistrationRepository registrations;
    private final CalendarService calendar;

    public CentreSupportInternalController(RegistrationRepository registrations, CalendarService calendar) {
        this.registrations = registrations;
        this.calendar = calendar;
    }

    @PostMapping("/students/status")
    @Transactional(readOnly = true)
    public Statuses status(@RequestBody StatusIn in) {
        TenantContext.require();
        UUID sem = in.semesterId() != null ? in.semesterId() : calendar.pick(null).semesterId();
        List<UUID> ids = in.studentIds() == null ? List.of() : in.studentIds();
        if (sem == null) return new Statuses(null, ids.stream().map(id -> new StudentStatus(id, false, 0, 0)).toList());
        Map<UUID, Registration> bySt = new HashMap<>();
        for (Registration r : registrations.forSemester(sem)) bySt.put(r.getStudentId(), r);
        List<StudentStatus> out = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            Registration r = bySt.get(id);
            out.add(r == null ? new StudentStatus(id, false, 0, 0) : new StudentStatus(id, true, r.getCourseCount(), r.getTotalUnits()));
        }
        return new Statuses(sem, out);
    }
}
