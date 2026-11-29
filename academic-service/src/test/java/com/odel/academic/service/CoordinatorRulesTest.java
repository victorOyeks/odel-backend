package com.odel.academic.service;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class CoordinatorRulesTest {
    final UUID ade = UUID.randomUUID(), lawal = UUID.randomUUID(), eze = UUID.randomUUID();
    final UUID akure = UUID.randomUUID(), lagos = UUID.randomUUID(), ondo = UUID.randomUUID();
    final UUID current = UUID.randomUUID(), active = UUID.randomUUID(), archived = UUID.randomUUID();

    @Test
    void replaceQuestionUsesTheTitle() {
        assertThat(CoordinatorRules.replaceQuestion("Lagos (Ikeja) Study Centre", "Mr Tayo Lawal", "Mrs Bisi Ade"))
                .isEqualTo("Lagos (Ikeja) Study Centre's coordinator is Mr Tayo Lawal. Replace him with Mrs Bisi Ade?");
        assertThat(CoordinatorRules.replaceQuestion("Akure Study Centre", "Mrs Bisi Ade", "Dr Ada Eze"))
                .isEqualTo("Akure Study Centre's coordinator is Mrs Bisi Ade. Replace her with Dr Ada Eze?");
        assertThat(CoordinatorRules.replaceQuestion("Akure Study Centre", "Dr Ada Eze", "Mrs Bisi Ade")).contains("Replace them with");
    }

    @Test
    void warningWhenSheAlreadyCoordinatesAnotherCentre() {
        assertThat(CoordinatorRules.warning("Mrs Bisi Ade", List.of("Akure Study Centre"), List.of("Lagos (Ikeja) Study Centre")))
                .isEqualTo("Mrs Bisi Ade already coordinates Akure Study Centre. She will coordinate both.");
        assertThat(CoordinatorRules.warning("Mr Tayo Lawal", List.of("Akure Study Centre", "Ondo Study Centre"), List.of("Lagos")))
                .isEqualTo("Mr Tayo Lawal already coordinates Akure Study Centre and Ondo Study Centre. He will coordinate all 3.");
        assertThat(CoordinatorRules.warning("Dr Ada Eze", List.of(), List.of("Akure Study Centre", "Lagos")))
                .isEqualTo("Dr Ada Eze will coordinate both Akure Study Centre and Lagos.");
        assertThat(CoordinatorRules.warning("Mrs Bisi Ade", List.of(), List.of("Akure Study Centre"))).isNull();
        assertThat(CoordinatorRules.warning("Mrs Bisi Ade", List.of("Akure Study Centre", "Lagos"), List.of())).as("nothing new").isNull();
    }

    @Test
    void centresByUserCountsOnlyLiveSessions() {
        var seats = List.of(new CoordinatorRules.Seat(current, akure, ade), new CoordinatorRules.Seat(active, lagos, ade),
                new CoordinatorRules.Seat(archived, ondo, ade), new CoordinatorRules.Seat(current, lagos, lawal));
        Map<UUID, Set<UUID>> by = CoordinatorRules.centresByUser(seats, Set.of(current, active));
        assertThat(by.get(ade)).containsExactlyInAnyOrder(akure, lagos);
        assertThat(by.get(lawal)).containsExactly(lagos);
    }

    @Test
    void planReplacesTheOtherCoordinatorAndDropsUnwantedCentres() {
        Map<UUID, UUID> coord = new HashMap<>(Map.of(akure, ade, lagos, lawal, ondo, ade));
        CoordinatorRules.Plan p = CoordinatorRules.plan(ade, Set.of(akure, lagos), coord);
        assertThat(p.add()).containsExactly(lagos);
        assertThat(p.replaced()).containsEntry(lagos, lawal).hasSize(1);
        assertThat(p.drop()).containsExactly(ondo);
        CoordinatorRules.Plan none = CoordinatorRules.plan(ade, Set.of(akure, ondo), coord);
        assertThat(none.add()).isEmpty();
        assertThat(none.drop()).isEmpty();
    }

    @Test
    void repairAdoptsAFreeCentreAndDropsATakenOne() {
        // Mrs Ade's role says Akure and Lagos, the staffing only Akure; Lagos is free: she becomes its coordinator.
        var r = CoordinatorRules.repair(Map.of(ade, Set.of(akure, lagos)), Map.of(ade, Set.of(akure)), Map.of(akure, ade));
        assertThat(r.get(ade)).containsExactly(Map.entry(lagos, CoordinatorRules.Repair.ADOPT));
        // Lagos is Mr Lawal's: Dr Eze's role on it goes.
        var r2 = CoordinatorRules.repair(Map.of(eze, Set.of(lagos)), Map.of(), Map.of(lagos, lawal));
        assertThat(r2.get(eze)).containsExactly(Map.entry(lagos, CoordinatorRules.Repair.DROP));
        // Two roles on one free centre: the first is adopted, the second dropped (one coordinator per centre).
        Map<UUID, Set<UUID>> two = new LinkedHashMap<>();
        two.put(ade, Set.of(ondo));
        two.put(eze, Set.of(ondo));
        var r3 = CoordinatorRules.repair(two, Map.of(), Map.of());
        assertThat(r3.get(ade).get(ondo)).isEqualTo(CoordinatorRules.Repair.ADOPT);
        assertThat(r3.get(eze).get(ondo)).isEqualTo(CoordinatorRules.Repair.DROP);
    }
}
