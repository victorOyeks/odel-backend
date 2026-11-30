package com.odel.centre.service;

import com.odel.common.ApiException;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;

/** The centre issues log: kinds of issue and how an issue moves between open, assigned and resolved. */
public final class IssueRules {
    public static final List<String> TYPES = List.of("POWER", "INTERNET", "EQUIPMENT", "SECURITY", "OTHER");
    public static final List<String> STATUSES = List.of("OPEN", "ASSIGNED", "RESOLVED");

    private IssueRules() {}

    public static String typeLabel(String type) {
        switch (type) {
            case "POWER":
                return "Power";
            case "INTERNET":
                return "Internet";
            case "EQUIPMENT":
                return "Equipment";
            case "SECURITY":
                return "Security";
            default:
                return "Other";
        }
    }

    public static String statusLabel(String status) {
        switch (status) {
            case "OPEN":
                return "Open";
            case "ASSIGNED":
                return "Assigned";
            default:
                return "Resolved";
        }
    }

    /**
     * The status after an update: the one asked for, or the same. Assigning needs a name; a resolved issue can only be reopened (OPEN)
     * or get a note.
     */
    public static String next(String current, String asked, String assignedTo) {
        if (asked == null || asked.isBlank()) {
            return current;
        }
        String wanted = asked.trim().toUpperCase();
        if (!STATUSES.contains(wanted)) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Choose open, assigned or resolved.", Map.of("status", "Use OPEN, ASSIGNED or RESOLVED."));
        }
        if (wanted.equals("ASSIGNED") && (assignedTo == null || assignedTo.isBlank())) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", "Say who it is assigned to.", Map.of("assignedTo", "Who is fixing it?"));
        }
        if (current.equals("RESOLVED") && wanted.equals("ASSIGNED")) {
            throw new ApiException(HttpStatus.CONFLICT, "resolved", "This issue is resolved. Reopen it first.");
        }
        return wanted;
    }
}
