package com.odel.cbt.service;

import com.odel.cbt.dto.CbtDtos.Rejected;
import com.odel.cbt.dto.CbtDtos.SyncEvent;

import java.time.Instant;
import java.util.*;

/**
 * Changes from a computer the invigilator removed during the exam (owner decision of 30 Nov 2026), pure so the rules are tested without
 * a database. Removal is usually a fault (a frozen computer, a candidate moved to another seat), so what was typed there before the
 * removal is kept; anything typed after it is refused ({@code changes_after_removal}).
 *
 * <p><b>Which change is later.</b> Not the order the server receives them (a removed computer's changes arrive late by design, often
 * after she has carried on elsewhere), and not the client clocks alone (a frozen computer's clock is the least trustworthy thing in the
 * room). The server's own facts decide: the removal time and the attempt's highest stored seq at that moment ({@code seqAtRemoval}).
 * The removed computer's token stopped at the removal, so every change stored through the normal sync after it came from another
 * computer, and that computer numbered its changes above {@code seqAtRemoval} (sign-in's {@code nextSeq}). So for one question:
 * <ul>
 * <li>an answer stored with a seq above {@code seqAtRemoval} was made on her new computer, after the removal: it wins;</li>
 * <li>an answer stored with a seq at or below it was made before the removal on this computer (or an earlier one): the removed
 *     computer's own seq order decides (its numbering continued above every earlier computer's);</li>
 * <li>an answer applied from this removed computer earlier: its seq there decides;</li>
 * <li>an answer applied from another removed computer: the later removal wins (she wrote there after this one was removed).</li>
 * </ul>
 * The client's time is used only to tell before from after the removal, and is guarded: a change with no time, or a time after the
 * removal (a future time is always after it), is refused; a time before the exam started is clamped up to the start
 * ({@code countedAt}, kept for the hand-over and the record).
 */
public final class RemovedComputerRules {
    public static final String KEPT = "KEPT";
    public static final String LATER_ANSWER = "LATER_ANSWER";
    public static final String AFTER_REMOVAL = "changes_after_removal";

    private RemovedComputerRules() {}

    /** The removal: which computer, when, and the attempt's highest stored seq at that moment. */
    public record Removal(UUID computerId, Instant removedAt, int seqAtRemoval) {}

    /**
     * What is stored now for one question (an answer or a flag): its seq, and, when it came from a removed computer, which one, its seq
     * there and when that computer was removed.
     */
    public record Stored(int seq, UUID removedComputerId, Integer removedSeq, Instant removedAt) {
        public static Stored main(int seq) {
            return new Stored(seq, null, null, null);
        }
    }

    /** The attempt as the server sees it now. {@code onPaper} null: the paper is not known yet (nothing is refused as not on it). */
    public record Window(Set<String> onPaper, boolean started, Instant startedAt, Instant hardEnd, boolean submitted) {}

    /** One change logged from the removed computer, how it ended, and the time it counts at (null when refused). */
    public record Logged(SyncEvent event, String outcome, Instant countedAt) {}

    /**
     * The result of one batch: the new changes to log, the seqs to acknowledge (kept, kept but a later answer stands, or already on the
     * server), the refusals, and the newest applied change per question (answers and flags) to write.
     */
    public record Merge(List<Logged> logged, List<Integer> acked, List<Rejected> rejected, Map<String, Logged> answers, Map<String, Logged> flags) {
        public long count(String outcome) {
            return logged.stream().filter(x -> x.outcome().equals(outcome)).count();
        }
    }

    /** Why a change from the removed computer is refused, or null. A change made after the removal is refused first, whatever else. */
    static String refusal(SyncEvent e, Removal r, Window w) {
        if (w.submitted()) return "submitted";
        if (e.at() == null || e.at().isAfter(r.removedAt())) return AFTER_REMOVAL;
        if (e.questionId() == null || e.questionId().isBlank() || e.questionId().length() > 100) return "bad_question";
        if (w.onPaper() != null && !w.onPaper().contains(e.questionId())) return "not_on_paper";
        String ans = e.flagEvent() || e.answer() == null || e.answer().isNull() ? null : e.answer().toString();
        if (ans != null && ans.length() > HallService.MAX_ANSWER) return "answer_too_long";
        if (!w.started()) return "not_started";
        if (w.hardEnd() != null && e.at().isAfter(w.hardEnd())) return "after_time";
        return null;
    }

    /** The client's time clamped to the attempt window: not before the exam started, not after the removal. */
    static Instant countedAt(Instant at, Instant startedAt, Instant removedAt) {
        Instant t = at;
        if (startedAt != null && t.isBefore(startedAt)) t = startedAt;
        if (t.isAfter(removedAt)) t = removedAt;
        return t;
    }

    /** Whether change {@code seq} from the removed computer replaces what is stored for its question (see the class comment). */
    static boolean wins(Stored cur, Removal r, int seq) {
        if (cur == null) return true;
        if (cur.removedComputerId() != null) {
            boolean same = cur.removedComputerId().equals(r.computerId());
            if (!same && cur.removedAt() != null && !cur.removedAt().equals(r.removedAt())) return r.removedAt().isAfter(cur.removedAt());
            return cur.removedSeq() == null || seq > cur.removedSeq();
        }
        if (cur.seq() > r.seqAtRemoval()) return false; // changed again on her new computer, after the removal
        return seq > cur.seq();
    }

