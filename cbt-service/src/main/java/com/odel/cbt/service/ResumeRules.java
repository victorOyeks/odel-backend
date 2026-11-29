package com.odel.cbt.service;

import com.odel.cbt.dto.CbtDtos.ResumeState;
import com.odel.cbt.dto.CbtDtos.StoredAnswer;

import java.util.*;

/**
 * What a browser needs to carry on an attempt it has no copy of (pure): the highest stored seq (answers and refusals both use a seq),
 * how far the run 1…n is unbroken, the gaps below the highest seq, the next seq to give an answer change, and her latest stored
 * answer per question (cleared answers left out). Only what she sent comes back: never a correct answer or a mark.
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
        int through = SyncRules.ackedThrough(ackedThrough, storedAbove);
        int last = through;
        for (int s : storedAbove) last = Math.max(last, s);
        List<String> missing = SyncRules.missing(through, last, storedAbove, MAX_GAPS);
        List<StoredAnswer> out = new ArrayList<>();
        for (StoredAnswer a : answers) if (a.answer() != null && !a.answer().isNull()) out.add(a);
        out.sort(Comparator.comparingInt(StoredAnswer::seq));
        return new ResumeState(last, through, last + 1, missing, out);
    }
}
