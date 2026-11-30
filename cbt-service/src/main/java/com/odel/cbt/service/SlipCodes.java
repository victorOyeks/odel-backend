package com.odel.cbt.service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

/**
 * Slip codes (K7Q-2MX): six characters from an alphabet without look-alikes (no 0/O, 1/I/L), derived from the server key, the candidate
 * and the issue number, so the database never holds the code (only {@link #hash}) and the slip can still be printed again.
 */
public final class SlipCodes {
    public static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private final byte[] key;

    public SlipCodes(byte[] key) {
        if (key == null || key.length < 32) throw new IllegalStateException("ODEL_CBT_SLIP_KEY must be at least 32 bytes (base64)");
        this.key = key.clone();
    }

    /** The code for a candidate's n-th slip (no dash). */
    public String code(UUID candidateId, int issue) {
        byte[] mac = hmac("code|" + candidateId + "|" + issue);
        StringBuilder sb = new StringBuilder(6);
        long v = 0;
        for (int i = 0; i < 8; i++) v = (v << 8) | (mac[i] & 0xff);
        v &= Long.MAX_VALUE;
        for (int i = 0; i < 6; i++) {
            sb.append(ALPHABET.charAt((int) (v % ALPHABET.length())));
            v /= ALPHABET.length();
        }
        return sb.toString();
    }

    /** "K7Q2MX" → "K7Q-2MX". */
    public static String show(String code) {
        return code == null || code.length() != 6 ? code : code.substring(0, 3) + "-" + code.substring(3);
    }

    /** What the candidate typed, made comparable: capitals, no spaces or dashes. Null when it cannot be a code. */
    public static String normalise(String typed) {
        if (typed == null) return null;
        String s = typed.toUpperCase(Locale.ROOT).replaceAll("[\\s\\-_.]", "");
        if (s.length() != 6) return null;
        for (char c : s.toCharArray()) if (ALPHABET.indexOf(c) < 0) return null;
        return s;
    }

    /** What is stored: a keyed hash of the code within its slot. */
    public String hash(UUID slotId, String code) {
        return HexFormat.of().formatHex(hmac("hash|" + slotId + "|" + code));
    }

    /** A hall setup code as stored: a keyed hash within its room (a different purpose from slip codes, so the two never match). */
    public String setupHash(UUID roomId, String code) {
        return HexFormat.of().formatHex(hmac("setup|" + roomId + "|" + code));
    }

    /** A new random hall setup code (no dash): six characters from {@link #ALPHABET}. */
    public static String randomSetupCode(java.util.Random random) {
        StringBuilder sb = new StringBuilder(6);
        for (int i = 0; i < 6; i++) sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return sb.toString();
    }

    /** "K7Q2MX" → "K7Q 2MX": a setup code is shown with a space, a slip code with a dash, so the two are not mixed up. */
    public static String showSetup(String code) {
        return code == null || code.length() != 6 ? code : code.substring(0, 3) + " " + code.substring(3);
    }

    private byte[] hmac(String s) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return m.doFinal(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
