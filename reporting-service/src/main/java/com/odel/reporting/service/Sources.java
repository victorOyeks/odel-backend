package com.odel.reporting.service;

import com.odel.reporting.dto.PeerDtos.*;

import java.time.Instant;
import java.util.*;

/**
 * Everything one refresh reads, gathered before anything is worked out (so the work itself is a pure function, tested without the
 * other services). Lists are never null.
 */
public record Sources(Instant now, int inactiveDays, int weeklyActiveTarget, SemesterItem semester, List<SemesterItem> semesters,
                      List<StudentRef> roster, List<RegistrationRow> registrations, Set<UUID> paid, Map<UUID, Instant> signIns,
                      List<ContentActivity> content, List<CourseReadiness> readiness, List<LiveClass> classes, List<LiveAttendance> live,
                      List<CheckIn> checkIns, List<ProgrammeRef> programmes, List<CentreRef> centres, List<DepartmentRef> departments,
                      List<FacultyRef> faculties, List<CourseHome> courseHomes, List<TaughtCourse> teaching, Map<UUID, UUID> coordinators,
                      Map<UUID, String> staffNames, Map<UUID, UUID> hodByDepartment, List<CbtCentre> cbtCentres, ResultsOverview results,
                      Map<UUID, Boolean> previousInactive, boolean nightly) {
    public Sources {
        roster = n(roster);
        registrations = n(registrations);
        paid = paid == null ? Set.of() : paid;
        signIns = signIns == null ? Map.of() : signIns;
        content = n(content);
        readiness = n(readiness);
        classes = n(classes);
        live = n(live);
        checkIns = n(checkIns);
        programmes = n(programmes);
        centres = n(centres);
        departments = n(departments);
        faculties = n(faculties);
        courseHomes = n(courseHomes);
        teaching = n(teaching);
        coordinators = coordinators == null ? Map.of() : coordinators;
        staffNames = staffNames == null ? Map.of() : staffNames;
        hodByDepartment = hodByDepartment == null ? Map.of() : hodByDepartment;
        cbtCentres = n(cbtCentres);
        semesters = n(semesters);
        previousInactive = previousInactive == null ? Map.of() : previousInactive;
        if (results == null) results = new ResultsOverview(null, null, null, List.of(), List.of());
    }

    static <T> List<T> n(List<T> l) {
        return l == null ? List.of() : l.stream().filter(Objects::nonNull).toList();
    }
}
