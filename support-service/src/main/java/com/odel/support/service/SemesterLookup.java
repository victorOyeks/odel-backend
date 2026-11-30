package com.odel.support.service;

import com.odel.common.ApiException;
import com.odel.support.client.PeerClient;
import com.odel.support.dto.PeerDtos.SemesterItem;
import com.odel.support.dto.PeerDtos.Semesters;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** The university's semesters (academic-service): the current one, one by id, and the one a course runs in this session. */
@Service
public class SemesterLookup {
    private final PeerClient peers;

    public SemesterLookup(PeerClient peers) {
        this.peers = peers;
    }

    /** The current semester; 409 when no session is set up yet. */
    public SemesterItem current() {
        Semesters all = peers.semesters();
        if (all == null || all.items() == null || all.items().isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "no_session", "No academic session is set up yet.");
        }
        for (SemesterItem semester : all.items()) {
            if (semester.id().equals(all.currentSemesterId())) {
                return semester;
            }
        }
        return all.items().get(0);
    }

    public SemesterItem byId(UUID semesterId) {
        Semesters all = peers.semesters();
        if (all != null && all.items() != null) {
            for (SemesterItem semester : all.items()) {
                if (semester.id().equals(semesterId)) {
                    return semester;
                }
            }
        }
        throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that semester.");
    }

    /** The semester of the current session with the course's number (1st or 2nd), else the current semester. */
    public SemesterItem forCourse(int courseSemester) {
        SemesterItem current = current();
        Semesters all = peers.semesters();
        for (SemesterItem semester : all.items()) {
            if (semester.sessionId().equals(current.sessionId()) && semester.number() == courseSemester) {
                return semester;
            }
        }
        return current;
    }

    /** "2026/2027 · 1st semester". */
    public static String label(SemesterItem semester) {
        if (semester.label() != null) {
            return semester.label();
        }
        String number = "2nd";
        if (semester.number() == 1) {
            number = "1st";
        }
        return semester.sessionName() + " · " + number + " semester";
    }
}
