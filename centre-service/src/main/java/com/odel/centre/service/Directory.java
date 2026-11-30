package com.odel.centre.service;

import com.odel.centre.client.PeerClient;
import com.odel.centre.dto.PeerDtos.*;
import com.odel.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;

/** Semesters, programmes, centres and rooms (academic-service), read with short caches. */
@Service
public class Directory {
    private final PeerClient peers;

    public Directory(PeerClient peers) {
        this.peers = peers;
    }

    /** The given semester, else the current one, else the first; null when no session is set up. */
    public SemesterItem pick(UUID semesterId) {
        Semesters s = peers.semesters();
        if (s == null || s.items() == null || s.items().isEmpty()) {
            if (semesterId != null) throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that semester.");
            return null;
        }
        if (semesterId != null) return s.items().stream().filter(x -> x.id().equals(semesterId)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that semester."));
        if (s.currentSemesterId() != null) {
            Optional<SemesterItem> cur = s.items().stream().filter(x -> x.id().equals(s.currentSemesterId())).findFirst();
            if (cur.isPresent()) return cur.get();
        }
        return s.items().get(0);
    }

    public static String label(SemesterItem s) {
        if (s == null) return null;
        return s.label() != null ? s.label() : s.sessionName() + " · " + (s.number() == 1 ? "1st" : s.number() == 2 ? "2nd" : s.number() + "th") + " semester";
    }

    public List<ProgrammeRef> programmes() {
        Reference r = peers.reference();
        return r == null || r.programmes() == null ? List.of() : r.programmes();
    }

    public List<CentreRef> centres() {
        Reference r = peers.reference();
        return r == null || r.centres() == null ? List.of() : r.centres();
    }

    public List<CbtRoom> rooms(UUID centreId) {
        return peers.centresWithRooms().stream().filter(c -> c.id().equals(centreId)).findFirst()
                .map(c -> c.rooms() == null ? List.<CbtRoom>of() : c.rooms()).orElse(List.of());
    }

    public Optional<UUID> coordinatorOf(UUID centreId) {
        return peers.coordinators().stream().filter(c -> c.centreId().equals(centreId)).map(CentreCoordinator::userId).filter(Objects::nonNull).findFirst();
    }
}
