package com.odel.cbt.service;

import com.odel.cbt.client.PeerClient;
import com.odel.cbt.dto.PeerDtos.*;
import com.odel.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Semesters from academic-service: the one asked for, else the current one. */
@Service
public class SemesterDirectory {
    private final PeerClient peers;

    public SemesterDirectory(PeerClient peers) {
        this.peers = peers;
    }

    public List<SemesterItem> semesters() {
        Semesters s = peers.semesters();
        return s == null || s.items() == null ? List.of() : s.items();
    }

    public Optional<SemesterItem> find(UUID id) {
        return semesters().stream().filter(s -> s.id().equals(id)).findFirst();
    }

    public SemesterItem require(UUID semesterId) {
        if (semesterId != null) return find(semesterId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that semester."));
        Semesters s = peers.semesters();
        if (s == null || s.items() == null || s.items().isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "no_session", "No academic session is set up yet. Ask the ODeL office.");
        if (s.currentSemesterId() != null) {
            Optional<SemesterItem> cur = s.items().stream().filter(x -> x.id().equals(s.currentSemesterId())).findFirst();
            if (cur.isPresent()) return cur.get();
        }
        return s.items().get(0);
    }

    public String label(UUID semesterId) {
        return find(semesterId).map(SemesterDirectory::label).orElse("This semester");
    }

    public static String label(SemesterItem s) {
        return s.label() != null ? s.label() : s.sessionName() + " · " + (s.number() == 1 ? "1st" : s.number() == 2 ? "2nd" : s.number() + "th") + " semester";
    }
}
