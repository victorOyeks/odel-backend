package com.odel.cbt.service;

import com.odel.cbt.client.PeerClient;
import com.odel.cbt.config.CbtClock;
import com.odel.cbt.config.CbtProperties;
import com.odel.cbt.entity.Candidate;
import com.odel.cbt.entity.ExamSlot;
import com.odel.cbt.entity.Sitting;
import com.odel.common.OdelProperties;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Exam slips (X-03): issuing a candidate's slip code (only its keyed hash is stored), reading it back for her slip, and the slip PDF with
 * every exam of the semester. A seat change keeps the code; a move to another slot (make-up, another centre) gets a new one.
 */
@Service
public class Slips {
    private final SlipCodes codes;
    private final PeerClient peers;
    private final CbtClock clock;

    public Slips(CbtProperties props, OdelProperties odel, PeerClient peers, CbtClock clock) {
        String k = props.slipKey() != null && !props.slipKey().isBlank() ? props.slipKey() : odel.mfa().encryptionKey();
        this.codes = new SlipCodes(Base64.getDecoder().decode(k.trim()));
        this.peers = peers;
        this.clock = clock;
    }

    public SlipCodes codes() {
        return codes;
    }

    /** Gives the candidate a slip code (new issue number) unique among {@code taken} hashes of the slot; returns the code. */
    public String issue(Candidate c, Set<String> taken) {
        int issue = c.getSlipIssue();
        String code, hash;
        do {
            issue++;
            code = codes.code(c.getId(), issue);
            hash = codes.hash(c.getSlotId(), code);
        } while (taken.contains(hash));
        c.setSlipIssue(issue);
        c.setSlipHash(hash);
        c.setSlipIssuedAt(clock.now());
        taken.add(hash);
        return code;
    }

    /** The candidate's current code ("K7Q-2MX"), or null before a slip was issued. */
    public String code(Candidate c) {
        if (c.getSlipHash() == null || c.getSlipIssue() <= 0) return null;
        return SlipCodes.show(codes.code(c.getId(), c.getSlipIssue()));
    }

    public boolean matches(Candidate c, String typed) {
        String n = SlipCodes.normalise(typed);
        return n != null && c.getSlipHash() != null && codes.hash(c.getSlotId(), n).equals(c.getSlipHash());
    }

    public record Row(Candidate candidate, ExamSlot slot, Sitting sitting) {}

    /** The slip PDF for one student: every published exam of the semester she is booked for. */
    public byte[] pdf(String fullName, String matric, String centre, String semesterLabel, List<Row> rows) {
        var look = peers.look();
        List<String[]> table = new ArrayList<>();
        for (Row r : rows) {
            ExamSlot s = r.slot();
            Candidate c = r.candidate();
            String where = c.getCentreName() + (r.sitting() != null ? " · " + r.sitting().getRoomName() : "");
            String seat = c.getSeat() != null && c.getSlipIssuedAt() != null ? c.getSeat() : "Seat to follow";
            String code = s.cbt() ? (code(c) == null ? "Follows with your seat" : code(c)) : "Paper exam";
            table.add(new String[]{s.getCourseCode(), s.getCourseTitle(), Labels.when(s.getStartsAt(), s.getEndsAt()), s.cbt() ? "CBT" : "Paper", where, seat, code});
        }
        return Pdfs.render(new Pdfs.Doc(look.name(), "Open and Distance e-Learning · Examinations", look.primaryColor(),
                "Exam slip · " + semesterLabel,
                List.of(new String[]{"Name", fullName}, new String[]{"Matric number", matric}, new String[]{"Study centre", centre}),
                List.of(new Pdfs.Table(new String[]{"Code", "Course", "When", "Mode", "Where", "Seat", "Slip code"},
                        new float[]{1.1f, 2.6f, 2.8f, 0.9f, 2.4f, 1.1f, 1.5f}, table)),
                List.of("Bring this slip and a photo ID. Arrive 30 minutes early. Sign in at your seat with your matric number and the slip code of that exam.",
                        "Your answers are saved on the computer as you go, even if the internet drops. Do not close the browser.",
                        "Keep your slip code private: it is your password for the exam."),
                null, "Printed " + Labels.at(clock.now()) + " · " + look.name() + " ODeL", true));
    }

    /** The attendance sheet of a sitting (CO-03): seat, matric, name, a signature column, two invigilator lines. */
    public byte[] attendanceSheet(ExamSlot s, Sitting st, List<Candidate> seated, List<String> invigilators) {
        var look = peers.look();
        List<String[]> rows = new ArrayList<>();
        for (Candidate c : seated) rows.add(new String[]{c.getSeat(), c.getMatricNumber(), c.getFullName(), "", ""});
        return Pdfs.render(new Pdfs.Doc(look.name(), "Open and Distance e-Learning · Examinations", look.primaryColor(),
                "Attendance sheet · " + s.getCourseCode() + " · " + st.getRoomName(),
                List.of(new String[]{"Exam", s.getCourseCode() + " · " + s.getCourseTitle()}, new String[]{"When", Labels.when(s.getStartsAt(), s.getEndsAt())},
                        new String[]{"Where", st.getCentreName() + " · " + st.getRoomName()}, new String[]{"Candidates", Integer.toString(seated.size())},
                        new String[]{"Invigilators", invigilators.isEmpty() ? "—" : String.join(", ", invigilators)}),
                List.of(new Pdfs.Table(new String[]{"Seat", "Matric number", "Name", "Signature", "Time in"}, new float[]{1f, 2.4f, 3.4f, 2.4f, 1.2f}, rows)),
                null, List.of("Invigilator 1", "Invigilator 2"), "Printed " + Labels.at(clock.now()), false));
    }
}
