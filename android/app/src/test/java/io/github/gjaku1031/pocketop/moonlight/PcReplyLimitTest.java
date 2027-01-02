package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import com.limelight.binding.crypto.AndroidCryptoProvider;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.HostHttpResponseException;
import com.limelight.nvstream.http.NvHTTP;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/** PC 가 보낸 답을 믿지 않는지: 다른 주소로 가라는 답을 따라가지 않고, 너무 큰 답은 다 담지 않는다. 진짜 {@link NvHTTP} 를 이 JVM 안의 서버에 붙인다 */
class PcReplyLimitTest {
    private static final int KIB = 1024, MIB = 1024 * KIB;
    private static final String HEAD = "<root status_code=\"200\"><appversion>7.1.431.-1</appversion><pad>", TAIL = "</pad></root>";

    @TempDir static File dir;
    private static AndroidCryptoProvider phone, pc;
    /** 답을 쓰는 쪽. 요청을 읽은 뒤 불린다 */
    private interface Reply { void to(OutputStream out) throws IOException; }

    private ServerSocket http, https, elsewhere;
    private volatile Reply reply;
    private final AtomicInteger strayed = new AtomicInteger();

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

    @BeforeEach void 열기() throws Exception {
        InetAddress here = InetAddress.getByName("127.0.0.1");
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        ks.setKeyEntry("pc", pc.getClientPrivateKey(), new char[0], new X509Certificate[]{pc.getClientCertificate()});
        KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(ks, new char[0]);
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(km.getKeyManagers(), null, null);
        http = new ServerSocket(0, 50, here);
        https = tls.getServerSocketFactory().createServerSocket(0, 50, here);
        elsewhere = new ServerSocket(0, 50, here);
        serve(http, out -> reply.to(out));
        serve(https, out -> reply.to(out));
        serve(elsewhere, out -> { strayed.incrementAndGet(); whole(HEAD + TAIL).to(out); });
    }

    @AfterEach void 닫기() throws IOException { http.close(); https.close(); elsewhere.close(); }

    private static void serve(ServerSocket at, Reply reply) {
        Thread t = new Thread(() -> {
            while (!at.isClosed()) {
                try (Socket s = at.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
                    for (String line; (line = in.readLine()) != null && !line.isEmpty(); ) { }
                    reply.to(s.getOutputStream());
                    s.getOutputStream().flush();
                } catch (IOException ignored) { }   // 폰이 읽다 끊은 것도 여기로 온다
            }
        }, "fake-pc");
        t.setDaemon(true);
        t.start();
    }

