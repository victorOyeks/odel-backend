package com.odel.assessment.service;

/** Page sizes: 25 by default, never more than 100. */
public final class Paging {
    private Paging() {}

    public static int size(int requested) {
        if (requested <= 0) {
            return 25;
        }
        return Math.min(requested, 100);
    }
}
