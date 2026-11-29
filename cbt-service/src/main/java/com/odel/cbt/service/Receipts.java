package com.odel.cbt.service;

import com.odel.common.Tokens;

/** Receipt codes for submitted exams: CBT-8Q4K-2219 (four letters or digits without look-alikes, then four digits). */
public final class Receipts {
    private Receipts() {}

    public static String next() {
        var r = Tokens.secureRandom();
        StringBuilder sb = new StringBuilder("CBT-");
        for (int i = 0; i < 4; i++) sb.append(SlipCodes.ALPHABET.charAt(r.nextInt(SlipCodes.ALPHABET.length())));
        sb.append('-');
        for (int i = 0; i < 4; i++) sb.append(r.nextInt(10));
        return sb.toString();
    }

    public static boolean looksRight(String s) {
        return s != null && s.matches("CBT-[" + SlipCodes.ALPHABET + "]{4}-\\d{4}");
    }
}
