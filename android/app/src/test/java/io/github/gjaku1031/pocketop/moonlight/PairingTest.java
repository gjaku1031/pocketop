package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import com.limelight.binding.crypto.AndroidCryptoProvider;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.nvstream.http.PairingManager.PairState;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/**
 * 페어링이 한 번 안 된 뒤에도 다음 것이 되는지. 진짜 {@link NvHTTP}·{@link PairingManager} 를 이 JVM 안의 가짜 서버에 붙인다.
 * 서버는 페어링을 uniqueid 로 기억하고, 맺다 만 것이 남아 있을 때 하는 일이 종류마다 다르다 ({@link Kind}). 어느 것에도 /unpair 는 없다 (404).
 */
class PairingTest {
    /** 가짜 서버의 종류. 단계마다의 판정은 각 저장소의 src/nvhttp.cpp 를 따른다 */
    enum Kind {
        /** Apollo adc5c5a (Sunshine 도 2026-05 까지 같다): 앞의 기억을 그대로 써서 차례가 틀렸다고 거절하고, 실패하면 지운다 */
        APOLLO,
        /** Sunshine v2026.914: 같은 uniqueid 가 있으면 409. 스스로 지우는 것은 몇 분 뒤다 */
        SUNSHINE_409,
        /** Sunshine c33f3b46 부터: 맺다 만 것은 새 것으로 바꾸지만, PIN 을 기다리던 것이 남아 있으면 여전히 409 */
        SUNSHINE
    }

    private static final String SERVER_INFO = "<root status_code=\"200\"><appversion>7.1.431.-1</appversion></root>";
    @TempDir static File dir;
    private static AndroidCryptoProvider phone, pc;
    private FakePc server;

    private static AndroidCryptoProvider identity(String name) {
        File files = new File(dir, name);
        return new AndroidCryptoProvider(new ContextWrapper((Context) null) {
            @Override public File getFilesDir() { return files; }
        });
    }

    @BeforeAll static void 신원() {
        phone = identity("phone");
        pc = identity("pc");
    }

    @AfterEach void 닫기() throws IOException { if (server != null) server.close(); }

    /** 앱처럼 페어링마다 새로 만든다. uniqueid 는 늘 같다 */
    private NvHTTP http() throws IOException {
        return new NvHTTP(new ComputerDetails.AddressTuple("127.0.0.1", server.http.getLocalPort()), server.https.getLocalPort(), "0123456789abcdef", null, phone);
    }