    /**
     * One batch from the removed computer.
     *
     * @param logged    the seqs of this computer already logged for the attempt, with their outcome (a replay is answered the same way)
     * @param mainStored the batch's seqs that reached the server through the normal sync before the removal (only the reply was lost)
     * @param answers   what is stored now per question for the batch's answer changes
     * @param flags     the same for its flag changes
     */
    public static Merge merge(List<SyncEvent> batch, Map<Integer, String> logged, Set<Integer> mainStored, Map<String, Stored> answers,
                              Map<String, Stored> flags, Removal r, Window w) {
        List<SyncEvent> events = new ArrayList<>();
        List<Rejected> rejected = new ArrayList<>();
        for (SyncEvent e : batch == null ? List.<SyncEvent>of() : batch) {
            if (e == null || e.seq() == null || e.seq() <= 0) rejected.add(new Rejected(e == null || e.seq() == null ? 0 : e.seq(), "bad_seq"));
            else events.add(e);
        }
        events.sort(Comparator.comparingInt(SyncEvent::seq));
        Map<String, Stored> ans = new HashMap<>(answers), fl = new HashMap<>(flags);
        List<Logged> out = new ArrayList<>();
        List<Integer> acked = new ArrayList<>();
        Map<String, Logged> applied = new LinkedHashMap<>(), appliedFlags = new LinkedHashMap<>();
        Set<Integer> seen = new HashSet<>();
        for (SyncEvent e : events) {
            int seq = e.seq();
            if (!seen.add(seq)) continue;
            String before = logged.get(seq);
            if (before != null) {
                if (KEPT.equals(before) || LATER_ANSWER.equals(before)) acked.add(seq);
                else rejected.add(new Rejected(seq, before));
                continue;
            }
            if (mainStored.contains(seq)) {
                acked.add(seq);
                continue;
            }
            String why = refusal(e, r, w);
            if (why != null) {
                out.add(new Logged(e, why, null));
                rejected.add(new Rejected(seq, why));
                continue;
            }
            Instant at = countedAt(e.at(), w.startedAt(), r.removedAt());
            Map<String, Stored> target = e.flagEvent() ? fl : ans;
            if (wins(target.get(e.questionId()), r, seq)) {
                Logged x = new Logged(e, KEPT, at);
                out.add(x);
                target.put(e.questionId(), new Stored(r.seqAtRemoval(), r.computerId(), seq, r.removedAt()));
                (e.flagEvent() ? appliedFlags : applied).put(e.questionId(), x);
            } else {
                out.add(new Logged(e, LATER_ANSWER, at));
            }
            acked.add(seq);
        }
        Collections.sort(acked);
        return new Merge(out, acked, rejected, applied, appliedFlags);
    }

    // ------------------------------------------------------------------ the session report

    /** How the changes from removed computers ended (a sitting, or one candidate). */
    public record Counts(int arrived, int kept, int laterAnswer, int afterRemoval, int otherRefused) {
        public static final Counts NONE = new Counts(0, 0, 0, 0, 0);

        public Counts plus(String outcome, int n) {
            return switch (outcome) {
                case KEPT -> new Counts(arrived + n, kept + n, laterAnswer, afterRemoval, otherRefused);
                case LATER_ANSWER -> new Counts(arrived + n, kept + n, laterAnswer + n, afterRemoval, otherRefused);
                case AFTER_REMOVAL -> new Counts(arrived + n, kept, laterAnswer, afterRemoval + n, otherRefused);
                default -> new Counts(arrived + n, kept, laterAnswer, afterRemoval, otherRefused + n);
            };
        }

        public Counts plus(Counts o) {
            return new Counts(arrived + o.arrived, kept + o.kept, laterAnswer + o.laterAnswer, afterRemoval + o.afterRemoval, otherRefused + o.otherRefused);
        }
    }

    static String changes(int n) {
        return n == 1 ? "1 change" : n + " changes";
    }

    /** The report's sentence for a sitting. */
    public static String message(Counts c) {
        if (c.arrived() == 0) return "No changes came from a removed computer.";
        StringBuilder b = new StringBuilder(changes(c.arrived())).append(c.arrived() == 1 ? " was" : " were")
                .append(" sent from a removed computer after it was removed: ").append(c.kept()).append(" accepted (made before the removal)");
        if (c.laterAnswer() > 0) b.append(", ").append(c.laterAnswer()).append(" of them already changed again later (on the new computer), so the later answer stands");
        b.append("; ").append(c.afterRemoval()).append(" refused because ").append(c.afterRemoval() == 1 ? "it was" : "they were").append(" made after the removal");
        if (c.otherRefused() > 0) b.append("; ").append(c.otherRefused()).append(" refused for another reason (for example after the exam was handed in)");
        return b.append('.').toString();
    }

    /** The CSV and PDF note for one candidate ("" when nothing came from a removed computer). */
    public static String note(Counts c) {
        if (c.arrived() == 0) return "";
        StringBuilder b = new StringBuilder("From a removed computer: ").append(changes(c.kept())).append(" accepted");
        if (c.laterAnswer() > 0) b.append(" (").append(c.laterAnswer()).append(" replaced by a later answer)");
        b.append(", ").append(c.afterRemoval()).append(" refused (made after removal)");
        if (c.otherRefused() > 0) b.append(", ").append(c.otherRefused()).append(" refused (other)");
        return b.toString();
    }
}
