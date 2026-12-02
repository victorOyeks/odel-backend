package com.odel.academic.service;

import com.odel.academic.entity.Room;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RunsCbtRuleTest {

    private static Room room(int computers) {
        Room room = new Room();
        room.setId(UUID.randomUUID());
        room.setComputers(computers);
        return room;
    }

    @Test
    void theFirstRoomWithComputersTurnsCbtOn() {
        assertThat(CentreService.startsRunningCbt(false, 30, null, List.of())).isTrue();
        assertThat(CentreService.startsRunningCbt(false, 30, null, List.of(room(0)))).as("only tutorial rooms so far").isTrue();
    }

    @Test
    void editingTheOnlyRoomToHaveComputersTurnsCbtOn() {
        Room tutorial = room(0);
        assertThat(CentreService.startsRunningCbt(false, 20, tutorial.getId(), List.of(tutorial))).isTrue();
    }

    @Test
    void aRoomWithoutComputersLeavesItOff() {
        assertThat(CentreService.startsRunningCbt(false, 0, null, List.of())).isFalse();
    }

    @Test
    void anAdminWhoTurnedItOffKeepsItOff() {
        assertThat(CentreService.startsRunningCbt(false, 30, null, List.of(room(25)))).as("not the first exam room").isFalse();
        Room exam = room(25);
        assertThat(CentreService.startsRunningCbt(false, 40, exam.getId(), List.of(exam, room(10)))).isFalse();
    }

    @Test
    void alreadyOnStaysAsItIs() {
        assertThat(CentreService.startsRunningCbt(true, 30, null, List.of())).isFalse();
    }
}
