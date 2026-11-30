package com.odel.registration.service;

import com.odel.registration.dto.CloseDtos.CloseCourse;
import com.odel.registration.dto.CloseDtos.CloseData;
import com.odel.registration.entity.Registration;
import com.odel.registration.entity.RegistrationCourse;
import com.odel.registration.entity.RegistrationRequest;
import com.odel.registration.repository.RegistrationCourseRepository;
import com.odel.registration.repository.RegistrationRepository;
import com.odel.registration.repository.RequestRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

/** What academic-service needs to check and close a semester (B11): courses taken, pending requests, registered but not paid. */
@Service
public class CloseDataService {
    private final RegistrationRepository registrations;
    private final RegistrationCourseRepository courses;
    private final RequestRepository requests;
    private final FeeService fees;
    private final TransactionTemplate tx;

    public CloseDataService(RegistrationRepository registrations, RegistrationCourseRepository courses, RequestRepository requests,
                            FeeService fees, TransactionTemplate tx) {
        this.registrations = registrations;
        this.courses = courses;
        this.requests = requests;
        this.fees = fees;
        this.tx = tx;
    }

    record Loaded(List<Registration> registrations, List<RegistrationCourse> courses, List<RegistrationRequest> requests) {}

    /** The semester's registrations, the courses they hold, pending requests and how many registered students have not paid. */
    public CloseData closeData(UUID semesterId) {
        Loaded loaded = tx.execute(status -> load(semesterId));
        List<UUID> studentIds = new ArrayList<>();
        for (Registration registration : loaded.registrations()) {
            studentIds.add(registration.getStudentId());
        }
        Integer notPaid = registeredNotPaid(semesterId, studentIds);
        int pendingLate = pending(loaded.requests(), RegistrationRequest.Kind.LATE);
        int pendingChanges = pending(loaded.requests(), RegistrationRequest.Kind.CHANGE);
        return new CloseData(
                semesterId,
                loaded.registrations().size(),
                courseCounts(loaded.courses()),
                pendingLate,
                pendingChanges,
                notPaid);
    }

    private Loaded load(UUID semesterId) {
        List<Registration> semesterRegistrations = registrations.forSemester(semesterId);
        List<UUID> registrationIds = new ArrayList<>();
        for (Registration registration : semesterRegistrations) {
            registrationIds.add(registration.getId());
        }
        List<RegistrationCourse> semesterCourses = List.of();
        if (!registrationIds.isEmpty()) {
            semesterCourses = courses.forRegistrations(registrationIds);
        }
        return new Loaded(semesterRegistrations, semesterCourses, requests.forSemester(semesterId));
    }

    /** One line per course with the number of students registered for it, by course code. */
    static List<CloseCourse> courseCounts(List<RegistrationCourse> registered) {
        Map<UUID, RegistrationCourse> firstByCourse = new HashMap<>();
        Map<UUID, Integer> countByCourse = new HashMap<>();
        for (RegistrationCourse course : registered) {
            firstByCourse.putIfAbsent(course.getCourseId(), course);
            countByCourse.merge(course.getCourseId(), 1, Integer::sum);
        }
        List<CloseCourse> out = new ArrayList<>();
        for (RegistrationCourse course : firstByCourse.values()) {
            int students = countByCourse.get(course.getCourseId());
            out.add(new CloseCourse(course.getCourseId(), course.getCode(), course.getTitle(), students));
        }
        out.sort(Comparator.comparing(CloseCourse::code));
        return out;
    }

    static int pending(List<RegistrationRequest> semesterRequests, RegistrationRequest.Kind kind) {
        int count = 0;
        for (RegistrationRequest request : semesterRequests) {
            if (request.getKind() == kind && request.getStatus() == RegistrationRequest.Status.PENDING) {
                count++;
            }
        }
        return count;
    }

    /** Registered students whose fee is not paid, in one bulk call; null when payment-service cannot say. */
    private Integer registeredNotPaid(UUID semesterId, List<UUID> studentIds) {
        if (studentIds.isEmpty()) {
            return 0;
        }
        Map<UUID, String> statuses = fees.statuses(semesterId, studentIds);
        if (statuses.isEmpty()) {
            return null;
        }
        int notPaid = 0;
        for (String status : statuses.values()) {
            if (!"PAID".equals(status)) {
                notPaid++;
            }
        }
        return notPaid;
    }
}
