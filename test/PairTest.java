package com.yf.clips;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.util.concurrent.*;
import javax.net.ssl.*;

/** Plays the headset's side of pairing. Needs Java 25. "server": wait for the real adb; "self": our own client. */
public class PairTest {
    public static void main(String[] a) throws Exception {
        File f = File.createTempFile("adbkey", ""), g = File.createTempFile("adbkey", ""); f.delete(); g.delete();
        AdbKey server = AdbKey.load(f), client = AdbKey.load(g); f.delete(); g.delete();
        KeyStore ks = KeyStore.getInstance("PKCS12"); ks.load(null, null);
        ks.setKeyEntry("k", server.priv, "x".toCharArray(), new java.security.cert.Certificate[]{server.certificate()});
        KeyManagerFactory km = KeyManagerFactory.getInstance("PKIX"); km.init(ks, "x".toCharArray());
        SSLContext c = SSLContext.getInstance("TLSv1.3");
        c.init(km.getKeyManagers(), new TrustManager[]{new X509TrustManager() {
            public void checkClientTrusted(java.security.cert.X509Certificate[] x, String t) { }
            public void checkServerTrusted(java.security.cert.X509Certificate[] x, String t) { }
            public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
        }}, null);
        SSLServerSocket ss = (SSLServerSocket) c.getServerSocketFactory().createServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
        ss.setNeedClientAuth(true); ss.setSoTimeout(30000);
        System.out.println("PORT " + ss.getLocalPort()); System.out.flush();
        if (a[0].equals("server")) { serve(ss, "123456"); return; }
        for (String code : new String[]{"123456", "654321"}) {
            Future<?> s = CompletableFuture.runAsync(() -> { try { serve(ss, "123456"); } catch (Exception e) { System.out.println("server: " + e); } });
            try { Pairing.pair(ss.getLocalPort(), code, client); System.out.println("client " + code + ": PAIRED"); }
            catch (javax.crypto.AEADBadTagException e) { System.out.println("client " + code + ": WRONGCODE"); }
            s.get();
        }
    }
    static void serve(SSLServerSocket ss, String code) throws Exception {
        try (SSLSocket s = (SSLSocket) ss.accept()) {
            s.setSoTimeout(5000); s.startHandshake();
            Spake2 k = new Spake2(false, Pairing.password(code, s));
            DataInputStream in = new DataInputStream(s.getInputStream());
            Pairing.write(s, 0, k.message);
            k.finish(Pairing.read(in, 0));
            byte[] info = k.decrypt(Pairing.read(in, 1));
            System.out.println("server got type " + info[0] + " key " + new String(info, 1, 12) + "... length " + info.length);
            byte[] mine = new byte[Pairing.INFO]; mine[0] = 1; byte[] id = "adb-test-headset".getBytes(); System.arraycopy(id, 0, mine, 1, id.length);
            Pairing.write(s, 1, k.encrypt(mine));
            Thread.sleep(300);
        }
    }
}
