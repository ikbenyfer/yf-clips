package com.yf.clips;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509TrustManager;

/** Just enough of the ADB protocol to run one shell command on this same device. Only ever connects to localhost. */
final class Adb implements Closeable {
    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, STLS = 0x534c5453, OPEN = 0x4e45504f, OKAY = 0x59414b4f,
            CLSE = 0x45534c43, WRTE = 0x45545257;
    private static final int VERSION = 0x01000001, MAX = 256 * 1024, AUTH_PUBLIC_KEY = 3;

    private Socket socket;
    private DataInputStream in;
    private OutputStream out;
    private int cmd, arg0;
    private byte[] data;

    /** With askMs > 0 an unknown key makes the headset show its "allow debugging" question, and this waits for the answer. */
    Adb(int port, AdbKey key, int askMs) throws IOException, GeneralSecurityException {
        socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), port), 1000);
            socket.setSoTimeout(5000);
            streams();
            send(CNXN, VERSION, MAX, "host::\0".getBytes(StandardCharsets.UTF_8));
            receive();
            if (cmd == STLS) {
                send(STLS, 0x01000000, 0, new byte[0]);
                SSLSocket s = (SSLSocket) tls(key).getSocketFactory().createSocket(socket, "localhost", port, true);
                s.setUseClientMode(true);
                s.setEnabledProtocols(new String[]{"TLSv1.3"});
                s.startHandshake();
                socket = s;
                streams();
                receive();
            } else if (cmd == AUTH && askMs > 0) {
                send(AUTH, AUTH_PUBLIC_KEY, 0, key.adbPublic());
                socket.setSoTimeout(askMs);
                receive();
                socket.setSoTimeout(5000);
            }
            if (cmd != CNXN) throw new IOException("ADB weigert de sleutel");
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            socket.close();
            throw e;
        }
    }

    private void streams() throws IOException {
        in = new DataInputStream(socket.getInputStream());
        out = socket.getOutputStream();
    }

    private static SSLContext tls(AdbKey key) throws GeneralSecurityException {
        X509Certificate cert = key.certificate();
        KeyManager km = new X509ExtendedKeyManager() {
            @Override public String chooseClientAlias(String[] t, Principal[] i, Socket s) { return "adb"; }
            @Override public String[] getClientAliases(String t, Principal[] i) { return new String[]{"adb"}; }
            @Override public X509Certificate[] getCertificateChain(String a) { return new X509Certificate[]{cert}; }
            @Override public PrivateKey getPrivateKey(String a) { return key.priv; }
            @Override public String[] getServerAliases(String t, Principal[] i) { return null; }
            @Override public String chooseServerAlias(String t, Principal[] i, Socket s) { return null; }
        };
        // adbd uses a throwaway self-signed certificate; there is nothing to check it against, and this is localhost.
        TrustManager tm = new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] c, String a) { }
            @Override public void checkServerTrusted(X509Certificate[] c, String a) { }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        SSLContext c = SSLContext.getInstance("TLSv1.3");
        c.init(new KeyManager[]{km}, new TrustManager[]{tm}, null);
        return c;
    }

    private void send(int cmd, int a, int b, byte[] d) throws IOException {
        int sum = 0;
        for (byte x : d) sum += x & 0xff;
        ByteBuffer m = ByteBuffer.allocate(24 + d.length).order(ByteOrder.LITTLE_ENDIAN);
        m.putInt(cmd).putInt(a).putInt(b).putInt(d.length).putInt(sum).putInt(~cmd).put(d);
        out.write(m.array());
        out.flush();
    }

    private void receive() throws IOException {
        byte[] h = new byte[24];
        in.readFully(h);
        ByteBuffer m = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        cmd = m.getInt(0);
        arg0 = m.getInt(4);
        int n = m.getInt(12);
        if (m.getInt(20) != ~cmd || n < 0 || n > (1 << 20)) throw new IOException("Dit is geen ADB");
        data = new byte[n];
        in.readFully(data);
    }

    String shell(String command) throws IOException {
        socket.setSoTimeout(15_000);
        send(OPEN, 1, 0, ("shell:" + command + "\0").getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        while (true) {
            receive();
            if (cmd == WRTE) { o.write(data); send(OKAY, 1, arg0, new byte[0]); }
            else if (cmd == CLSE) return o.toString("UTF-8");
        }
    }

    @Override public void close() throws IOException { socket.close(); }

    /** The port of wireless debugging is random and hidden from apps, so look which local ports are open. */
    static List<Integer> openPorts() throws InterruptedException {
        List<Integer> found = Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(8);
        for (int t = 0; t < 8; t++) {
            int first = 30_000 + t;
            pool.execute(() -> {
                for (int p = first; p < 61_000; p += 8) {
                    try (Socket s = new Socket()) {
                        s.connect(new InetSocketAddress("127.0.0.1", p), 200);
                        found.add(p);
                    } catch (IOException ignored) { }
                }
            });
        }
        pool.shutdown();
        pool.awaitTermination(30, TimeUnit.SECONDS);
        return found;
    }
}
