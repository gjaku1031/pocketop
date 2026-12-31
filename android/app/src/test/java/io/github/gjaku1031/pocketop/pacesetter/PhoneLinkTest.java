package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/** 무선 디버깅 연결 하나를 나눠 쓰기 (#72). 폰은 AOSP AdbDebuggingManager 처럼 붙은 키를 세어 알림을 띄운다 */
class PhoneLinkTest {
    private static final int PORT = 37123;

    /** adb 서버 하나와 이 폰의 adbd */
    private static final class Phone implements PhoneLink.Adb {
        boolean serverUp, serverFails, wireless = true, knowsKey = true;
        /** 이 서버가 폰에 붙어 있다 */
        boolean attached;
        /** 서버가 죽으면 명령이 제 손으로 띄우는 adb */
        boolean leavesServer;
        int starts, stops, connects, notices;
        final List<String> shells = new ArrayList<>();
        /** connect 가 답하기 전에 (다른 스레드가 기다리게) */
        Runnable beforeConnect = () -> { };

        @Override public void startServer() throws IOException {
            assertFalse(serverUp, "서버는 하나다");
            starts++;
            if (serverFails) throw new IOException("못 띄움");
            serverUp = true;
        }
        @Override public boolean serverUp() { return serverUp; }
        @Override public boolean mayLeaveServer() { return serverUp || leavesServer; }
        @Override public void stopServer() { stops++; serverUp = attached = false; }
        @Override public void pause(long ms) { }
        @Override public String serverLog() { return ""; }
        @Override public Process spawn(List<String> args) { throw new AssertionError("여기서는 쓰지 않는다"); }

        @Override public PhoneLink.Run run(List<String> args, long timeoutMs) {
            assertTrue(serverUp, "서버가 없는데 부르면 adb 가 제 서버를 따로 띄운다");
            String c = String.join(" ", args.subList(2, args.size()));
            if (c.equals("connect 127.0.0.1:" + PORT)) {
                connects++;
                beforeConnect.run();
                if (!wireless) return PhoneLink.Run.ok("failed to connect to '127.0.0.1:" + PORT + "': Connection refused\n");
                if (!knowsKey) return PhoneLink.Run.ok("failed to connect to 127.0.0.1:" + PORT + "\n");
                assertFalse(attached, "같은 키로 둘이 붙으면 하나가 끊길 때 폰이 알림을 내렸다 다시 띄운다");
                attached = true;
                notices++;
                return PhoneLink.Run.ok("connected to 127.0.0.1:" + PORT + "\n");
            }
            if (c.endsWith("wait-for-device")) return PhoneLink.Run.ok("");
            if (c.endsWith("get-state")) return attached ? PhoneLink.Run.ok("device\n") : new PhoneLink.Run(1, "error: device offline\n", false);
            String shell = "-s 127.0.0.1:" + PORT + " shell ";
            assertTrue(c.startsWith(shell), c);
            assertTrue(attached, "붙은 동안에만 셸을 쓴다");
            shells.add(c.substring(shell.length()));
            return PhoneLink.Run.ok("");
        }

        /** 무선 디버깅을 끄면 adbd 가 붙은 것을 모두 끊는다 */
        void wirelessOff() { wireless = attached = false; }
    }

    /** 손으로 돌리는 시계 */
    private static final class Clock implements PhoneLink.Host {
        private record Due(long at, Runnable r) { }
        long now;
        final Deque<Due> due = new ArrayDeque<>();
        final List<String> log = new ArrayList<>();
        @Override public synchronized void later(long ms, Runnable r) { due.add(new Due(now + ms, r)); }
        @Override public synchronized void log(String line) { log.add(line); }
        boolean mayTry = true;
        /** 붙어 본 결과: adbd 를 찾았나 */
        final List<Boolean> tried = new ArrayList<>();
        @Override public boolean mayTry() { return mayTry; }
        @Override public void tried(PhoneLink.Reached r) { tried.add(r.sawPort()); }
        void pass(long ms) {
            now += ms;
            for (Due d : List.copyOf(due)) if (d.at <= now && due.remove(d)) d.r.run();
        }
    }

    private final Phone phone = new Phone();
    private final Clock clock = new Clock();
    private final PacesetterFlowTest.FakePorts ports = new PacesetterFlowTest.FakePorts();
    private final PhoneLink link = new PhoneLink(new AdbCommands("/x/adb.sock"), phone, ports, clock);

    { ports.last = PORT; }

