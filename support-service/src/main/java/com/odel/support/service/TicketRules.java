package com.odel.support.service;

import com.odel.common.security.Role;
import com.odel.support.dto.TicketDtos.ClockView;
import com.odel.support.entity.Ticket;
import com.odel.support.entity.Ticket.Level;
import com.odel.support.entity.Ticket.Status;

import java.time.Duration;
import java.time.Instant;

/**
 * The ticket rules in one place, without any database or network: where a new ticket starts, the levels above and below, the
 * 48-hour clock (paused while staff wait for the person), and the 7-day reopen window.
 */
public final class TicketRules {
    private TicketRules() {}

    /**
     * Where a new ticket starts: a student's at her centre coordinator (straight to the ODeL office when the centre has none); a staff
     * member's at the ODeL office; an ODeL admin's at the platform team.
     */
    public static Level firstLevel(Role raiser, boolean centreHasCoordinator) {
        if (raiser == Role.STUDENT) {
            if (centreHasCoordinator) {
                return Level.COORDINATOR;
            }
            return Level.ODEL_OFFICE;
        }
        if (raiser == Role.ODEL_ADMIN) {
            return Level.PROVIDER;
        }
        return Level.ODEL_OFFICE;
    }

    /** The next level up, or null at the platform team. */
    public static Level above(Level level) {
        if (level == Level.COORDINATOR) {
            return Level.ODEL_OFFICE;
        }
        if (level == Level.ODEL_OFFICE) {
            return Level.PROVIDER;
        }
        return null;
    }

    /** The level below, or null at the centre. */
    public static Level below(Level level) {
        if (level == Level.PROVIDER) {
            return Level.ODEL_OFFICE;
        }
        if (level == Level.ODEL_OFFICE) {
            return Level.COORDINATOR;
        }
        return null;
    }

    /** The ticket reaches a level: open there, with a new clock of slaHours. */
    public static void moveTo(Ticket ticket, Level level, Instant now, int slaHours) {
        ticket.setLevel(level);
        ticket.setStatus(Status.OPEN);
        ticket.setLevelSince(now);
        ticket.setDueAt(now.plus(Duration.ofHours(slaHours)));
        ticket.setPausedAt(null);
        ticket.setDueWarned(false);
        ticket.setUpdatedAt(now);
    }

    /** Staff asked the person a question: the clock stops until she answers. */
    public static void pause(Ticket ticket, Instant now) {
        if (ticket.getStatus() == Status.WAITING) {
            return;
        }
        ticket.setStatus(Status.WAITING);
        ticket.setPausedAt(now);
        ticket.setUpdatedAt(now);
    }

    /** The person answered: the clock runs again, with the paused time added back. */
    public static void resume(Ticket ticket, Instant now) {
        if (ticket.getStatus() != Status.WAITING) {
            return;
        }
        if (ticket.getPausedAt() != null) {
            Duration paused = Duration.between(ticket.getPausedAt(), now);
            ticket.setDueAt(ticket.getDueAt().plus(paused));
        }
        ticket.setPausedAt(null);
        ticket.setStatus(Status.OPEN);
        ticket.setUpdatedAt(now);
    }

    /** The clock ran out (only an open ticket's clock runs). */
    public static boolean overdue(Ticket ticket, Instant now) {
        return ticket.getStatus() == Status.OPEN && !ticket.getDueAt().isAfter(now);
    }

    /** May the person reopen it now? A fixed ticket yes; a closed one only within reopenDays of closing. */
    public static boolean canReopen(Ticket ticket, Instant now, int reopenDays) {
        if (ticket.getStatus() == Status.RESOLVED) {
            return true;
        }
        if (ticket.getStatus() != Status.CLOSED || ticket.getClosedAt() == null) {
            return false;
        }
        return now.isBefore(reopenUntil(ticket, reopenDays));
    }

    public static Instant reopenUntil(Ticket ticket, int reopenDays) {
        if (ticket.getClosedAt() == null) {
            return null;
        }
        return ticket.getClosedAt().plus(Duration.ofDays(reopenDays));
    }

    /** "41 h left", "Overdue 1 h", "Paused · waiting for the student", or nothing once fixed or closed. */
    public static ClockView clock(Ticket ticket, Instant now) {
        Status status = ticket.getStatus();
        if (status == Status.RESOLVED || status == Status.CLOSED) {
            return new ClockView(null, null, false, false, null);
        }
        if (status == Status.WAITING) {
            long left = hoursBetween(ticket.getPausedAt(), ticket.getDueAt());
            return new ClockView(ticket.getDueAt(), left, false, true, "Paused · waiting for the student");
        }
        if (!ticket.getDueAt().isAfter(now)) {
            long over = Math.max(1, hoursBetween(ticket.getDueAt(), now));
            return new ClockView(ticket.getDueAt(), 0L, true, false, "Overdue " + over + " h");
        }
        long left = hoursBetween(now, ticket.getDueAt());
        return new ClockView(ticket.getDueAt(), left, false, false, Math.max(left, 1) + " h left");
    }

    /** Whole hours from one time to another, rounded down (never negative). */
    static long hoursBetween(Instant from, Instant to) {
        if (from == null || to == null || !to.isAfter(from)) {
            return 0;
        }
        return Duration.between(from, to).toHours();
    }

    public static String levelLabel(Level level) {
        if (level == Level.COORDINATOR) {
            return "Centre";
        }
        if (level == Level.ODEL_OFFICE) {
            return "ODeL office";
        }
        return "Platform team";
    }

    /** "the ODeL office", "the platform team": the level in a sentence. */
    public static String levelInSentence(Level level) {
        if (level == Level.COORDINATOR) {
            return "your centre coordinator";
        }
        if (level == Level.ODEL_OFFICE) {
            return "the ODeL office";
        }
        return "the platform team";
    }

    /** The status chip. The person sees "Waiting for your answer"; staff see "Waiting for the student". */
    public static String statusLabel(Ticket ticket, boolean forRaiser) {
        Status status = ticket.getStatus();
        if (status == Status.CLOSED) {
            return "Closed";
        }
        if (status == Status.RESOLVED) {
            if (forRaiser) {
                return "Fixed · tell us if it works";
            }
            return "Fixed · waiting for the student";
        }
        if (status == Status.WAITING) {
            if (forRaiser) {
                return "Waiting for your answer";
            }
            return "Waiting for the student";
        }
        if ("SENT_BACK".equals(ticket.getLastAction())) {
            return "Sent back";
        }
        if ("REOPENED".equals(ticket.getLastAction())) {
            return "Reopened";
        }
        return "Open";
    }

    /** "Very poor" … "Very good" for a 1–5 rating. */
    public static String ratingLabel(Integer rating) {
        if (rating == null) {
            return null;
        }
        String[] words = {"Very poor", "Poor", "OK", "Good", "Very good"};
        if (rating < 1 || rating > 5) {
            return null;
        }
        return words[rating - 1];
    }
}
