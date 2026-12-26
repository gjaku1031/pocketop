package io.github.gjaku1031.pocketop.shellworker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.door.DoorAuth;
import io.github.gjaku1031.pocketop.door.TestDoorKeys;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/** 일꾼 상주의 문: 앱의 키로 서명한 쪽만, 정해 둔 일만, 횟수 안에서 (ADR-0073·0074) */
class WorkerDoorTest {
    private final List<WorkerRequest> done = new ArrayList<>();
    private final WorkerDoor.Jobs jobs = r -> { done.add(r); return new WorkerDoor.Done(0, "결과 " + r.line()); };
    private final WorkerLimits limits = new WorkerLimits();

    /** 루프백에서 상주 한 연결과 앱 한 부탁을 맞붙인다. [앱이 받은 답, 상주 쪽 로그] */
    private Object[] exchange(TestDoorKeys serverKey, TestDoorKeys client, WorkerRequest r) throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> server = CompletableFuture.supplyAsync(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(3000);
                    return WorkerDoor.serve(c.getInputStream(), c.getOutputStream(), serverKey.door(), ss.getLocalPort(), jobs, limits, 0, () -> { });
                } catch (IOException e) { return "IOException " + e.getMessage(); }
            });
            WorkerDoor.Reply reply = WorkerDoor.call(ss.getLocalPort(), client.app(), r);
            return new Object[]{reply, server.get(5, TimeUnit.SECONDS)};
        }
    }

    @Test void 앱의_키로_서명하면_일을_하고_출력을_돌려준다() throws Exception {
        TestDoorKeys t = TestDoorKeys.make();
        Object[] r = exchange(t, t, WorkerRequest.force(7));
        WorkerDoor.Reply reply = (WorkerDoor.Reply) r[0];
        assertTrue(reply.ok(), reply.toString());
        assertEquals("결과 force 7", reply.out());
        assertEquals(List.of(WorkerRequest.force(7)), done);
    }

    @Test void 다른_키로_서명하면_닿지_않은_것으로_보고_일도_하지_않는다() throws Exception {
        Object[] r = exchange(TestDoorKeys.make(), TestDoorKeys.make(), WorkerRequest.of(WorkerVerb.TRIM));
        assertFalse(((WorkerDoor.Reply) r[0]).reached(), "부른 쪽은 셸 길로 간다");
        assertEquals("거절: 앱의 서명이 아님", r[1]);
        assertEquals(List.of(), done);
    }

    @Test void 빈_포트를_잡은_가짜_문에는_부탁을_보내지_않는다() throws Exception {
        // 리뷰 R2: 게스트(앱과 같은 uid)는 앱의 공개 키를 알고 무엇이든 받아 줄 수 있지만, 상주의 비밀 키가 없어 문의 증명을 하지 못한다
        TestDoorKeys t = TestDoorKeys.make();
        DoorAuth.Door fake = new DoorAuth.Door((m, sig) -> true, TestDoorKeys.make().door().self());
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> server = CompletableFuture.supplyAsync(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(3000);
                    DoorAuth.serve(c.getInputStream(), c.getOutputStream(), fake, WorkerDoor.HELLO, WorkerDoor.BIND, ss.getLocalPort());
                    return String.valueOf(DoorAuth.readLine(c.getInputStream()));
                } catch (IOException e) { return "IOException " + e.getMessage(); }
            });
            WorkerDoor.Reply reply = WorkerDoor.call(ss.getLocalPort(), t.app(), WorkerRequest.of(WorkerVerb.TRIM));
            assertFalse(reply.reached(), reply.toString());
            String got = server.get(5, TimeUnit.SECONDS);
            assertTrue(got.equals("null") || got.startsWith("IOException"), "부탁 줄이 오지 않았다: " + got);
        }
    }

    @Test void 인사_숫자가_낮은_일꾼_상주는_닿지_않은_것이라_새_일도_셸로_간다() throws Exception {
        // 리뷰 R3: door-narrow 판(POCKETOPWORK2)의 상주는 새 일 넷을 모른다. 인사에서 걸러져 부른 쪽은 셸 길로 간다
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<Void> old = CompletableFuture.runAsync(() -> {
                try (Socket c = ss.accept()) {
                    DoorAuth.writeLine(c.getOutputStream(), "POCKETOPWORK2 00112233445566778899aabbccddeeff");
                    c.setSoTimeout(3000);
                    DoorAuth.readLine(c.getInputStream());
                } catch (IOException e) { /* 앱이 끊었다 */ }
            });
            WorkerDoor.Reply reply = WorkerDoor.call(ss.getLocalPort(), TestDoorKeys.make().app(), WorkerRequest.of(WorkerVerb.CAPABILITY));
            assertFalse(reply.reached(), reply.toString());
            old.get(5, TimeUnit.SECONDS);
        }
    }

    @Test void 횟수를_넘으면_하지_않고_limit() throws Exception {
        TestDoorKeys t = TestDoorKeys.make();
        assertTrue(((WorkerDoor.Reply) exchange(t, t, WorkerRequest.of(WorkerVerb.TRIM))[0]).ok());
        WorkerDoor.Reply second = (WorkerDoor.Reply) exchange(t, t, WorkerRequest.of(WorkerVerb.TRIM))[0];
        assertTrue(second.limited(), second.toString());
        assertTrue(second.reached(), "닿았다: 셸로 다시 하지 않는다");
        assertEquals(1, done.size());
    }

    @Test void 모르는_부탁은_거절() throws Exception {
        TestDoorKeys t = TestDoorKeys.make();
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> server = CompletableFuture.supplyAsync(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(3000);
                    return WorkerDoor.serve(c.getInputStream(), c.getOutputStream(), t.door(), ss.getLocalPort(), jobs, limits, 0, () -> { });
                } catch (IOException e) { return "IOException " + e.getMessage(); }
            });
            try (Socket c = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort())) {
                c.setSoTimeout(3000);
                assertEquals(null, DoorAuth.join(c.getInputStream(), c.getOutputStream(), t.app(), WorkerDoor.HELLO, WorkerDoor.BIND, ss.getLocalPort()));
                DoorAuth.writeLine(c.getOutputStream(), "sh -c reboot");
                assertEquals("err bad", DoorAuth.readLine(c.getInputStream()));
            }
            assertEquals("거절: 모르는 부탁", server.get(5, TimeUnit.SECONDS));
        }
        assertEquals(List.of(), done);
    }

    @Test void 다른_문의_증명으로는_들어오지_못한다() throws Exception {
        // 클립보드 문(이름 "")에 한 서명은 일꾼 문(이름 "worker")에서 맞지 않는다
        TestDoorKeys t = TestDoorKeys.make();
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> server = CompletableFuture.supplyAsync(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(3000);
                    return WorkerDoor.serve(c.getInputStream(), c.getOutputStream(), t.door(), ss.getLocalPort(), jobs, limits, 0, () -> { });
                } catch (IOException e) { return "IOException " + e.getMessage(); }
            });
            try (Socket c = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort())) {
                c.setSoTimeout(3000);
                DoorAuth.join(c.getInputStream(), c.getOutputStream(), t.app(), WorkerDoor.HELLO, "", ss.getLocalPort());
            } catch (IOException e) {
                // 상주가 끊었다
            }
            assertEquals("거절: 앱의 서명이 아님", server.get(5, TimeUnit.SECONDS));
        }
    }

    @Test void 앞_판_일꾼_상주는_닿지_않은_것이고_옛_토큰으로_끝낼_수_있다() throws Exception {
        // ADR-0074 올라오는 폰: 앞 판 상주의 첫 줄은 POCKETOPWORK1 이다
        String token = TestDoorKeys.legacyToken();
        try (ServerSocket ss = new ServerSocket(0, 2, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> old = CompletableFuture.supplyAsync(() -> {
                String last = "";
                for (int i = 0; i < 2; i++) {
                    try (Socket c = ss.accept()) {
                        c.setSoTimeout(3000);
                        if (TestDoorKeys.serveLegacy(c.getInputStream(), c.getOutputStream(), token, WorkerDoor.LEGACY_HELLO, WorkerDoor.BIND) == null) {
                            last = DoorAuth.readLine(c.getInputStream());
                        }
                    } catch (IOException e) { last = "끊김"; }
                }
                return last;
            });
            WorkerDoor.Reply r = WorkerDoor.call(ss.getLocalPort(), TestDoorKeys.make().app(), WorkerRequest.of(WorkerVerb.WHO));
            assertFalse(r.reached(), "새 앱은 옛 문과 말하지 않는다: 셸 길로 간다");
            assertEquals(io.github.gjaku1031.pocketop.door.LegacyResident.Outcome.QUIT,
                    io.github.gjaku1031.pocketop.door.LegacyResident.retire(ss.getLocalPort(), token, WorkerDoor.LEGACY_HELLO, WorkerDoor.BIND,
                            out -> DoorAuth.writeLine(out, WorkerRequest.of(WorkerVerb.QUIT).line())));
            assertEquals("quit", old.get(5, TimeUnit.SECONDS));
        }
    }

    @Test void 상주가_없으면_닿지_않음() throws Exception {
        assertFalse(WorkerDoor.call(-1, TestDoorKeys.make().app(), WorkerRequest.of(WorkerVerb.WHO)).reached(), "포트 파일 없음");
        int closed;
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { closed = ss.getLocalPort(); }
        assertFalse(WorkerDoor.call(closed, TestDoorKeys.make().app(), WorkerRequest.of(WorkerVerb.WHO)).reached(), "죽어 아무도 듣지 않음");
        assertEquals(WorkerDoor.GONE, WorkerDoor.call(closed, TestDoorKeys.make().app(), WorkerRequest.of(WorkerVerb.WHO)).why(), "죽었다는 확실한 근거");
        // 살아 있는 상주가 확인 중에 끊었다: 닿지 못했지만 죽음의 근거는 아니다
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            java.util.concurrent.CompletableFuture<Void> cut = java.util.concurrent.CompletableFuture.runAsync(() -> {
                try { ss.accept().close(); } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
            });
            WorkerDoor.Reply r = WorkerDoor.call(ss.getLocalPort(), TestDoorKeys.make().app(), WorkerRequest.of(WorkerVerb.WHO));
            cut.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertFalse(r.reached());
            assertFalse(WorkerDoor.GONE.equals(r.why()), r.why());
        }
    }

    @Test void 지금_APK_의_상주인지() {
        assertTrue(ShellWorker.current(new WorkerDoor.Reply(true, 0, "/a/base.apk", null), "/a/base.apk"));
        assertFalse(ShellWorker.current(new WorkerDoor.Reply(true, 0, "/old/base.apk", null), "/a/base.apk"), "앱을 새로 깔았다: 갈아 끼운다");
        assertFalse(ShellWorker.current(new WorkerDoor.Reply(false, 0, "", "닿지 못함"), "/a/base.apk"));
    }

    @Test void 부탁을_보낸_뒤_끊기면_닿은_것으로_본다() throws Exception {
        // 같은 일을 셸로 두 번 하지 않는다: 상주가 부탁을 받고 일하다 끊겼을 수 있다
        TestDoorKeys t = TestDoorKeys.make();
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> server = CompletableFuture.supplyAsync(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(3000);
                    if (DoorAuth.serve(c.getInputStream(), c.getOutputStream(), t.door(), WorkerDoor.HELLO, WorkerDoor.BIND, ss.getLocalPort()) != null) return "거절";
                    return DoorAuth.readLine(c.getInputStream());   // 받고 답하지 않은 채 닫는다
                } catch (IOException e) { return "IOException " + e.getMessage(); }
            });
            WorkerDoor.Reply r = WorkerDoor.call(ss.getLocalPort(), t.app(), WorkerRequest.of(WorkerVerb.TRIM));
            assertEquals("trim", server.get(5, TimeUnit.SECONDS));
            assertTrue(r.reached(), r.toString());
            assertFalse(r.ok());
        }
    }

    @Test void 붙었는데_확인_전에_시한이면_바쁨이고_닿은_것() throws Exception {
        // 리뷰 R1: 상주는 연결을 하나씩 받는다. 앞 일(메모리 정리)을 하는 동안 온 부탁은 확인을 받지 못한다
        try (ServerSocket ss = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
            WorkerDoor.Reply r = WorkerDoor.call(ss.getLocalPort(), TestDoorKeys.make().app(), WorkerRequest.of(WorkerVerb.SCHEDULER), 300);
            assertTrue(r.busy(), r.toString());
            assertTrue(r.reached(), "셸로 다시 하지 않는다");
            assertFalse(r.ok());
        }
    }

    @Test void 바쁨이_잇달면_닿지_않은_것으로_내린다() {
        WorkerDoor.Reply busy = new WorkerDoor.Reply(true, 0, "", WorkerDoor.BUSY);
        assertTrue(WorkerLine.judge(busy, 0).reached());
        assertTrue(WorkerLine.judge(busy, WorkerLine.BUSY_LIMIT - 2).reached());
        assertFalse(WorkerLine.judge(busy, WorkerLine.BUSY_LIMIT - 1).reached(), "포트를 잡고 답하지 않는 것에 셸 길이 막히지 않게");
        WorkerDoor.Reply ok = new WorkerDoor.Reply(true, 0, "x", null);
        assertEquals(ok, WorkerLine.judge(ok, 99));
    }

    @Test void 문은_앱_uid_만_받는다() {
        assertEquals(null, WorkerDoor.admit(10123, 10123));
        assertTrue(WorkerDoor.admit(10999, 10123).startsWith("거절"), "폰의 다른 앱");
        assertTrue(WorkerDoor.admit(2000, 10123).startsWith("거절"), "셸도 아니다");
        assertTrue(WorkerDoor.admit(-1, 10123).contains("모름"), "uid 를 못 읽으면 거절");
    }

    @Test void 쓰기를_끈_뒤에는_기준_화면_풀기만_맡긴다() {
        assertEquals(null, ShellWorker.refusal(false, true, false));
        assertTrue(ShellWorker.refusal(false, false, false).contains("무선 디버깅 쓰지 않음"), "내리기가 실패해 남은 상주를 메모리 정리·사용량이 쓰지 않는다");
        assertEquals(null, ShellWorker.refusal(false, false, true), "남은 강제 지정은 상주로 푼다");
        assertTrue(ShellWorker.refusal(true, true, true).contains("종료"));
    }

    @Test void 종료가_시작되면_사라진_상주를_다시_띄우지_않는다() {
        // 리뷰 셋째 확인 3: 마지막 풀기에서 바쁨이 잇달아 "사라짐" 이 돼도 종료 뒤에 상주가 남지 않게
        assertTrue(ShellWorker.relaunch(false, true, false));
        assertFalse(ShellWorker.relaunch(false, true, true));
        assertFalse(ShellWorker.relaunch(false, false, false), "쓰기를 껐다");
        assertFalse(ShellWorker.relaunch(true, true, false), "닿았다");
    }
}