    /** 셸 명령 하나를 쓰는 일 */
    private PhoneLink.Reached job(String command) throws IOException {
        try (PhoneLink.Use u = link.use()) {
            PhoneLink.Reached r = u.connect(new ArrayList<>());
            if (r.ready()) u.shell(command, 1_000);
            return r;
        }
    }

    @Test
    void 모니터를_꽂고_두_시간_동안_알림은_한_번() throws IOException {
        link.keep(true);
        job("sfdo");
        clock.pass(8_000);
        job("경주 상주");
        for (int i = 0; i < 4; i++) {
            job("am kill-all");
            clock.pass(TimeUnit.MINUTES.toMillis(30));
        }
        assertEquals(6, phone.shells.size());
        assertEquals(1, phone.notices);
        assertEquals(1, phone.starts);
    }

    @Test
    void 오래_도는_셸과_짧은_일이_같은_연결을_쓴다() throws IOException {
        // 따로 붙으면 짧은 쪽이 끊길 때 폰이 같은 키를 빼 버려, 그다음에 붙을 때 알림이 또 뜬다
        try (PhoneLink.Use panel = link.use()) {
            assertTrue(panel.connect(new ArrayList<>()).ready());
            job("am kill-all");
            clock.pass(PhoneLink.LINGER_MS * 2);
            job("am kill-all");
            assertTrue(phone.attached, "쓰는 일이 남아 있으면 닫지 않는다");
        }
        assertEquals(1, phone.notices);
    }

    @Test
    void 모니터가_없으면_다_쓰고_잠깐_뒤에_닫는다() throws IOException {
        job("남은 강제 지정 보기");
        clock.pass(PhoneLink.LINGER_MS - 1);
        assertTrue(phone.attached);
        job("경주 상주");
        clock.pass(PhoneLink.LINGER_MS - 1);
        assertTrue(phone.attached, "다시 썼으면 그때부터 센다");
        clock.pass(1);
        assertFalse(phone.serverUp, "소켓이 열린 동안은 셸 권한이 열려 있다");
        assertEquals(1, phone.notices);
    }

    @Test
    void 모니터를_빼면_잠깐_뒤에_닫고_곧_다시_꽂으면_그대로_쓴다() throws IOException {
        link.keep(true);
        job("sfdo");
        link.keep(false);
        clock.pass(PhoneLink.LINGER_MS - 1);
        link.keep(true);
        clock.pass(PhoneLink.LINGER_MS);
        assertTrue(phone.attached, "노트20 은 꽂은 직후 HDMI 가 몇 번 빠졌다 붙는다");
        link.keep(false);
        clock.pass(PhoneLink.LINGER_MS);
        assertFalse(phone.serverUp);
    }

    @Test
    void 쥐라고_해도_스스로_붙지는_않는다() {
        link.keep(true);
        clock.pass(PhoneLink.LINGER_MS);
        assertEquals(0, phone.starts);
    }

    @Test
    void 무선_디버깅이_꺼지면_쥐고_있던_서버를_바로_내리고_켜지면_다시_붙는다() throws IOException {
        link.keep(true);
        job("sfdo");
        phone.wirelessOff();
        link.drop();
        clock.pass(0);
        assertFalse(phone.serverUp);
        phone.wireless = true;
        assertTrue(job("sfdo").ready());
        clock.pass(PhoneLink.LINGER_MS);
        assertTrue(phone.attached, "다시 붙은 것은 다시 쥔다");
        assertEquals(2, phone.notices);
    }

    @Test
    void 쓰는_중에_무선_디버깅이_꺼지면_다_쓴_뒤에_내린다() throws IOException {
        link.keep(true);
        try (PhoneLink.Use u = link.use()) {
            u.connect(new ArrayList<>());
            phone.wirelessOff();
            link.drop();
            clock.pass(0);
            assertTrue(phone.serverUp);
        }
        clock.pass(0);
        assertFalse(phone.serverUp);
    }

    @Test
    void 소식_없이_끊긴_연결은_쓸_때_알아채고_다시_붙는다() throws IOException {
        // adbd 만 다시 떴다: 설정은 켜진 그대로라 꺼졌다는 소식이 없다
        link.keep(true);
        job("sfdo");
        phone.attached = false;
        assertTrue(job("am kill-all").ready());
        assertEquals(List.of("sfdo", "am kill-all"), phone.shells);
        assertEquals(2, phone.starts, "옛 서버가 제 손으로 다시 붙는 것과 겹치지 않게 서버째 새로 띄운다");
    }

