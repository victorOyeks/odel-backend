package com.odel.academic.service;

import com.odel.academic.dto.GradingDtos.Rules;
import com.odel.academic.dto.GradingInternalDtos.*;
import com.odel.academic.entity.*;
import com.odel.academic.repository.*;
import com.odel.common.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The grading rules in force for a session (B6 results reads them; nothing is copied there): for each programme the newest version whose
 * effective session starts on or before the session (a version with no effective session applies to every session), else the default's.
 */
@Service
public class GradingInForceService {
    private final GradingRuleRepository rules;
    private final GradingService grading;
    private final SessionRepository sessions;
    private final SessionService sessionService;
    private final ProgrammeRepository programmes;
    private final DepartmentRepository departments;
    private final FacultyRepository faculties;
    private final CourseRepository courses;
    private final CourseProgrammeRepository offerings;

    public GradingInForceService(GradingRuleRepository rules, GradingService grading, SessionRepository sessions, SessionService sessionService,
                                 ProgrammeRepository programmes, DepartmentRepository departments, FacultyRepository faculties,
                                 CourseRepository courses, CourseProgrammeRepository offerings) {
        this.rules = rules;
        this.grading = grading;
        this.sessions = sessions;
        this.sessionService = sessionService;
        this.programmes = programmes;
        this.departments = departments;
        this.faculties = faculties;
        this.courses = courses;
        this.offerings = offerings;
    }

    @Transactional(readOnly = true)
    public GradingInForce inForce(UUID sessionId) {
        AcademicSession s = sessionId != null ? sessions.findById(sessionId).orElseThrow(ApiException::notFound) : sessionService.current().orElse(null);
        Map<UUID, LocalDate> starts = new HashMap<>();
        for (AcademicSession x : sessions.newestFirst()) starts.put(x.getId(), x.getStartsOn());
        LocalDate at = s == null ? null : s.getStartsOn();
        RulesInForce def = pick(rules.defaultVersions(), starts, at).map(this::toView).orElseGet(() -> view(0, Grading.defaults()));
        Map<UUID, Department> depts = departments.findAll().stream().collect(Collectors.toMap(Department::getId, d -> d));
        List<ProgrammeRules> progs = new ArrayList<>();
        for (Programme p : programmes.findAll().stream().sorted(Comparator.comparing(Programme::getCode)).toList()) {
            Optional<GradingRule> own = pick(rules.programmeVersions(p.getId()), starts, at).filter(r -> !r.isInherit());
            Department d = depts.get(p.getDepartmentId());
            List<Integer> levels = p.levels();
            progs.add(new ProgrammeRules(p.getId(), p.getCode(), p.getName(), p.getDepartmentId(), d == null ? null : d.getFacultyId(), levels,
                    levels.isEmpty() ? 0 : levels.get(levels.size() - 1), p.getMinUnitsToGraduate(), own.isPresent(), own.map(this::toView).orElse(def)));
        }
        Map<UUID, UUID> deptOfProgramme = programmes.findAll().stream().collect(Collectors.toMap(Programme::getId, Programme::getDepartmentId));
        Map<UUID, List<CourseProgramme>> byCourse = offerings.findAll().stream().collect(Collectors.groupingBy(CourseProgramme::getCourseId));
        List<CourseHome> homes = new ArrayList<>();
        for (Course c : courses.sorted()) {
            List<CourseProgramme> offered = new ArrayList<>(byCourse.getOrDefault(c.getId(), List.of()));
            offered.sort(Comparator.comparing((CourseProgramme o) -> o.getKind() == CourseProgramme.Kind.COMPULSORY ? 0 : 1));
            UUID dept = offered.stream().map(o -> deptOfProgramme.get(o.getProgrammeId())).filter(Objects::nonNull).findFirst().orElse(null);
            homes.add(new CourseHome(c.getId(), c.getCode(), dept, offered.stream().map(CourseProgramme::getProgrammeId).distinct().toList()));
        }
        return new GradingInForce(s == null ? null : new SessionRef(s.getId(), s.getName()), def, progs,
                depts.values().stream().sorted(Comparator.comparing(Department::getName)).map(d -> new DepartmentRef(d.getId(), d.getName(), d.getCode(), d.getFacultyId())).toList(),
                faculties.findAll().stream().sorted(Comparator.comparing(Faculty::getName)).map(f -> new FacultyRef(f.getId(), f.getName(), f.getCode())).toList(),
                homes);
    }

    /** Newest first: the first version that applies at the session's start. */
    static Optional<GradingRule> pick(List<GradingRule> versions, Map<UUID, LocalDate> starts, LocalDate at) {
        for (GradingRule r : versions) {
            if (r.getEffectiveSessionId() == null || at == null) return Optional.of(r);
            LocalDate eff = starts.get(r.getEffectiveSessionId());
            if (eff == null || !eff.isAfter(at)) return Optional.of(r);
        }
        return Optional.empty();
    }

    private RulesInForce toView(GradingRule r) {
        return view(r.getVersion(), grading.toRules(r));
    }

    private static RulesInForce view(int version, Rules r) {
        return new RulesInForce(version, r.caWeight(), r.examWeight(), r.passMark(), r.scale(), Boolean.TRUE.equals(r.roundTotals()), r.bands(), r.standing());
    }
}
