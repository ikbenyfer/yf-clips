package com.yf.clips;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

/** The app's own ADB key. The file lives in the app's private storage, where other apps cannot read it. */
final class AdbKey {
    final PrivateKey priv;
    final RSAPublicKey pub;

    private AdbKey(PrivateKey priv, PublicKey pub) { this.priv = priv; this.pub = (RSAPublicKey) pub; }

    static AdbKey load(File f) throws IOException, GeneralSecurityException {
        KeyFactory kf = KeyFactory.getInstance("RSA");
        if (!f.exists()) {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            KeyPair p = g.generateKeyPair();
            Files.write(f.toPath(), p.getPrivate().getEncoded());
            return new AdbKey(p.getPrivate(), p.getPublic());
        }
        RSAPrivateCrtKey k = (RSAPrivateCrtKey) kf.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(f.toPath())));
        return new AdbKey(k, kf.generatePublic(new RSAPublicKeySpec(k.getModulus(), k.getPublicExponent())));
    }

    /** Android's own public key layout: word count, -1/n mod 2^32, n, 2^4096 mod n, exponent; all little-endian. */
    byte[] adbPublic() {
        BigInteger n = pub.getModulus(), word = BigInteger.ONE.shiftLeft(32);
        ByteBuffer b = ByteBuffer.allocate(4 + 4 + 256 + 256 + 4).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(64).putInt(n.modInverse(word).negate().intValue());
        b.put(little(n)).put(little(BigInteger.ONE.shiftLeft(4096).mod(n))).putInt(pub.getPublicExponent().intValue());
        return (Base64.getEncoder().encodeToString(b.array()) + " yfclips@quest\0").getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] little(BigInteger v) {
        byte[] big = v.toByteArray(), out = new byte[256];
        for (int i = 0; i < out.length && i < big.length; i++) out[i] = big[big.length - 1 - i];
        return out;
    }

    /** ADB's TLS wants a certificate, but only looks at the public key in it; so a minimal self-signed one will do. */
    X509Certificate certificate() throws GeneralSecurityException {
        byte[] alg = der(0x30, der(0x06, new byte[]{0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 1, 1, 11}), der(0x05));
        byte[] name = der(0x30, der(0x31, der(0x30, der(0x06, new byte[]{0x55, 4, 3}), der(0x0c, "YF Clips".getBytes(StandardCharsets.UTF_8)))));
        byte[] valid = der(0x30, der(0x17, "200101000000Z".getBytes(StandardCharsets.US_ASCII)), der(0x17, "491231235959Z".getBytes(StandardCharsets.US_ASCII)));
        byte[] tbs = der(0x30, der(0xa0, der(0x02, new byte[]{2})), der(0x02, new byte[]{1}), alg, name, valid, name, pub.getEncoded());
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(priv);
        s.update(tbs);
        byte[] cert = der(0x30, tbs, alg, der(0x03, new byte[]{0}, s.sign()));
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(cert));
    }

    private static byte[] der(int tag, byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(tag);
        if (n < 128) o.write(n);
        else if (n < 256) { o.write(0x81); o.write(n); }
        else { o.write(0x82); o.write(n >> 8); o.write(n); }
        for (byte[] p : parts) o.write(p, 0, p.length);
        return o.toByteArray();
    }
}
