package com.yf.clips;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The code check of ADB pairing: BoringSSL's SPAKE2 over edwards25519, then AES-128-GCM.
 * BigInteger is not constant-time; that is fine here, this only talks to localhost with a code that works once.
 */
final class Spake2 {
    private static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19)),
            L = BigInteger.ONE.shiftLeft(252).add(new BigInteger("27742317777372353535851937790883648493")),
            D = BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P),
            TWO_D = D.shiftLeft(1).mod(P);
    private static final BigInteger[] BASE = decode(hex("5866666666666666666666666666666666666666666666666666666666666666")),
            M = decode(hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e")),
            N = decode(hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"));

    private final boolean client;
    private final BigInteger priv, pass;
    private final byte[] passHash;
    final byte[] message;
    private SecretKeySpec key;
    private long sent, received;

    Spake2(boolean client, byte[] password) throws GeneralSecurityException {
        this.client = client;
        byte[] r = new byte[64];
        new SecureRandom().nextBytes(r);
        priv = number(r).mod(L).shiftLeft(3);
        passHash = MessageDigest.getInstance("SHA-512").digest(password);
        // BoringSSL adds multiples of the order until this is divisible by eight.
        BigInteger w = number(passHash).mod(L);
        for (int i = 0; i < 3; i++) if (w.testBit(i)) w = w.add(L.shiftLeft(i));
        pass = w;
        message = encode(add(multiply(BASE, priv), multiply(client ? M : N, pass)));
    }

    void finish(byte[] theirs) throws GeneralSecurityException {
        BigInteger[] mask = multiply(client ? N : M, pass);
        mask[0] = P.subtract(mask[0]);
        mask[3] = P.subtract(mask[3]);
        byte[] shared = encode(multiply(add(decode(theirs), mask), priv));
        MessageDigest h = MessageDigest.getInstance("SHA-512");
        for (byte[] b : new byte[][]{"adb pair client\0".getBytes(), "adb pair server\0".getBytes(),
                client ? message : theirs, client ? theirs : message, shared, passHash}) {
            byte[] n = new byte[8];
            n[0] = (byte) b.length;
            h.update(n);
            h.update(b);
        }
        // HKDF-SHA256 without salt; one block is enough for a 16 byte key.
        byte[] prk = hmac(new byte[32], h.digest());
        ByteArrayOutputStream info = new ByteArrayOutputStream();
        byte[] label = "adb pairing_auth aes-128-gcm key".getBytes();
        info.write(label, 0, label.length);
        info.write(1);
        key = new SecretKeySpec(Arrays.copyOf(hmac(prk, info.toByteArray()), 16), "AES");
    }

    byte[] encrypt(byte[] b) throws GeneralSecurityException { return crypt(Cipher.ENCRYPT_MODE, sent++, b); }

    /** Throws when the code was wrong. */
    byte[] decrypt(byte[] b) throws GeneralSecurityException { return crypt(Cipher.DECRYPT_MODE, received++, b); }

    private byte[] crypt(int mode, long count, byte[] b) throws GeneralSecurityException {
        byte[] nonce = new byte[12];
        for (int i = 0; i < 8; i++) nonce[i] = (byte) (count >> (8 * i));
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, key, new GCMParameterSpec(128, nonce));
        return c.doFinal(b);
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(key, "HmacSHA256"));
        return m.doFinal(data);
    }

    // ---------- edwards25519, points as X, Y, Z, T ----------

    private static BigInteger[] add(BigInteger[] p, BigInteger[] q) {
        BigInteger a = p[1].subtract(p[0]).multiply(q[1].subtract(q[0])).mod(P), b = p[1].add(p[0]).multiply(q[1].add(q[0])).mod(P),
                c = p[3].multiply(TWO_D).mod(P).multiply(q[3]).mod(P), d = p[2].shiftLeft(1).multiply(q[2]).mod(P),
                e = b.subtract(a), f = d.subtract(c), g = d.add(c), h = b.add(a);
        return new BigInteger[]{e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P)};
    }

    private static BigInteger[] multiply(BigInteger[] p, BigInteger n) {
        BigInteger[] r = {BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO};
        for (int i = n.bitLength() - 1; i >= 0; i--) {
            r = add(r, r);
            if (n.testBit(i)) r = add(r, p);
        }
        return r;
    }

    private static byte[] encode(BigInteger[] p) {
        BigInteger z = p[2].modInverse(P), x = p[0].multiply(z).mod(P), y = p[1].multiply(z).mod(P);
        byte[] big = y.toByteArray(), out = new byte[32];
        for (int i = 0; i < 32 && i < big.length; i++) out[i] = big[big.length - 1 - i];
        if (x.testBit(0)) out[31] |= (byte) 0x80;
        return out;
    }

    private static BigInteger[] decode(byte[] b) {
        if (b.length != 32) throw new IllegalArgumentException("Ongeldig antwoord");
        BigInteger y = number(b).clearBit(255), yy = y.multiply(y).mod(P);
        BigInteger xx = yy.subtract(BigInteger.ONE).multiply(D.multiply(yy).add(BigInteger.ONE).modInverse(P)).mod(P);
        BigInteger x = xx.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P);
        if (!x.multiply(x).mod(P).equals(xx)) x = x.multiply(BigInteger.TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)).mod(P);
        if (!x.multiply(x).mod(P).equals(xx)) throw new IllegalArgumentException("Ongeldig antwoord");
        if (x.testBit(0) != b[31] < 0) x = P.subtract(x);
        return new BigInteger[]{x, y, BigInteger.ONE, x.multiply(y).mod(P)};
    }

    /** Little-endian. */
    private static BigInteger number(byte[] b) {
        byte[] big = new byte[b.length];
        for (int i = 0; i < b.length; i++) big[i] = b[b.length - 1 - i];
        return new BigInteger(1, big);
    }

    private static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }
}