    private PairState pair(String pin) {
        return assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            PairingManager pm = http().getPairingManager();
            PairState st = pm.pair(SERVER_INFO, pin, null);
            if (st == PairState.PAIRED) assertArrayEquals(pc.getClientCertificate().getEncoded(), pm.getPairedCert().getEncoded());
            return st;
        });
    }

    @ParameterizedTest @EnumSource(Kind.class)
    void 틀린_PIN_이면_그렇다고_답하고_이어서_맞는_PIN_이면_된다(Kind kind) throws Exception {
        server = new FakePc(kind);
        server.typed = "9999";
        assertEquals(PairState.PIN_WRONG, pair("1234"));
        assertTrue(server.sessions.isEmpty(), "남으면 PC 에서 넣는 다음 PIN 이 옛 것에 붙는다");
        server.typed = "5678";
        assertEquals(PairState.PAIRED, pair("5678"));
    }

    @ParameterizedTest @EnumSource(Kind.class)
    void PIN_을_기다리다_그만둬도_다음_것이_된다(Kind kind) throws Exception {
        server = new FakePc(kind);
        server.typed = null;   // 아무도 넣지 않는다
        NvHTTP http = http();
        Thread quit = new Thread(() -> {
            try { server.waiting.await(); } catch (InterruptedException e) { return; }
            http.pocketopCancelAll();
        });
        quit.start();
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            assertThrows(IOException.class, () -> http.getPairingManager().pair(SERVER_INFO, "1234", null));
        });
        quit.join();
        assertEquals(1, server.sessions.size(), "서버는 끊긴 줄 모른다");
        server.typed = "5678";
        assertEquals(PairState.PAIRED, pair("5678"));
    }

    @ParameterizedTest @EnumSource(Kind.class)
    void 맺는_도중에_끊겨도_다음_것이_된다(Kind kind) throws Exception {
        server = new FakePc(kind);
        server.typed = "1234";
        server.hangUpOn = "serverchallengeresp";
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            assertThrows(IOException.class, () -> http().getPairingManager().pair(SERVER_INFO, "1234", null));
        });
        server.hangUpOn = null;
        assertEquals(PairState.PAIRED, pair("1234"));
    }

    // ================= 가짜 서버 =================
    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    private static byte[] cat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    private static byte[] aes(int mode, byte[] key, byte[] data) throws Exception {
        Cipher c = Cipher.getInstance("AES/ECB/NoPadding");
        c.init(mode, new SecretKeySpec(key, "AES"));
        return c.doFinal(data);
    }

    private static byte[] sha256(byte[] data) throws Exception { return MessageDigest.getInstance("SHA-256").digest(data); }

    private static Signature rsa() throws Exception { return Signature.getInstance("SHA256withRSA"); }

    private static final class Session {
        /** 마지막으로 받은 단계: 0 은 PIN 을 기다림, 그 뒤 getservercert·clientchallenge·serverchallengeresp·clientpairingsecret */
        int phase;
        X509Certificate client;
        byte[] salt, key, clientHash;
        final byte[] secret = new byte[16], challenge = new byte[16];
    }

    private static final class FakePc {
        final Kind kind;
        final ServerSocket http, https;
        final Map<String, Session> sessions = new HashMap<>();
        /** PIN 을 기다리는 요청이 왔다 */
        final CountDownLatch waiting = new CountDownLatch(1);
        /** PC 에서 넣는 PIN. null 이면 넣지 않는다 */
        volatile String typed;
        /** 이 요청을 처리하고 답하지 않은 채 끊는다 */
        volatile String hangUpOn;

        FakePc(Kind kind) throws Exception {
            this.kind = kind;
            InetAddress here = InetAddress.getByName("127.0.0.1");
            http = new ServerSocket(0, 50, here);
            char[] pass = new char[0];
            KeyStore ks = KeyStore.getInstance("PKCS12");
            ks.load(null, null);
            ks.setKeyEntry("pc", pc.getClientPrivateKey(), pass, new X509Certificate[]{pc.getClientCertificate()});
            KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            km.init(ks, pass);
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(km.getKeyManagers(), null, null);
            https = tls.getServerSocketFactory().createServerSocket(0, 50, here);
            serve(http);
            serve(https);
        }

        void close() throws IOException { http.close(); https.close(); }

        private void serve(ServerSocket at) {
            Thread t = new Thread(() -> {
                while (!at.isClosed()) {
                    try {
                        Socket s = at.accept();
                        Thread one = new Thread(() -> answer(s), "fake-pc-request");
                        one.setDaemon(true);
                        one.start();
                    } catch (IOException ignored) { }
                }
            }, "fake-pc");
            t.setDaemon(true);
            t.start();
        }

        private void answer(Socket socket) {
            try (Socket s = socket) {
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
                String first = in.readLine();
                if (first == null) return;
                for (String line; (line = in.readLine()) != null && !line.isEmpty(); ) { }
                String[] target = first.split(" ")[1].split("\\?", 2);
                String status = "200 OK", body;
                if (target[0].equals("/pair")) {
                    Map<String, String> args = new HashMap<>();
                    for (String kv : target[1].split("&")) {
                        String[] p = kv.split("=", 2);
                        args.put(p[0], p.length > 1 ? p[1] : "");
                    }
                    body = pair(args);
                    if (body == null) {   // PIN 을 기다린다: 그쪽이 끊을 때까지 답이 없다
                        waiting.countDown();
                        while (in.read() >= 0) { }
                        return;
                    }
                    if (hangUpOn != null && args.containsKey(hangUpOn)) return;
                } else {
                    status = "404 Not Found";
                    body = xml(404, "");
                }
                byte[] b = body.getBytes(StandardCharsets.UTF_8);
                s.getOutputStream().write(cat(String.format(Locale.ROOT, "HTTP/1.1 %s\r\nContent-Length: %d\r\nConnection: close\r\n\r\n", status, b.length)
                        .getBytes(StandardCharsets.ISO_8859_1), b));
                s.getOutputStream().flush();
            } catch (Exception ignored) { }
        }

        private static String xml(int code, String fields) {
            return "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<root status_code=\"" + code + "\">" + fields + "</root>";
        }

        /** 실패한 페어링은 어느 종류든 지운다 (fail_pair) */
        private String fail(String id) {
            sessions.remove(id);
            return xml(400, "<paired>0</paired>");
        }

        /** 답. PIN 을 기다려야 하면 null */
        private synchronized String pair(Map<String, String> args) throws Exception {
            String id = args.get("uniqueid"), phrase = args.get("phrase");
            if ("pairchallenge".equals(phrase)) return xml(200, "<paired>1</paired>");
            if ("getservercert".equals(phrase)) {
                Session was = sessions.get(id);
                if (was != null && kind != Kind.APOLLO) {
                    if (kind == Kind.SUNSHINE_409 || was.phase == 0) return xml(409, "<paired>0</paired>");
                    sessions.remove(id);
                }
                Session s = sessions.computeIfAbsent(id, k -> new Session());
                s.salt = HEX.parseHex(args.get("salt"));
                if (s.client == null) {
                    s.client = (X509Certificate) CertificateFactory.getInstance("X.509")
                            .generateCertificate(new ByteArrayInputStream(HEX.parseHex(args.get("clientcert"))));
                }
                String pin = typed;
                if (pin == null) return null;
                if (s.phase != 0) return fail(id);
                s.phase = 1;
                s.key = Arrays.copyOf(sha256(cat(s.salt, pin.getBytes(StandardCharsets.UTF_8))), 16);
                return xml(200, "<paired>1</paired><plaincert>" + HEX.formatHex(pc.getPemEncodedClientCertificate()) + "</plaincert>");
            }
            Session s = sessions.get(id);
            if (s == null) return xml(400, "");
            if (args.containsKey("clientchallenge")) {
                if (s.phase != 1) return fail(id);
                s.phase = 2;
                byte[] theirs = aes(Cipher.DECRYPT_MODE, s.key, HEX.parseHex(args.get("clientchallenge")));
                byte[] hash = sha256(cat(theirs, pc.getClientCertificate().getSignature(), s.secret));
                return xml(200, "<paired>1</paired><challengeresponse>" + HEX.formatHex(aes(Cipher.ENCRYPT_MODE, s.key, cat(hash, s.challenge))) + "</challengeresponse>");
            }
            if (args.containsKey("serverchallengeresp")) {
                if (s.phase != 2) return fail(id);
                s.phase = 3;
                s.clientHash = aes(Cipher.DECRYPT_MODE, s.key, HEX.parseHex(args.get("serverchallengeresp")));
                Signature sign = rsa();
                sign.initSign(pc.getClientPrivateKey());
                sign.update(s.secret);
                return xml(200, "<paired>1</paired><pairingsecret>" + HEX.formatHex(cat(s.secret, sign.sign())) + "</pairingsecret>");
            }
            if (args.containsKey("clientpairingsecret")) {
                if (s.phase != 3) return fail(id);
                byte[] got = HEX.parseHex(args.get("clientpairingsecret"));
                if (got.length <= 16) return fail(id);
                byte[] secret = Arrays.copyOf(got, 16);
                Signature check = rsa();
                check.initVerify(s.client);
                check.update(secret);
                boolean ok = Arrays.equals(s.clientHash, sha256(cat(s.challenge, s.client.getSignature(), secret)))
                        && check.verify(got, 16, got.length - 16);
                sessions.remove(id);
                return xml(200, "<paired>" + (ok ? 1 : 0) + "</paired>");
            }
            return xml(404, "");
        }
    }
}
