package com.odel.cbt.service;

import com.odel.cbt.client.PeerClient;
import com.odel.cbt.config.CbtClock;
import com.odel.cbt.dto.CbtDtos.*;
import com.odel.cbt.dto.PeerDtos.*;
import com.odel.cbt.entity.RoomSetup;
import com.odel.cbt.repository.RoomSetupRepository;
import com.odel.common.ApiException;
import com.odel.common.Tokens;
import com.odel.common.tenancy.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Study centres and rooms as cbt-service sees them: academic-service's centres ("Runs CBT", rooms with seats and computers) plus this
 * service's room setup (the hall link key, out-of-order seats). Rooms of a centre take letters in name order: A, B, C…
 */
@Service
public class Rooms {
    public record RoomInfo(UUID id, String name, String letter, int seats, int computers, Set<String> outOfOrder) {
        /** The seats candidates can be given: CBT the working computers, paper every seat. */
        public List<String> workingSeats(boolean cbt) {
            return cbt ? SeatLabels.working(letter, computers, outOfOrder) : SeatLabels.all(letter, seats);
        }

        public List<String> allSeats(boolean cbt) {
            return SeatLabels.all(letter, cbt ? computers : seats);
        }
    }

    private final PeerClient peers;
    private final RoomSetupRepository setups;
    private final CbtClock clock;

    public Rooms(PeerClient peers, RoomSetupRepository setups, CbtClock clock) {
        this.peers = peers;
        this.setups = setups;
        this.clock = clock;
    }

    public List<CbtCentre> centres() {
        return peers.centres();
    }

    public CbtCentre centre(UUID id) {
        return centres().stream().filter(c -> c.id().equals(id)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that study centre."));
    }

    public Optional<CbtCentre> findCentre(UUID id) {
        return centres().stream().filter(c -> c.id().equals(id)).findFirst();
    }

    /** The centre's rooms in letter order, with out-of-order seats. */
    @Transactional(readOnly = true)
    public List<RoomInfo> rooms(CbtCentre c) {
        List<CbtRoom> rs = c.rooms() == null ? List.of() : c.rooms();
        Map<UUID, RoomSetup> s = new HashMap<>();
        if (!rs.isEmpty()) for (RoomSetup x : setups.forRooms(rs.stream().map(CbtRoom::id).toList())) s.put(x.getRoomId(), x);
        List<RoomInfo> out = new ArrayList<>();
        for (int i = 0; i < rs.size(); i++) {
            CbtRoom r = rs.get(i);
            RoomSetup x = s.get(r.id());
            out.add(new RoomInfo(r.id(), r.name(), SeatLabels.letter(i), r.seats(), r.computers(), x == null ? Set.of() : x.outOfOrderSeats()));
        }
        return out;
    }

    public RoomInfo room(CbtCentre c, UUID roomId) {
        return rooms(c).stream().filter(r -> r.id().equals(roomId)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that room."));
    }

    /** The centre that has this room. */
    public CbtCentre centreOfRoom(UUID roomId) {
        for (CbtCentre c : centres()) if (c.rooms() != null && c.rooms().stream().anyMatch(r -> r.id().equals(roomId))) return c;
        throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that room.");
    }

    /** The room's setup, made with a new hall key the first time. */
    @Transactional
    public RoomSetup setup(UUID roomId, UUID centreId) {
        return setups.findInTenant(roomId).orElseGet(() -> {
            RoomSetup s = new RoomSetup();
            s.setRoomId(roomId);
            s.setCentreId(centreId);
            s.setHallKey(Tokens.random(12));
            s.setUpdatedAt(clock.now());
            return setups.saveAndFlush(s);
        });
    }

    public CentreView view(CbtCentre c, int students) {
        List<RoomView> rv = rooms(c).stream().map(r -> new RoomView(r.id(), r.name(), r.letter(), r.seats(), r.computers(),
                List.copyOf(r.outOfOrder()), r.workingSeats(true).size())).toList();
        return new CentreView(c.id(), c.name(), c.code(), c.runsCbt(), rv, c.runsCbt() ? rv.stream().mapToInt(RoomView::workingSeats).sum() : 0, students);
    }

    public static UUID tenant() {
        return TenantContext.require();
    }
}
