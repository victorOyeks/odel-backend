package com.odel.registration.service;

import org.junit.jupiter.api.Test;

import com.odel.registration.dto.PeerDtos.StaffMember;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RequestLinkTest {
    @Test
    void theNotificationOpensTheRequestOnApprovals() {
        UUID id = UUID.fromString("41791e80-c7e8-40e9-a1fe-c75757606e78");
        assertThat(RequestService.requestLink(id)).isEqualTo("/staff/registration/requests?id=41791e80-c7e8-40e9-a1fe-c75757606e78");
    }

    @Test
    void aCentreWithNoCoordinatorTellsTheActiveOdelAdmins() {
        StaffMember ngozi = new StaffMember(UUID.randomUUID(), "Ngozi Adebayo", "ngozi@wesleyuni.edu.ng", "ACTIVE");
        StaffMember invited = new StaffMember(UUID.randomUUID(), "Kemi Ola", "k.ola@wesleyuni.edu.ng", "INVITED");
        StaffMember suspended = new StaffMember(UUID.randomUUID(), "Old Admin", "old@wesleyuni.edu.ng", "SUSPENDED");
        assertThat(RequestService.activeAdmins(List.of(ngozi, invited, suspended))).containsExactly(ngozi, invited);
    }
}
