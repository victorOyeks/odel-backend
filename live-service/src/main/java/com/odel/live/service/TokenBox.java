package com.odel.live.service;

import com.odel.common.OdelProperties;
import com.odel.common.Tokens;
import com.odel.live.config.LiveProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** AES-GCM for the lecturers' Google tokens at rest. The key comes from ODEL_LIVE_TOKEN_KEY (else the MFA key), never the database. */
@Component
public class TokenBox {
    private final SecretKeySpec key;

    public TokenBox(LiveProperties live, OdelProperties props) {
        String k = live.tokenKey() != null && !live.tokenKey().isBlank() ? live.tokenKey() : props.mfa().encryptionKey();
        byte[] raw = Base64.getDecoder().decode(k.trim());
        if (raw.length != 32) throw new IllegalStateException("ODEL_LIVE_TOKEN_KEY must be 32 bytes, base64");
        this.key = new SecretKeySpec(raw, "AES");
    }

    public String seal(String plain) {
        if (plain == null) return null;
        try {
            byte[] iv = new byte[12];
            Tokens.secureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] enc = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(12 + enc.length).put(iv).put(enc).array());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public String open(String box) {
        if (box == null) return null;
        try {
            byte[] all = Base64.getDecoder().decode(box);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("A stored Google token could not be read (was the key changed?)", e);
        }
    }
}
