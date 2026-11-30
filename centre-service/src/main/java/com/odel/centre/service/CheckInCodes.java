package com.odel.centre.service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/**
 * The check-in QR's token and the 6-character code under it (CD-06c, CI-02). Both change every window (20 s) and are signed with the
 * session's own key (HMAC-SHA256), so nobody can make one without the server, and an old photo of the QR stops working within a window.
 * The token carries the session id and the window: {@code base64url(sessionId(16) | window(8) | mac(12))}.
 */
public final class CheckInCodes {
    /** No 0/O, 1/I/L: easy to read off a projector and to type. */
    static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    public static final int CODE_LENGTH = 6;

    private CheckInCodes() {}

    public record Decoded(UUID sessionId, long window, byte[] mac) {}

    public static long window(Instant at, int seconds) {
        return Math.floorDiv(at.getEpochSecond(), seconds);
    }

    public static Instant windowEnds(long window, int seconds) {
        return Instant.ofEpochSecond((window + 1) * seconds);
    }

    public static String token(String key, UUID sessionId, long window) {
        ByteBuffer b = ByteBuffer.allocate(36);
        b.putLong(sessionId.getMostSignificantBits()).putLong(sessionId.getLeastSignificantBits()).putLong(window);
        b.put(mac(key, "qr|" + sessionId + "|" + window), 0, 12);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b.array());
    }

    /** The token's parts, or empty when it is not one of ours at all (wrong length, not base64). */
    public static Optional<Decoded> decode(String token) {
        if (token == null) return Optional.empty();
        byte[] raw;
        try {
            raw = Base64.getUrlDecoder().decode(token.trim());
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (raw.length != 36) return Optional.empty();
        ByteBuffer b = ByteBuffer.wrap(raw);
        UUID id = new UUID(b.getLong(), b.getLong());
        long w = b.getLong();
        byte[] mac = new byte[12];
        b.get(mac);
        return Optional.of(new Decoded(id, w, mac));
    }

    /** Is the token's signature right for this session's key (whatever its window)? */
    public static boolean signed(String key, Decoded d) {
        byte[] want = Arrays.copyOf(mac(key, "qr|" + d.sessionId() + "|" + d.window()), 12);
        return MessageDigest.isEqual(want, d.mac());
    }

    /** Accepted: this window or the one before (a phone that scanned at 19 s still gets in). */
    public static boolean fresh(long tokenWindow, long nowWindow) {
        return tokenWindow == nowWindow || tokenWindow == nowWindow - 1;
    }

    public static String code(String key, UUID sessionId, long window) {
        byte[] m = mac(key, "code|" + sessionId + "|" + window);
        StringBuilder s = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) s.append(ALPHABET.charAt((m[i] & 0xFF) % ALPHABET.length()));
        return s.toString();
    }

    /** "K7Q2MX" → "K7Q 2MX". */
    public static String label(String code) {
        return code.substring(0, 3) + " " + code.substring(3);
    }

    /** What a student typed, as a code: spaces, dashes and case ignored; null when it cannot be one. */
    public static String normalise(String typed) {
        if (typed == null) return null;
        String s = typed.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
        if (s.length() != CODE_LENGTH) return null;
        for (char c : s.toCharArray()) if (ALPHABET.indexOf(c) < 0) return null;
        return s;
    }

    public static String newKey() {
        byte[] k = new byte[32];
        new java.security.SecureRandom().nextBytes(k);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(k);
    }

    private static byte[] mac(String key, String data) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return m.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
