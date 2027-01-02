package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import com.limelight.binding.crypto.AndroidCryptoProvider;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.HostHttpResponseException;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.xmlpull.v1.XmlPullParserException;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/** PC 의 답이 깨졌거나 일부러 꼬아 놓은 것이어도 앱이 죽지 않고 {@code BAD_REPLY} 로 끝나는지, Apollo 가 진짜 보내는 꼴은 그대로 읽는지 */
class PcReplyShapeTest {
    /** Apollo 의 serverinfo (src/nvhttp.cpp 가 넣는 칸들) */
    private static final String INFO = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<root status_code=\"200\"><hostname>pc</hostname><appversion>7.1.431.-1</appversion>"
            + "<uniqueid>0123</uniqueid><HttpsPort>47984</HttpsPort><ExternalPort>47989</ExternalPort>"
            + "<MaxLumaPixelsHEVC>1869449984</MaxLumaPixelsHEVC><mac>00:00:00:00:00:00</mac><ServerCommand>one</ServerCommand><ServerCommand>two</ServerCommand>"
            + "<Permission>119734271</Permission><VirtualDisplayCapable>true</VirtualDisplayCapable><VirtualDisplayDriverReady>true</VirtualDisplayDriverReady>"
            + "<LocalIP>192.0.2.7</LocalIP><ServerCodecModeSupport>259</ServerCodecModeSupport><PairStatus>1</PairStatus>"
            + "<currentgame>7</currentgame><currentgameuuid>U-7</currentgameuuid><state>SUNSHINE_SERVER_BUSY</state></root>";

    @TempDir static File dir;
    private static AndroidCryptoProvider phone;

    @BeforeAll static void 신원() {
        phone = new AndroidCryptoProvider(new ContextWrapper((Context) null) {
            @Override public File getFilesDir() { return dir; }
        });
    }

    private static NvHTTP nv(int port) throws IOException {
        return new NvHTTP(new ComputerDetails.AddressTuple("127.0.0.1", port), 47984, "0123456789abcdef", null, phone);
    }

    private static ComputerDetails read(String info) throws Exception { return nv(47989).getComputerDetails(info); }

    private static List<NvApp> apps(String inside) throws Exception {
        return NvHTTP.getAppListByReader(new StringReader("<root status_code=\"200\">" + inside + "</root>"));
    }

    private static void refused(org.junit.jupiter.api.function.Executable read) {
        assertEquals(StreamFailure.Reason.BAD_REPLY, StreamFailure.reason(assertThrows(XmlPullParserException.class, read)));
    }

    @Test void Apollo_의_serverinfo_를_그대로_읽는다() throws Exception {
        ComputerDetails d = read(INFO);
        assertEquals("pc", d.name);
        assertEquals(47984, d.httpsPort);
        assertEquals(119734271, d.permission);
        assertTrue(d.vDisplaySupported && d.vDisplayDriverReady);
        assertEquals(List.of("one", "two"), d.serverCommands);
        assertEquals(PairingManager.PairState.PAIRED, d.pairState);
        assertEquals(7, d.runningGameId);
        assertEquals("U-7", d.runningGameUUID);
        assertEquals("192.0.2.7", d.localAddress.address);
        assertEquals(259, nv(47989).getServerCodecModeSupport(INFO));
    }

    @ParameterizedTest @ValueSource(strings = {
            "", "<root status_code=\"200\">", "<html><body>no</body></html>", "<root><appversion>7</appversion></root>",
            "<root status_code=\"x\"/>", "<root status_code=\"200\"></roo>"})
    void 깨진_답은_거절한다(String reply) { refused(() -> read(reply)); }

    @Test void 끝없이_겹친_답은_거절한다() {
        refused(() -> read("<root status_code=\"200\">" + "<a>".repeat(5000) + "</a>".repeat(5000) + "</root>"));
    }

