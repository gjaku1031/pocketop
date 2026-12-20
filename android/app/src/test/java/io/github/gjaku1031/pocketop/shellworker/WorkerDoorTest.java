package io.github.gjaku1031.pocketop.shellworker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.connectrace.DoorAuth;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/** 일꾼 상주의 문: 토큰을 아는 앱만, 정해 둔 일만, 횟수 안에서 */
class WorkerDoorTest {
    private final List<WorkerRequest> done = new ArrayList<>();
    private final WorkerDoor.Jobs jobs = r -> { done.add(r); return new WorkerDoor.Done(0, "결과 " + r.line()); };
    private final WorkerLimits limits = new WorkerLimits();

    /** 루프백에서 상주 한 연결과 앱 한 부탁을 맞붙인다. [앱이 받은 답, 상주 쪽 로그] */
    private Object[] exchange(String serverToken, String clientToken, WorkerRequest r) throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> server = CompletableFuture.supplyAsync(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(3000);
                    return WorkerDoor.serve(c.getInputStream(), c.getOutputStream(), serverToken, jobs, limits, 0, () -> { });
                } catch (IOException e) { return "IOException " + e.getMessage(); }
            });
            WorkerDoor.Reply reply = WorkerDoor.call(ss.getLocalPort(), clientToken, r);
            return new Object[]{reply, server.get(5, TimeUnit.SECONDS)};
        }
    }

    @Test void 토큰이_맞으면_일을_하고_출력을_돌려준다() throws Exception {
        String t = DoorAuth.newToken();
        Object[] r = exchange(t, t, WorkerRequest.force(7));
        WorkerDoor.Reply reply = (WorkerDoor.Reply) r[0];
        assertTrue(reply.ok(), reply.toString());
        assertEquals("결과 force 7", reply.out());
        assertEquals(List.of(WorkerRequest.force(7)), done);
    }

    @Test void 토큰을_모르면_닿지_않은_것으로_보고_일도_하지_않는다() throws Exception {
        Object[] r = exchange(DoorAuth.newToken(), DoorAuth.newToken(), WorkerRequest.of(WorkerVerb.TRIM));
        assertFalse(((WorkerDoor.Reply) r[0]).reached(), "부른 쪽은 셸 길로 간다");
        assertEquals("거절: 토큰이 맞지 않음", r[1]);
        assertEquals(List.of(), done);
    }

    @Test void 횟수를_넘으면_하지_않고_limit() throws Exception {
        String t = DoorAuth.newToken();
        assertTrue(((WorkerDoor.Reply) exchange(t, t, WorkerRequest.of(WorkerVerb.TRIM))[0]).ok());
        WorkerDoor.Reply second = (WorkerDoor.Reply) exchange(t, t, WorkerRequest.of(WorkerVerb.TRIM))[0];
        assertTrue(second.limited(), second.toString());
        assertTrue(second.reached(), "닿았다: 셸로 다시 하지 않는다");
        assertEquals(1, done.size());
    }

    @Test void 모르는_부탁은_거절() throws Exception {
        String t = DoorAuth.newToken();
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> server = CompletableFuture.supplyAsync(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(3000);
                    return WorkerDoor.serve(c.getInputStream(), c.getOutputStream(), t, jobs, limits, 0, () -> { });
                } catch (IOException e) { return "IOException " + e.getMessage(); }
            });
            try (Socket c = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort())) {
                c.setSoTimeout(3000);
                assertEquals(null, DoorAuth.join(c.getInputStream(), c.getOutputStream(), t, WorkerDoor.HELLO, WorkerDoor.BIND));
                DoorAuth.writeLine(c.getOutputStream(), "sh -c reboot");
                assertEquals("err bad", DoorAuth.readLine(c.getInputStream()));
            }
            assertEquals("거절: 모르는 부탁", server.get(5, TimeUnit.SECONDS));
        }
        assertEquals(List.of(), done);
    }

    @Test void 다른_문의_증명으로는_들어오지_못한다() throws Exception {
        // 클립보드 문(이름 "")의 증명 줄은 일꾼 문(이름 "worker")에서 맞지 않는다
        String t = DoorAuth.newToken();
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> server = CompletableFuture.supplyAsync(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(3000);
                    return WorkerDoor.serve(c.getInputStream(), c.getOutputStream(), t, jobs, limits, 0, () -> { });
                } catch (IOException e) { return "IOException " + e.getMessage(); }
            });
            try (Socket c = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort())) {
                c.setSoTimeout(3000);
                DoorAuth.join(c.getInputStream(), c.getOutputStream(), t, WorkerDoor.HELLO, "");
            } catch (IOException e) {
                // 상주가 끊었다
            }
            assertEquals("거절: 토큰이 맞지 않음", server.get(5, TimeUnit.SECONDS));
        }
    }

    @Test void 상주가_없으면_닿지_않음() throws Exception {
        assertFalse(WorkerDoor.call(-1, "t", WorkerRequest.of(WorkerVerb.WHO)).reached(), "포트 파일 없음");
        int closed;
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { closed = ss.getLocalPort(); }
        assertFalse(WorkerDoor.call(closed, "t", WorkerRequest.of(WorkerVerb.WHO)).reached(), "죽어 아무도 듣지 않음");
    }

    @Test void 지금_APK_의_상주인지() {
        assertTrue(ShellWorker.current(new WorkerDoor.Reply(true, 0, "/a/base.apk", null), "/a/base.apk"));
        assertFalse(ShellWorker.current(new WorkerDoor.Reply(true, 0, "/old/base.apk", null), "/a/base.apk"), "앱을 새로 깔았다: 갈아 끼운다");
        assertFalse(ShellWorker.current(new WorkerDoor.Reply(false, 0, "", "닿지 못함"), "/a/base.apk"));
    }
}
