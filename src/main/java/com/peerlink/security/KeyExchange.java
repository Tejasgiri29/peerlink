package com.peerlink.security;

import javax.crypto.KeyAgreement;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Ephemeral ECDH over NIST P-256.
 *
 * Each connection generates a fresh keypair (no reuse across connections ?
 * forward secrecy: compromise of one session's key doesn't expose others).
 *
 * Flow:
 *   1. Both sides send their base64 X.509 public key.
 *   2. Both sides derive the same 32-byte shared secret via ECDH.
 *   3. That secret is the AES-256-GCM key for this connection.
 *   4. Both sides compute the same human-comparable fingerprint from
 *      the two public keys sorted, so no coordination is needed.
 */
public final class KeyExchange {

    private final KeyPair keyPair;
    private byte[] derivedKey;

    public KeyExchange() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        this.keyPair = kpg.generateKeyPair();
    }

    public String publicKeyBase64() {
        return Base64.getEncoder().encodeToString(keyPair.getPublic().getEncoded());
    }

    public void deriveKey(String peerPublicKeyBase64) throws Exception {
        byte[] der = Base64.getDecoder().decode(peerPublicKeyBase64);
        PublicKey peerKey = KeyFactory.getInstance("EC")
                .generatePublic(new X509EncodedKeySpec(der));

        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(keyPair.getPrivate());
        ka.doPhase(peerKey, true);
        this.derivedKey = ka.generateSecret();
    }

    public byte[] derivedKey() {
        if (derivedKey == null) throw new IllegalStateException("deriveKey not called");
        return derivedKey.clone();
    }

    /**
     * 48-bit fingerprint of both public keys (sorted so both sides compute same).
     * Format: "xxxx xxxx xxxx" ? 3 groups of 4 hex chars. Easy to read aloud / compare.
     */
    public String fingerprint(String peerPublicKeyBase64) throws Exception {
        String mine = publicKeyBase64();
        String theirs = peerPublicKeyBase64;
        String a = mine.compareTo(theirs) < 0 ? mine : theirs;
        String b = mine.compareTo(theirs) < 0 ? theirs : mine;

        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(a.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        md.update((byte) 0);
        md.update(b.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        byte[] hash = md.digest();

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            sb.append(String.format("%02x", hash[i]));
            if (i == 1 || i == 3) sb.append(' ');
        }
        return sb.toString(); // e.g. "a3f9 b2c1 7d4e"
    }
}
