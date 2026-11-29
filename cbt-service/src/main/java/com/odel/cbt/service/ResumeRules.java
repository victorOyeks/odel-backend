package com.odel.cbt.service;

import com.odel.cbt.dto.CbtDtos.FlagView;
import com.odel.cbt.dto.CbtDtos.ResumeState;
import com.odel.cbt.dto.CbtDtos.StoredAnswer;
import com.odel.cbt.dto.CbtDtos.StoredFlag;

import java.util.*;

/**
 * What a browser needs to carry on an attempt it has no copy of (pure): the highest stored seq (answers and refusals both use a seq),
 * how far the run 1…n is unbroken, the gaps below the highest seq, the next seq to give an answer change, and her latest stored
 * answer per question (cleared answers left out), and the questions she has flagged for review (answered or not; unflagged ones left
 * out). Only what she sent comes back: never a correct answer or a mark.
 */
public final class ResumeRules {
    static final int MAX_GAPS = 50;

    private ResumeRules() {}

    /**
     * @param ackedThrough the attempt's unbroken run
     * @param storedAbove  every stored seq above {@code ackedThrough}, sorted
     * @param answers      the latest stored answer per question
     */
    public static ResumeState of(int ackedThrough, List<Integer> storedAbove, List<StoredAnswer> answers) {
        return of(ackedThrough, storedAbove, answers, List.of());
    }

    /**
     * @param flags the latest stored flag state per question
     */
    public static ResumeState of(int ackedThrough, List<Integer> storedAbove, List<StoredAnswer> answers, List<StoredFlag> flags) {
        int through = SyncRules.ackedThrough(ackedThrough, storedAbove);
        int last = through;
        for (int s : storedAbove) last = Math.max(last, s);
        List<String> missing = SyncRules.missing(through, last, storedAbove, MAX_GAPS);
        List<StoredAnswer> out = new ArrayList<>();
        for (StoredAnswer a : answers) if (a.answer() != null && !a.answer().isNull()) out.add(a);
        out.sort(Comparator.comparingInt(StoredAnswer::seq));
        List<FlagView> flagged = new ArrayList<>();
        for (StoredFlag f : flags) if (f.flagged()) flagged.add(new FlagView(f.questionId(), f.seq()));
        flagged.sort(Comparator.comparingInt(FlagView::seq));
        return new ResumeState(last, through, last + 1, missing, out, flagged);
    }
}