    private static void head(OutputStream out, String status, String... more) throws IOException {
        out.write(("HTTP/1.1 " + status + "\r\nConnection: close\r\n" + String.join("", more) + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
    }

    /** 길이를 알리고 다 보내는 보통 답 */
    private static Reply whole(String body) {
        return out -> {
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            head(out, "200 OK", "Content-Length: " + b.length + "\r\n");
            out.write(b);
        };
    }

    /** 길이를 알리지 않고 그쪽이 끊을 때까지 보내는 답 */
    private static Reply endless() {
        return out -> {
            head(out, "200 OK");
            byte[] b = new byte[64 * KIB];
            Arrays.fill(b, (byte) 'a');
            while (true) out.write(b);
        };
    }

    /** {@link #HEAD}·{@link #TAIL} 을 더해 꼭 이 바이트가 되는 답 */
    private static String sized(int bytes) { return HEAD + "a".repeat(bytes - HEAD.length() - TAIL.length()) + TAIL; }

    private NvHTTP nv(X509Certificate paired) throws IOException {
        return new NvHTTP(new ComputerDetails.AddressTuple("127.0.0.1", http.getLocalPort()), https.getLocalPort(), "0123456789abcdef", paired, phone);
    }

    /** 페어링하기 전: serverinfo 를 HTTP 로 묻는다 */
    private String serverInfo() throws Exception {
        return assertTimeoutPreemptively(Duration.ofSeconds(20), () -> nv(null).getServerInfo(true));
    }

    @ParameterizedTest @ValueSource(strings = {"301 Moved Permanently", "302 Found", "307 Temporary Redirect", "308 Permanent Redirect"})
    void 다른_주소로_가라는_답을_따라가지_않는다(String status) throws Exception {
        reply = out -> head(out, status, "Location: http://127.0.0.1:" + elsewhere.getLocalPort() + "/serverinfo\r\n", "Content-Length: 0\r\n");
        int code = Integer.parseInt(status.substring(0, 3));
        assertEquals(code, assertThrows(HostHttpResponseException.class, this::serverInfo).getErrorCode());
        // 페어링한 뒤의 HTTPS 도 같다 (HTTPS 에서 HTTP 로 넘기는 것은 OkHttp 의 다른 설정이 막는다)
        NvHTTP paired = nv(pc.getClientCertificate());
        assertEquals(code, assertThrows(HostHttpResponseException.class, paired::getAppList).getErrorCode());
        assertEquals(0, strayed.get());
    }

    @Test void 소켓_공장을_바꿔도_따라가지_않는다() throws Exception {
        reply = out -> head(out, "302 Found", "Location: http://127.0.0.1:" + elsewhere.getLocalPort() + "/serverinfo\r\n", "Content-Length: 0\r\n");
        NvHTTP bound = nv(null);
        bound.pocketopSetSocketFactory(javax.net.SocketFactory.getDefault());
        assertThrows(HostHttpResponseException.class, () -> bound.getServerInfo(true));
        assertEquals(0, strayed.get());
    }

    @Test void serverinfo_는_256_KiB_까지만_받는다() throws Exception {
        String most = sized(256 * KIB);
        reply = whole(most);
        assertEquals(most, serverInfo());
        reply = whole(sized(256 * KIB + 1));
        assertThrows(IOException.class, this::serverInfo);
    }

    @Test void 알린_길이가_크면_읽지_않는다() {
        reply = out -> head(out, "200 OK", "Content-Length: " + 8L * 1024 * MIB + "\r\n");   // 몸은 오지 않는다
        assertTrue(assertThrows(IOException.class, this::serverInfo).getMessage().contains("too large"));
    }

    @Test void 끝나지_않는_답은_읽다가_멈춘다() throws Exception {
        reply = endless();
        assertThrows(IOException.class, this::serverInfo);
        NvHTTP paired = nv(pc.getClientCertificate());
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            assertThrows(IOException.class, paired::getAppList);
            assertThrows(IOException.class, paired::getClipboard);
        });
    }

    /** 로그가 까닭을 말할 수 있게 다른 실패와 갈리고, 그 글에 클립보드의 내용이 섞이지 않는다 */
    @Test void 큰_클립보드는_크기_때문이라고_말한다() throws Exception {
        NvHTTP paired = nv(pc.getClientCertificate());
        Reply told = out -> head(out, "200 OK", "Content-Length: " + (16L * MIB + 1) + "\r\n"), untold = endless();
        for (Reply r : new Reply[]{told, untold}) {
            reply = r;
            NvHTTP.ReplyTooLargeException e = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> assertThrows(NvHTTP.ReplyTooLargeException.class, paired::getClipboard));
            assertEquals(16 * MIB, e.maxBytes);
            assertTrue(e.getMessage().matches("HTTP response body (too large: \\d+|exceeded maximum size)"), e.getMessage());
        }
    }

    @Test void 보통_답은_그대로_읽는다() throws Exception {
        NvHTTP paired = nv(pc.getClientCertificate());
        StringBuilder apps = new StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<root status_code=\"200\">");
        for (int i = 1; i <= 5000; i++) apps.append("<App><IsHdrSupported>0</IsHdrSupported><AppTitle>바탕 화면 ").append(i).append("</AppTitle><ID>").append(i).append("</ID></App>");
        String list = apps.append("</root>").toString();
        assertTrue(list.length() > 256 * KIB, "앱 목록은 serverinfo 의 상한에 걸리지 않는다");
        reply = whole(list);
        assertEquals(5000, paired.getAppList().size());
        assertEquals("바탕 화면 5000", paired.getAppList().getLast().getAppName());
        reply = whole("복사한 글 ✓");
        assertEquals("복사한 글 ✓", paired.getClipboard());
    }
}