    @ParameterizedTest @ValueSource(strings = {
            "HttpsPort>47984<HttpsPort>x", "HttpsPort>47984<HttpsPort>70000", "ExternalPort>47989<ExternalPort>-1",
            "PairStatus>1<PairStatus>yes", "currentgame>7<currentgame>many"})
    void 수여야_하는_칸에_다른_것이_오면_거절한다(String change) {
        int cut = change.indexOf('<');
        String bad = INFO.replace("<" + change.substring(0, cut) + "<", change.substring(cut) + "<");
        assertFalse(INFO.equals(bad));
        refused(() -> read(bad));
    }

    @Test void PC_의_거절은_그_코드로_남는다() {
        HostHttpResponseException e = assertThrows(HostHttpResponseException.class,
                () -> read("<root status_code=\"401\" status_message=\"The client is not authorized\"/>"));
        assertEquals(401, e.getErrorCode());
    }

    @ParameterizedTest @ValueSource(strings = {"example.com", "127.0.0.1", "0.0.0.0", "255.255.255.255", "192.0.2.7.1", "::1", "2001:db8::7%wlan0"})
    void 쓸_수_없는_주소는_버린다(String address) throws Exception {
        assertNull(read(INFO.replace("192.0.2.7", address)).localAddress);
    }

    @Test void IPv6_주소도_읽는다() throws Exception {
        assertEquals(InetAddress.getByName("2001:db8::7"), InetAddress.getByName(read(INFO.replace("192.0.2.7", "2001:db8::7")).localAddress.address));
    }

    @Test void Apollo_의_앱_목록을_그대로_읽는다() throws Exception {
        List<NvApp> list = apps("\n<App><IsHdrSupported>1</IsHdrSupported><AppTitle>A &amp; B</AppTitle><UUID>U-1</UUID><IDX>3</IDX><ID>11</ID></App>\n"
                + "<App><IsHdrSupported>0</IsHdrSupported><AppTitle>Permission Denied</AppTitle><UUID/><IDX>0</IDX><ID>114514</ID></App>"
                + "<App><AppTitle></AppTitle><ID>5</ID></App>");
        assertEquals(3, list.size());
        NvApp a = list.get(0);
        assertEquals("A & B", a.getAppName());
        assertEquals("U-1", a.getAppUUID());
        assertEquals(3, a.getAppIndex());
        assertEquals(11, a.getAppId());
        assertTrue(a.isHdrSupported());
        assertEquals("", list.get(1).getAppUUID());
        assertEquals("", list.get(2).getAppName(), "이름을 비워 둔 앱이 목록을 막지 않는다");
    }

    @ParameterizedTest @ValueSource(strings = {"<App><AppTitle>a</AppTitle></App>", "<App><AppTitle>a</AppTitle><ID>x</ID></App>",
            "<App><ID>1</ID><App><ID>2</ID></App></App>", "<App><ID>1</ID><IDX>x</IDX></App>"})
    void 깨진_앱_목록은_거절한다(String inside) { refused(() -> apps(inside)); }

    /** 읽기 시간 제한(7초)은 한 글자마다 다시 재므로, 조금씩 보내는 답은 요청 전체의 시간(3+7초)으로만 끊긴다 */
    @Test void 조금씩_끝없이_보내는_답에_붙들리지_않는다() throws Exception {
        try (ServerSocket slow = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            Thread t = new Thread(() -> {
                try (Socket s = slow.accept()) {
                    OutputStream out = s.getOutputStream();
                    out.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    while (true) {
                        out.write('a');
                        out.flush();
                        Thread.sleep(200);
                    }
                } catch (IOException | InterruptedException ignored) { }   // 폰이 끊었다
            }, "slow-pc");
            t.setDaemon(true);
            t.start();
            NvHTTP http = nv(slow.getLocalPort());
            assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
                Exception e = assertThrows(InterruptedIOException.class, () -> http.getServerInfo(false));
                assertEquals(StreamFailure.Reason.TIMEOUT, StreamFailure.reason(e));
            });
        }
    }
}