    @Test
    void 서버가_죽었으면_새로_띄우고_붙는다() throws IOException {
        link.keep(true);
        job("sfdo");
        phone.serverUp = phone.attached = false;
        assertTrue(job("am kill-all").ready());
        assertEquals(2, phone.connects);
    }

    @Test
    void 쓰는_사이에_서버가_죽었으면_남길_수_있는_adb_만_내린다() throws IOException {
        for (boolean leaves : new boolean[]{false, true}) {
            phone.leavesServer = leaves;
            phone.stops = 0;
            try (PhoneLink.Use u = link.use()) {
                assertTrue(u.connect(new ArrayList<>()).ready());
                phone.serverUp = phone.attached = false;
            }
            clock.pass(PhoneLink.LINGER_MS);
            assertEquals(leaves ? 1 : 0, phone.stops);
        }
    }

    @Test
    void 못_붙었으면_모니터가_있어도_서버를_남기지_않는다() throws IOException {
        link.keep(true);
        phone.wireless = false;
        assertFalse(job("sfdo").ready());
        clock.pass(0);
        assertFalse(phone.serverUp);
    }

    @Test
    void 서버를_못_띄운_일은_쓰는_것으로_세지_않는다() throws IOException {
        phone.serverFails = true;
        assertThrows(IOException.class, link::use);
        phone.serverFails = false;
        job("sfdo");
        clock.pass(PhoneLink.LINGER_MS);
        assertFalse(phone.serverUp, "남은 셈이 있으면 영영 닫히지 않는다");
    }

    @Test
    void 키를_거절당한_것과_포트를_못_찾은_것을_가른다() throws IOException {
        phone.knowsKey = false;
        PhoneLink.Reached r = job("sfdo");
        assertTrue(r.rejected());
        assertEquals(List.of(PORT), r.found());
        phone.wireless = false;
        r = job("sfdo");
        assertFalse(r.rejected());
        assertFalse(r.sawPort(), "적어 둔 옛 포트만 실패했다");
    }

    @Test
    void 같이_기다리던_일은_실패를_나눠_쓰되_먼저_시작한_것의_결과는_쓰지_않는다() throws Exception {
        // 앞의 것은 페어링 전의 키로 붙어 봤을 수 있다: 그 거절을 받아 쓰면 방금 한 페어링을 지운다
        phone.wireless = false;
        CountDownLatch inside = new CountDownLatch(1), go = new CountDownLatch(1);
        phone.beforeConnect = () -> {
            inside.countDown();
            try { assertTrue(go.await(10, TimeUnit.SECONDS)); } catch (InterruptedException e) { throw new AssertionError(e); }
        };
        Set<Throwable> failed = java.util.Collections.synchronizedSet(new HashSet<>());
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            PhoneLink.Use u = link.use();
            threads.add(new Thread(() -> {
                try (u) { assertFalse(u.connect(new ArrayList<>()).ready()); } catch (Throwable e) { failed.add(e); }
            }));
        }
        threads.get(0).start();
        assertTrue(inside.await(10, TimeUnit.SECONDS));
        // 앞의 것이 붙어 보는 사이에 둘이 더 온다
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        for (Thread t : threads.subList(1, 3)) {
            t.start();
            while (t.getState() != Thread.State.BLOCKED && System.nanoTime() < until) Thread.sleep(5);
        }
        go.countDown();
        for (Thread t : threads) t.join(10_000);
        assertEquals(Set.of(), failed);
        assertEquals(2, phone.connects, "앞의 것 하나, 기다리던 둘이 나눠 쓴 하나");
    }

    @Test
    void 켜졌는지_모르고_쉬는_동안에는_찾아_나서지_않고_결과는_한_번씩만_알린다() throws Exception {
        phone.wireless = false;
        ports.answers = false;
        clock.mayTry = false;
        PhoneLink.Reached r = job("dumpsys x");
        assertFalse(r.ready() || r.sawPort() || r.rejected());
        assertEquals(0, phone.connects + ports.discovers, "adb 도 mDNS 도 쓰지 않는다");
        assertEquals(List.of(), clock.tried);

        clock.mayTry = true;
        job("dumpsys x");
        assertEquals(List.of(false), clock.tried, "못 찾았다");
        phone.wireless = ports.answers = true;
        assertTrue(job("dumpsys x").ready());
        assertEquals(List.of(false, true), clock.tried);
        phone.knowsKey = false;
        phone.wirelessOff();
        phone.wireless = true;
        link.drop();
        assertTrue(job("dumpsys x").rejected());
        assertEquals(List.of(false, true, true), clock.tried, "키를 거절해도 adbd 는 있다: 무선 디버깅은 켜져 있다");
    }
}
