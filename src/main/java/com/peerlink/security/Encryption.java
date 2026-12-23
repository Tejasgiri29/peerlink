package com.peerlink.security;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * AES-256-GCM with a random 12-byte nonce per message.
 *
 * Wire format: Base64(nonce || ciphertext || 16-byte GCM tag)
 *   - First 12 bytes: nonce (random per message)
 *   - Remaining bytes: ciphertext + authentication tag
 *
 * GCM gives us both confidentiality AND integrity: if even one byte of
 * the ciphertext is changed in transit, decryption throws AEADBadTagException.
 *
 * Random 12-byte nonces are safe up to ~2^48 messages per key ?
 * far more than any single chat session will ever send.
 */
public final class Encryption {

    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RNG = new SecureRandom();

    private final SecretKey key;

    public Encryption(byte[] rawKey) {
        if (rawKey.length != 32) {
            throw new IllegalArgumentException("AES-256 key must be 32 bytes, got " + rawKey.length);
        }
        this.key = new SecretKeySpec(rawKey, "AES");
    }

    public String encrypt(String plaintext) throws Exception {
        byte[] nonce = new byte[NONCE_BYTES];
        RNG.nextBytes(nonce);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
        byte[] ct = cipher.doFinal(plaintext.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        byte[] out = new byte[NONCE_BYTES + ct.length];
        System.arraycopy(nonce, 0, out, 0, NONCE_BYTES);
        System.arraycopy(ct, 0, out, NONCE_BYTES, ct.length);
        return Base64.getEncoder().encodeToString(out);
    }

    public String decrypt(String base64) throws Exception {
        byte[] in = Base64.getDecoder().decode(base64);
        if (in.length < NONCE_BYTES + 16) {
            throw new IllegalArgumentException("ciphertext too short");
        }
        byte[] nonce = Arrays.copyOfRange(in, 0, NONCE_BYTES);
        byte[] ct = Arrays.copyOfRange(in, NONCE_BYTES, in.length);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
        byte[] pt = cipher.doFinal(ct);
        return new String(pt, java.nio.charset.StandardCharsets.UTF_8);
    }
}
