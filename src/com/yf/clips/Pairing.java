package com.yf.clips;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.List;

import javax.crypto.AEADBadTagException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;

/**
 * "Pair with code" of wireless debugging, on this same headset.
 * The TLS key export it needs is closed to normal apps, but not to a plain app_process, so SelfStart runs main() in one.
 */
final class Pairing {
    static final int INFO = 8192;

    /** Argument: the key file. The code comes through stdin, so other programs cannot see it. */
    public static void main(String[] a) {
        String result = "NOTFOUND";
        try {
            String code = new BufferedReader(new InputStreamReader(System.in)).readLine();
            AdbKey key = AdbKey.load(new File(a[0]));
            List<Integer> ports = Adb.openPorts();
            for (int port : ports) {
                try { pair(port, code, key); result = "PAIRED"; break; }
                catch (AEADBadTagException e) { result = "WRONGCODE"; break; }
                catch (Exception e) { System.out.println("port " + port + ": " + e); }
            }
        } catch (Throwable e) { result = "FAILED " + e; }
        System.out.println(result);
        System.exit(0);
    }

    static void pair(int port, String code, AdbKey key) throws IOException, GeneralSecurityException, ReflectiveOperationException {
        try (Socket raw = new Socket()) {
            raw.connect(new InetSocketAddress("127.0.0.1", port), 1000);
            raw.setSoTimeout(4000);
            SSLSocket s = (SSLSocket) Adb.tls(key).getSocketFactory().createSocket(raw, "localhost", port, true);
            s.setUseClientMode(true);
            s.setEnabledProtocols(new String[]{"TLSv1.3"});
            s.startHandshake();
            Spake2 k = new Spake2(true, password(code, s));
            write(s, 0, k.message);
            DataInputStream in = new DataInputStream(s.getInputStream());
            k.finish(read(in, 0));
            byte[] info = new byte[INFO], pub = key.adbPublic();
            System.arraycopy(pub, 0, info, 1, pub.length);
            write(s, 1, k.encrypt(info));
            byte[] answer;
            // With a wrong code the headset hangs up instead of answering.
            try { answer = read(in, 1); } catch (IOException e) { throw new AEADBadTagException("no answer: " + e); }
            k.decrypt(answer);
        }
    }

    static byte[] password(String code, SSLSocket s) throws ReflectiveOperationException {
        byte[] c = code.getBytes(), m = export(s), out = Arrays.copyOf(c, c.length + m.length);
        System.arraycopy(m, 0, out, c.length, m.length);
        return out;
    }

    private static byte[] export(SSLSocket s) throws ReflectiveOperationException {
        String label = "adb-label\0";
        try {
            return (byte[]) Class.forName("com.android.org.conscrypt.Conscrypt")
                    .getMethod("exportKeyingMaterial", SSLSocket.class, String.class, byte[].class, int.class).invoke(null, s, label, null, 64);
        } catch (ClassNotFoundException e) {
            // Only for the test on a PC, with Java 25.
            SSLSession q = s.getSession();
            return (byte[]) Class.forName("javax.net.ssl.ExtendedSSLSession")
                    .getMethod("exportKeyingMaterialData", String.class, byte[].class, int.class).invoke(q, label, null, 64);
        }
    }

    static void write(SSLSocket s, int type, byte[] b) throws IOException {
        s.getOutputStream().write(ByteBuffer.allocate(6 + b.length).put((byte) 1).put((byte) type).putInt(b.length).put(b).array());
        s.getOutputStream().flush();
    }

    static byte[] read(DataInputStream in, int type) throws IOException {
        int version = in.readByte(), t = in.readByte(), n = in.readInt();
        if (version != 1 || t != type || n < 1 || n > 2 * INFO) throw new IOException("Dit is geen koppelpoort");
        byte[] b = new byte[n];
        in.readFully(b);
        return b;
    }
}
