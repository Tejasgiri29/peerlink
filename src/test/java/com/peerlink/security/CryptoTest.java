package com.peerlink.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CryptoTest {

    @Test
    void ecdhDerivesSameKeyOnBothSides() throws Exception {
        KeyExchange a = new KeyExchange();
        KeyExchange b = new KeyExchange();
        a.deriveKey(b.publicKeyBase64());
        b.deriveKey(a.publicKeyBase64());
        assertArrayEquals(a.derivedKey(), b.derivedKey());
    }

    @Test
    void fingerprintMatchesOnBothSides() throws Exception {
        KeyExchange a = new KeyExchange();
        KeyExchange b = new KeyExchange();
        assertEquals(a.fingerprint(b.publicKeyBase64()),
                     b.fingerprint(a.publicKeyBase64()));
    }

    @Test
    void differentPairsProduceDifferentFingerprints() throws Exception {
        KeyExchange a1 = new KeyExchange();
        KeyExchange b1 = new KeyExchange();
        KeyExchange a2 = new KeyExchange();
        KeyExchange b2 = new KeyExchange();

        String fp1 = a1.fingerprint(b1.publicKeyBase64());
        String fp2 = a2.fingerprint(b2.publicKeyBase64());
        assertNotEquals(fp1, fp2);
    }

    @Test
    void encryptDecryptRoundtrip() throws Exception {
        Encryption e = new Encryption(new byte[32]);
        assertEquals("hello, world", e.decrypt(e.encrypt("hello, world")));
    }

    @Test
    void eachEncryptionIsDifferent() throws Exception {
        Encryption e = new Encryption(new byte[32]);
        String ct1 = e.encrypt("same message");
        String ct2 = e.encrypt("same message");
        assertNotEquals(ct1, ct2); // different nonces ? different ciphertext
    }

    @Test
    void tamperedCiphertextFailsToDecrypt() throws Exception {
        Encryption e = new Encryption(new byte[32]);
        String ct = e.encrypt("secret");
        byte[] raw = java.util.Base64.getDecoder().decode(ct);
        raw[raw.length - 1] ^= 0x01;
        String tampered = java.util.Base64.getEncoder().encodeToString(raw);
        assertThrows(Exception.class, () -> e.decrypt(tampered));
    }

    @Test
    void differentKeysDoNotDecrypt() throws Exception {
        byte[] k1 = new byte[32]; k1[0] = 1;
        byte[] k2 = new byte[32]; k2[0] = 2;
        Encryption e1 = new Encryption(k1);
        Encryption e2 = new Encryption(k2);
        String ct = e1.encrypt("hi");
        assertThrows(Exception.class, () -> e2.decrypt(ct));
    }

    @Test
    void bothSidesSeeSameFingerprintAfterEcdh() throws Exception {
        KeyExchange a = new KeyExchange();
        KeyExchange b = new KeyExchange();
        a.deriveKey(b.publicKeyBase64());
        b.deriveKey(a.publicKeyBase64());
        String fpFromA = a.fingerprint(b.publicKeyBase64());
        String fpFromB = b.fingerprint(a.publicKeyBase64());
        assertEquals(fpFromA, fpFromB);
        assertTrue(fpFromA.matches("[0-9a-f]{4} [0-9a-f]{4} [0-9a-f]{4}"));
    }}

