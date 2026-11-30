package com.odel.results.service;

import com.odel.common.ApiException;
import com.odel.results.dto.TranscriptDtos.RequestIn;
import org.springframework.http.HttpStatus;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * What a transcript request must say, and what it costs. The fees are fixed here until the Registry's settings page (RX-04) exists:
 * official ₦5,000 (courier within Nigeria + ₦3,500), student copy ₦2,000.
 */
public final class TranscriptRules {
    public static final int OFFICIAL_FEE = 5000;
    public static final int COURIER_FEE = 3500;
    public static final int COPY_FEE = 2000;

    private TranscriptRules() {}

    /** The request cleaned up: type and delivery in capitals, empty text as null. Refuses with every field's problem. */
    public static RequestIn check(RequestIn in) {
        Map<String, String> problems = new LinkedHashMap<>();
        if (in == null) {
            throw ApiException.badRequest("invalid", "Choose the kind of transcript.");
        }
        String type = upper(in.type());
        String delivery = upper(in.delivery());
        String receiverName = text(in.receiverName());
        String receiverEmail = text(in.receiverEmail());
        String address = text(in.address());
        String purpose = text(in.purpose());
        if (!"OFFICIAL".equals(type) && !"STUDENT_COPY".equals(type)) {
            problems.put("type", "Choose an official transcript or a student copy.");
        }
        if ("STUDENT_COPY".equals(type)) {
            delivery = null;
            receiverName = null;
            receiverEmail = null;
            address = null;
        }
        if ("OFFICIAL".equals(type)) {
            if (!"EMAIL".equals(delivery) && !"COURIER".equals(delivery) && !"COLLECT".equals(delivery)) {
                problems.put("delivery", "Choose email, courier or collect at the Registry.");
            }
            boolean needsReceiver = "EMAIL".equals(delivery) || "COURIER".equals(delivery);
            if (needsReceiver && receiverName == null) {
                problems.put("receiverName", "Who should receive it? For example MTN Foundation Scholarships.");
            }
            if ("EMAIL".equals(delivery) && (receiverEmail == null || !receiverEmail.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+"))) {
                problems.put("receiverEmail", "Give the receiver's email address.");
            }
            if ("COURIER".equals(delivery) && address == null) {
                problems.put("address", "Give the full postal address in Nigeria.");
            }
        }
        if (purpose != null && purpose.length() > 300) {
            problems.put("purpose", "Keep the purpose under 300 characters.");
        }
        if (!problems.isEmpty()) {
            throw ApiException.fields(HttpStatus.BAD_REQUEST, "invalid", problems.values().iterator().next(), problems);
        }
        return new RequestIn(type, delivery, receiverName, receiverEmail, address, purpose);
    }

    /** The fee in naira for a checked request. */
    public static int fee(String type, String delivery) {
        if ("STUDENT_COPY".equals(type)) {
            return COPY_FEE;
        }
        if ("COURIER".equals(delivery)) {
            return OFFICIAL_FEE + COURIER_FEE;
        }
        return OFFICIAL_FEE;
    }

    /** "TRN-0312": the request's number in the university. */
    public static String number(int seq) {
        return "TRN-" + String.format(Locale.ROOT, "%04d", seq);
    }

    public static String typeLabel(String type) {
        if ("STUDENT_COPY".equals(type)) {
            return "Student copy (not official)";
        }
        return "Official transcript";
    }

    public static String deliveryLabel(String delivery) {
        if (delivery == null) {
            return null;
        }
        switch (delivery) {
            case "EMAIL":
                return "Email (sealed PDF)";
            case "COURIER":
                return "Courier (printed and sealed)";
            default:
                return "Collect at the Registry";
        }
    }

    /** The student's words for each state (TR-02); the Registry's chips use the same words. */
    public static String statusLabel(String status, String type, String delivery) {
        switch (status) {
            case "TO_CHECK":
                return "Being checked by the Registry";
            case "ON_HOLD":
                return "On hold";
            case "REJECTED":
                return "Not issued";
            default:
                break;
        }
        if ("STUDENT_COPY".equals(type)) {
            return "Ready to download";
        }
        if ("EMAIL".equals(delivery)) {
            return "Signed and sent";
        }
        if ("COURIER".equals(delivery)) {
            return "Signed · being dispatched";
        }
        return "Signed · ready to collect";
    }

    static String upper(String value) {
        String trimmed = text(value);
        return trimmed == null ? null : trimmed.toUpperCase(Locale.ROOT);
    }

    static String text(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
