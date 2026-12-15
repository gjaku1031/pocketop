package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.gjaku1031.pocketop.connectrace.DoorAuth;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** 입력 문 (ADR-0037 결정 2): 토큰을 아는 앱만 붙고, 다른 문에서 쓴 증명은 통하지 않는다 */
class InputDoorTest {
    private interface Joiner { DoorAuth.Refusal join(InputStream in, OutputStream out) throws IOException; }

    /** 상주와 앱을 맞붙인다. [상주가 본 것, 앱이 본 것] (확인됐으면 null, 줄이 끊겼으면 "끊김") */
    private static Object[] meet(String doorToken, Joiner app) throws Exception {
        PipedInputStream doorIn = new PipedInputStream(), appIn = new PipedInputStream();
        PipedOutputStream appOut = new PipedOutputStream(doorIn), doorOut = new PipedOutputStream(appIn);
        CompletableFuture<Object> door = CompletableFuture.supplyAsync(() -> {
            try (doorOut) {
                return InputDoor.admit(doorIn, doorOut, doorToken);
            } catch (IOException e) { return "끊김"; }
        });
        Object seen;
        try (appOut) {
            seen = app.join(appIn, appOut);
        } catch (IOException e) { seen = "끊김"; }
        return new Object[]{door.get(5, TimeUnit.SECONDS), seen};
    }

    @Test void 같은_토큰이면_서로_확인한다() throws Exception {
        String token = DoorAuth.newToken();
        Object[] r = meet(token, (in, out) -> InputDoor.join(in, out, token));
        assertNull(r[0]);
        assertNull(r[1]);
    }

    @Test void 토큰이_다르면_상주가_거절한다() throws Exception {
        Object[] r = meet(DoorAuth.newToken(), (in, out) -> InputDoor.join(in, out, DoorAuth.newToken()));
        assertEquals(DoorAuth.Refusal.TOKEN, r[0]);
        assertNotEquals(null, r[1], "앱도 확인하지 못한다");
    }

    @Test void 클립보드_문의_증명은_입력_문에서_통하지_않는다() throws Exception {
        String token = DoorAuth.newToken();
        // 토큰이 같아도 (앱이 실수로 같은 것을 줬다고 치고) 문의 이름이 증명에 섞여 있다
        Object[] r = meet(token, (in, out) -> DoorAuth.join(in, out, token, InputDoor.HELLO, ""));
        assertEquals(DoorAuth.Refusal.TOKEN, r[0]);
    }

    @Test void 다른_문이_답하면_앱이_멈춘다() throws Exception {
        String token = DoorAuth.newToken();
        Object[] r = meet(token, (in, out) -> DoorAuth.join(in, out, token, "POCKETOPCLIP1", InputDoor.BIND));
        assertEquals(DoorAuth.Refusal.NOT_DOOR, r[1]);
    }
}
