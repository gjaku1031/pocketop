package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.gjaku1031.pocketop.door.DoorAuth;
import io.github.gjaku1031.pocketop.door.LegacyResident;
import io.github.gjaku1031.pocketop.door.TestDoorKeys;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** 입력 문 (ADR-0037 결정 2, ADR-0074): 앱의 키로 서명한 쪽만 붙고, 다른 문·다른 포트에 한 서명은 통하지 않는다 */
class InputDoorTest {
    private static final int PORT = 40000;

    private interface Joiner { DoorAuth.Refusal join(InputStream in, OutputStream out) throws IOException; }

    /** 상주와 앱을 맞붙인다. [상주가 본 것, 앱이 본 것] (확인됐으면 null, 줄이 끊겼으면 "끊김") */
    private static Object[] meet(TestDoorKeys door, Joiner app) throws Exception {
        PipedInputStream doorIn = new PipedInputStream(), appIn = new PipedInputStream();
        PipedOutputStream appOut = new PipedOutputStream(doorIn), doorOut = new PipedOutputStream(appIn);
        CompletableFuture<Object> d = CompletableFuture.supplyAsync(() -> {
            try (doorOut) {
                return InputDoor.admit(doorIn, doorOut, door.door(), PORT);
            } catch (IOException e) { return "끊김"; }
        });
        Object seen;
        try (appOut) {
            seen = app.join(appIn, appOut);
        } catch (IOException e) { seen = "끊김"; }
        return new Object[]{d.get(5, TimeUnit.SECONDS), seen};
    }

    @Test void 앱의_키로_서명하면_붙는다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        Object[] r = meet(k, (in, out) -> InputDoor.join(in, out, k.app(), PORT));
        assertNull(r[0]);
        assertNull(r[1]);
    }

    @Test void 다른_키면_상주가_거절한다() throws Exception {
        Object[] r = meet(TestDoorKeys.make(), (in, out) -> InputDoor.join(in, out, TestDoorKeys.make().app(), PORT));
        assertEquals(DoorAuth.Refusal.PROOF, r[0]);
        assertNotEquals(null, r[1], "앱도 확인하지 못한다");
    }

    @Test void 클립보드_문에_한_서명은_입력_문에서_통하지_않는다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        // 키가 같아도 문의 이름이 서명한 글에 섞여 있다
        Object[] r = meet(k, (in, out) -> DoorAuth.join(in, out, k.app(), InputDoor.HELLO, "", PORT));
        assertEquals(DoorAuth.Refusal.PROOF, r[0]);
    }

    @Test void 다른_포트로_한_서명은_통하지_않는다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        Object[] r = meet(k, (in, out) -> InputDoor.join(in, out, k.app(), PORT + 1));
        assertEquals(DoorAuth.Refusal.PROOF, r[0]);
    }

    @Test void 서명하지_못하면_아무것도_보내지_않고_멈춘다() throws Exception {
        Object[] r = meet(TestDoorKeys.make(), (in, out) -> InputDoor.join(in, out, new DoorAuth.App(m -> { throw new IOException("키 없음"); }, (m, s) -> true), PORT));
        assertEquals(DoorAuth.Refusal.NO_KEY, r[1]);
        assertEquals("끊김", r[0], "상주는 답을 받지 못하고 줄이 닫힌다");
    }

    @Test void 다른_문이_답하면_앱이_멈춘다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        Object[] r = meet(k, (in, out) -> DoorAuth.join(in, out, k.app(), "POCKETOPCLIP2", InputDoor.BIND, PORT));
        assertEquals(DoorAuth.Refusal.NOT_DOOR, r[1]);
    }

    @Test void 앞_판_입력_상주에게_옛_토큰으로_끝내라고_한다() throws Exception {
        String token = TestDoorKeys.legacyToken();
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<Integer> old = CompletableFuture.supplyAsync(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(3000);
                    if (TestDoorKeys.serveLegacy(c.getInputStream(), c.getOutputStream(), token, InputDoor.LEGACY_HELLO, InputDoor.BIND) != null) return -1;
                    return c.getInputStream().read();
                } catch (IOException e) { return -2; }
            });
            // ShellInput 이 올라온 폰에서 부르는 그대로
            assertEquals(LegacyResident.Outcome.QUIT, LegacyResident.retire(ss.getLocalPort(), token, InputDoor.LEGACY_HELLO, InputDoor.BIND,
                    out -> out.write(InputWire.QUIT)));
            assertEquals((int) InputWire.QUIT, old.get(5, TimeUnit.SECONDS));
        }
    }
}
