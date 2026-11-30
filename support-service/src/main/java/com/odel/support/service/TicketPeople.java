package com.odel.support.service;

import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.support.client.PeerClient;
import com.odel.support.dto.PeerDtos.CentreCoordinator;
import com.odel.support.dto.PeerDtos.StaffMember;
import com.odel.support.entity.Ticket;
import com.odel.support.entity.Ticket.Level;
import com.odel.support.service.Notifier.Notice;
import com.odel.support.service.Notifier.Recipient;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * The people a ticket concerns: the person who raised it, and the staff at a level (the centre's coordinator, the ODeL admins, the
 * platform team). Staff lists come from identity-service, one call per list (cached), never one per ticket.
 */
@Service
public class TicketPeople {
    private final PeerClient peers;

    public TicketPeople(PeerClient peers) {
        this.peers = peers;
    }

    public Recipient raiser(Ticket ticket) {
        String link = "/staff/help/tickets/" + ticket.getId();
        if (Role.STUDENT.name().equals(ticket.getRaisedByRole())) {
            link = "/help/tickets/" + ticket.getId();
        }
        return new Recipient(ticket.getRaisedById(), ticket.getRaisedByEmail(), ticket.getRaisedByName(), link);
    }

    /** The coordinator of the ticket's centre this session, or null. */
    public UUID coordinatorId(UUID centreId) {
        if (centreId == null) {
            return null;
        }
        for (CentreCoordinator centre : peers.coordinators()) {
            if (centreId.equals(centre.centreId())) {
                return centre.userId();
            }
        }
        return null;
    }

    /** The staff at a level of the current university (for the platform team: see platformTeam). */
    public List<Recipient> atLevel(Ticket ticket, Level level) {
        String link = "/staff/support/tickets/" + ticket.getId();
        List<Recipient> people = new ArrayList<>();
        if (level == Level.COORDINATOR) {
            UUID coordinator = coordinatorId(ticket.getCentreId());
            if (coordinator == null) {
                return people;
            }
            StaffMember member = staffMember(Role.CENTRE_COORDINATOR, coordinator);
            if (member != null) {
                people.add(new Recipient(member.id(), member.email(), member.fullName(), link));
            }
            return people;
        }
        if (level == Level.ODEL_OFFICE) {
            for (StaffMember member : peers.staff(Role.ODEL_ADMIN.name())) {
                people.add(new Recipient(member.id(), member.email(), member.fullName(), link));
            }
        }
        return people;
    }

    /** The platform team (super admins and platform support), read on the platform. */
    public List<Recipient> platformTeam(Ticket ticket) {
        String link = "/support/tickets/" + ticket.getId();
        return TenantContext.runAs(TenantContext.PLATFORM_TENANT_ID, () -> {
            List<Recipient> people = new ArrayList<>();
            Set<UUID> seen = new HashSet<>();
            List<StaffMember> team = new ArrayList<>(peers.staff(Role.SUPER_ADMIN.name()));
            team.addAll(peers.staff(Role.PLATFORM_SUPPORT.name()));
            for (StaffMember member : team) {
                if (seen.add(member.id())) {
                    people.add(new Recipient(member.id(), member.email(), member.fullName(), link));
                }
            }
            return people;
        });
    }

    private StaffMember staffMember(Role role, UUID userId) {
        for (StaffMember member : peers.staff(role.name())) {
            if (member.id().equals(userId)) {
                return member;
            }
        }
        return null;
    }

    /** "Mrs Bisi Ade at Akure Study Centre", "the ODeL office", "the platform team". */
    public String who(Ticket ticket) {
        if (ticket.getLevel() == Level.COORDINATOR) {
            String name = peers.name(coordinatorId(ticket.getCentreId()));
            if (name == null) {
                return ticket.getCentreName();
            }
            return name + " at " + ticket.getCentreName();
        }
        if (ticket.getLevel() == Level.ODEL_OFFICE) {
            return "the ODeL office";
        }
        return "the platform team";
    }

    /** The basic placeholders every ticket message has. */
    public static Map<String, Object> vars(Ticket ticket) {
        Map<String, Object> vars = new HashMap<>();
        vars.put("ticket", ticket.label());
        vars.put("subject", ticket.getSubject());
        vars.put("raisedBy", ticket.getRaisedByName());
        return vars;
    }

    /**
     * Tells everyone at a level, in the right place: the platform team on the console, everyone else in the university.
     * Sends nothing when nobody holds the level.
     */
    public void tellLevel(Notifier notifier, Ticket ticket, Level level, String template, Map<String, Object> vars) {
        List<Notice> notices = new ArrayList<>();
        if (level == Level.PROVIDER) {
            for (Recipient person : platformTeam(ticket)) {
                notices.add(new Notice(person, template, vars));
            }
            notifier.sendOnPlatform(notices);
            return;
        }
        for (Recipient person : atLevel(ticket, level)) {
            notices.add(new Notice(person, template, vars));
        }
        notifier.send(notices);
    }

    public void tellRaiser(Notifier notifier, Ticket ticket, String template, Map<String, Object> vars) {
        notifier.send(List.of(new Notice(raiser(ticket), template, vars)));
    }
}
