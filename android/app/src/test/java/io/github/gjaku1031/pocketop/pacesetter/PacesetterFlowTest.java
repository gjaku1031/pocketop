package io.github.gjaku1031.pocketop.pacesetter;

import static io.github.gjaku1031.pocketop.pacesetter.SfDumpTest.DISPLAYS;
import static io.github.gjaku1031.pocketop.pacesetter.SfDumpTest.MONITOR;
import static io.github.gjaku1031.pocketop.pacesetter.SfDumpTest.PHONE;
import static io.github.gjaku1031.pocketop.pacesetter.SfDumpTest.scheduler;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.TestTexts;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

/** 기준 화면을 모니터로 거는 순서 (#242): 가짜 adb 로 붙기·찾기·걸기·확인·풀기·페어링 */
class PacesetterFlowTest {
    private static final String SOCK = "/x/adb.sock";
    private static final String OK = "forcePacesetter: Operation successful!\n";

    /** 부른 adb 인자(소켓 뒤부터)를 적고, respond 가 답한다 */
    static final class FakeAdb implements PhoneLink.Adb {
        final List<String> calls = new ArrayList<>();
        final List<Long> pauses = new ArrayList<>();
        Function<String, PhoneLink.Run> respond = c -> PhoneLink.Run.ok("");
        boolean serverUp, serverFails;
        int starts, stops;

        @Override public void startServer() throws IOException {
            starts++;
            if (serverFails) throw new ShownFailure("adb 서버가 5초 안에 시작되지 않음");   // GuestAdb 처럼 사용자 말로 (#288)
            serverUp = true;
        }
        @Override public PhoneLink.Run run(List<String> args, long timeoutMs) {
            assertTrue(serverUp, "서버가 떠 있을 때만 부른다");
            assertEquals(List.of("-L", "localfilesystem:" + SOCK), args.subList(0, 2));
            String c = String.join(" ", args.subList(2, args.size()));
            calls.add(c);
            return respond.apply(c);
        }
        @Override public void stopServer() { stops++; serverUp = false; }
        @Override public boolean serverUp() { return serverUp; }
        @Override public Process spawn(List<String> args) { throw new AssertionError("기준 화면은 오래 도는 셸을 쓰지 않는다"); }
        @Override public void pause(long ms) { pauses.add(ms); }
        final StringBuilder log = new StringBuilder();
        @Override public String serverLog() { return log.toString(); }
    }

    static final class FakePorts implements PhoneLink.Ports {
        int last;
        List<Integer> found = List.of();
        int discovers, remembered;
        /** 마지막 포트에서 adbd 가 답하는가 */
        boolean answers = true;
        @Override public boolean answers(int port) { return answers; }
        @Override public int last() { return last; }
        @Override public List<Integer> discover() { discovers++; return found; }
        @Override public void remember(int port) { remembered = port; }
    }

    private final FakeAdb adb = new FakeAdb();
    private final FakePorts ports = new FakePorts();
    /** 쥐지 않는 연결: 일이 끝나면 바로 닫는다 (나눠 쓰기는 PhoneLinkTest) */
    private final PacesetterFlow flow = new PacesetterFlow(new PhoneLink(new AdbCommands(SOCK), adb, ports, new PhoneLink.Host() {
        @Override public void later(long ms, Runnable r) { r.run(); }
        @Override public void log(String line) { }
    }));

    /** 37123 에서 도는 정상 폰: 걸면 모니터가 기준 화면이 된다 */
    private PhoneLink.Run phone(String c) {
        if (c.equals("connect 127.0.0.1:37123")) return PhoneLink.Run.ok("connected to 127.0.0.1:37123\n");
        if (c.startsWith("connect ")) return PhoneLink.Run.ok("failed to connect to '" + c.substring(8) + "': Connection refused\n");
        if (c.equals("-s 127.0.0.1:37123 wait-for-device")) return PhoneLink.Run.ok("");
        if (c.endsWith("shell dumpsys SurfaceFlinger --displays")) return PhoneLink.Run.ok(DISPLAYS);
        if (c.endsWith("shell sfdo force-pacesetter " + MONITOR)) return PhoneLink.Run.ok(OK);
        if (c.endsWith("shell sfdo reset-forced-pacesetter")) return PhoneLink.Run.ok("resetForcedPacesetter: Operation successful!\n");
        if (c.endsWith("shell dumpsys SurfaceFlinger --scheduler")) return PhoneLink.Run.ok(scheduler(MONITOR, MONITOR));
        throw new AssertionError("예상 밖 adb: " + c);
    }

    @Test
    void 마지막_포트로_붙어_모니터를_기준_화면으로() {
        ports.last = 37123;
        adb.respond = this::phone;
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals(PacesetterStatus.APPLIED, o.status());
        assertEquals(List.of(
                "connect 127.0.0.1:37123",
                "-s 127.0.0.1:37123 wait-for-device",
                "-s 127.0.0.1:37123 shell dumpsys SurfaceFlinger --displays",
                "-s 127.0.0.1:37123 shell sfdo force-pacesetter " + MONITOR,
                "-s 127.0.0.1:37123 shell dumpsys SurfaceFlinger --scheduler"), adb.calls);
        assertTrue(o.detail().contains("DELL S2725DC"), o.detail());
        assertEquals(0, ports.discovers, "마지막 포트가 되면 찾지 않는다 (몇 초 걸림)");
        assertEquals(37123, ports.remembered);
        assertEquals(1, adb.starts);
        assertEquals(1, adb.stops);
        assertEquals(60.0, o.sfHz(), 0.001, "같은 화면 목록에서 읽은 모니터의 지금 모드 (#270)");
        assertTrue(o.trace().contains("외부 화면: ⟦DELL S2725DC⟧ (" + MONITOR + ") · 지금 모드 2560x1440@60.0Hz"), o.trace().toString());
    }

    /** 로그는 크래시 보고로 나간다 (#23). 화면의 글에는 이름이 그대로 있다 */
    @Test
    void 모니터의_이름은_로그에만_두른다() {
        for (boolean ignored : new boolean[]{false, true}) {
            ports.last = 37123;
            adb.respond = c -> ignored && c.endsWith("--scheduler") ? PhoneLink.Run.ok("") : phone(c);
            PacesetterFlow.Outcome o = flow.apply();
            assertEquals(ignored ? PacesetterStatus.IGNORED : PacesetterStatus.APPLIED, o.status());
            assertTrue(o.detail().contains("DELL S2725DC") && !o.detail().contains("⟦"), o.detail());
            for (String l : o.trace()) assertFalse(io.github.gjaku1031.pocketop.report.Masked.hide(l).contains("S2725DC"), l);
            assertFalse(io.github.gjaku1031.pocketop.report.Masked.hide(o.text().toString()).contains("S2725DC"), o.text().toString());
        }
    }

    @Test
    void 경주가_120Hz_에_건_모니터면_SF_의_지금_모드_120_을_결과에_싣는다() {
        // #270: DisplayManager 는 60 모드로 알아도 SF 는 120 으로 돈다 (F-39). 문라이트가 대체 주사율 120 의 박자를 믿는 근거
        ports.last = 37123;
        String won = DISPLAYS.replace("activeMode={id=0, hwcId=0, resolution=2560x1440, vsyncRate=60.00 Hz",
                "activeMode={id=2, hwcId=2, resolution=2560x1440, vsyncRate=120.00 Hz");
        adb.respond = c -> c.endsWith("--displays") ? PhoneLink.Run.ok(won) : phone(c);
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals(PacesetterStatus.APPLIED, o.status());
        assertEquals(120.0, o.sfHz(), 0.001);
    }

    @Test
    void 마지막_포트가_닫혔으면_찾은_포트로() {
        // 무선 디버깅 포트는 재부팅·껐다 켜기마다 바뀐다
        ports.last = 41000;
        ports.found = List.of(41000, 37123);
        adb.respond = this::phone;
        assertEquals(PacesetterStatus.APPLIED, flow.apply().status());
        assertEquals(1, adb.calls.stream().filter(c -> c.equals("connect 127.0.0.1:41000")).count(), "같은 포트를 두 번 두드리지 않는다");
        assertEquals(37123, ports.remembered);
    }

    @Test
    void 인증에_실패하면_페어링_필요() {
        ports.last = 37123;
        adb.respond = c -> PhoneLink.Run.ok("failed to authenticate to 127.0.0.1:37123\n");
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals(PacesetterStatus.NOT_PAIRED, o.status());
        assertEquals(0, ports.remembered);
        assertEquals(1, adb.stops);
    }

    @Test
    void 붙었지만_기기가_올라오지_않으면_페어링_필요() {
        ports.last = 37123;
        adb.respond = c -> c.startsWith("connect") ? PhoneLink.Run.ok("connected to 127.0.0.1:37123\n")
                : new PhoneLink.Run(-1, "", true);
        assertEquals(PacesetterStatus.NOT_PAIRED, flow.apply().status());
        assertFalse(adb.calls.stream().anyMatch(c -> c.contains("shell")));
    }

    @Test
    void 포트를_못_찾으면_NO_PORT() {
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals(PacesetterStatus.NO_PORT, o.status());
        assertEquals(List.of(), adb.calls);
        assertEquals(1, ports.discovers);
    }

    @Test
    void 찾은_포트에_붙지_못하면_그_포트를_말한다() {
        ports.found = List.of(34491);
        adb.respond = c -> c.startsWith("connect") ? PhoneLink.Run.ok("failed to connect to '127.0.0.1:34491': Connection refused\n") : PhoneLink.Run.ok("");
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals(PacesetterStatus.NO_PORT, o.status());
        assertEquals("포트 [34491]을(를) 찾았지만 연결할 수 없음", o.detail());
    }

    @Test
    void 결과_한_줄은_켜진_채_언어를_바꾸면_따라온다() {
        // #11: 상태의 설명은 모니터를 뽑을 때까지 남는다
        ports.last = 37123;
        adb.respond = this::phone;
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals("DELL S2725DC (" + MONITOR + ") · 기준 " + MONITOR + ", 강제 " + MONITOR + " · 포트 37123", o.detail());
        TestTexts.use("en");
        assertEquals("DELL S2725DC (" + MONITOR + ") · reference " + MONITOR + ", forced " + MONITOR + " · port 37123", o.detail());
    }

    @Test
    void 적어_둔_옛_포트만_실패하면_포트가_없다고_한다() {
        ports.last = 37123;
        adb.respond = c -> c.startsWith("connect") ? PhoneLink.Run.ok("failed to connect to '127.0.0.1:37123': Connection refused\n") : PhoneLink.Run.ok("");
        assertEquals("이 폰의 무선 디버깅 포트를 찾을 수 없음", flow.apply().detail());
    }

    @Test
    void 열린_포트가_키를_거절하면_포트_못_찾음이_아니라_페어링이_풀림() {
        // #456 (12-07 실기): 마지막 포트 = 찾은 포트 44577 이 열려 있고 TCP 는 붙는데 Pocketop 키를 adbd 가 더는 믿지 않았다
        ports.last = 44577;
        ports.found = List.of(44577);
        adb.respond = c -> c.startsWith("connect") ? PhoneLink.Run.ok("failed to connect to 127.0.0.1:44577\n") : PhoneLink.Run.ok("");
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals(PacesetterStatus.NOT_PAIRED, o.status());
        assertTrue(o.detail().contains("페어링 안 됨"), o.detail());
        assertEquals(-1, PacesetterFlow.retryDelay(o.status(), true, 0), "키를 모르는 동안은 다시 걸어도 같다");
        assertEquals(2, adb.calls.stream().filter(c -> c.equals("connect 127.0.0.1:44577")).count(), "1초 뒤 한 번 더 보고 확정");
        assertTrue(adb.pauses.contains(PhoneLink.RECONNECT_PAUSE_MS), adb.pauses.toString());
    }

    /** adb 서버가 남기는 줄 (12-12, Debian adb 34.0.5 와 가짜 adbd) */
    private static final String RACE = "tls_connection.cpp:282 [client]: Handshake failed in SSL_accept/SSL_connect [invalid library (0)]\n",
            REJECTED = "tls_connection.cpp:294 [client]: Post-handshake SSL_peek failed [invalid library (0)]\n";

    /** 37123 의 connect 를 logs 만큼 끊고(그때마다 서버가 그 줄을 남긴다) 그 뒤로는 붙는다 */
    private void dropFirst(String... logs) {
        int[] n = {0};
        adb.respond = c -> {
            if (!c.equals("connect 127.0.0.1:37123") || n[0] == logs.length) return phone(c);
            adb.log.append(logs[n[0]++]);
            return PhoneLink.Run.ok("failed to connect to 127.0.0.1:37123\n");
        };
    }

    private long connects() { return adb.calls.stream().filter(c -> c.startsWith("connect")).count(); }

    @Test
    void 악수_전에_거듭_끊겨도_페어링이_풀렸다고_하지_않고_붙을_때까지_해_본다() {
        // #72: adb 가 STLS 답보다 악수를 먼저 보내는 경합. 바쁜 기계에서 네 번에 세 번 났다
        ports.last = 37123;
        dropFirst(RACE, RACE, RACE, RACE);
        assertEquals(PacesetterStatus.APPLIED, flow.apply().status());
        assertEquals(5, connects());
        assertFalse(adb.pauses.contains(PhoneLink.RECONNECT_PAUSE_MS), "경합은 짧게만 쉰다");
    }

    @Test
    void 끝내_악수_전에_끊기면_페어링은_두고_나중에_다시_건다() {
        ports.last = 37123;
        adb.respond = c -> { adb.log.append(RACE); return PhoneLink.Run.ok("failed to connect to 127.0.0.1:37123\n"); };
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals(PacesetterStatus.NO_PORT, o.status());
        assertEquals("포트 [37123]을(를) 찾았지만 연결할 수 없음", o.detail());
        assertEquals(PhoneLink.CONNECT_TRIES, connects());
        assertEquals(0, ports.discovers, "adbd 는 하나라 찾아도 같은 포트다");
        assertEquals(5_000, PacesetterFlow.retryDelay(o.status(), true, 0));
    }

    @Test
    void 악수_뒤에_끊기면_키_거절이고_한_번_더_보고_정한다() {
        ports.last = 37123;
        dropFirst(REJECTED, REJECTED);
        assertEquals(PacesetterStatus.NOT_PAIRED, flow.apply().status());
        assertEquals(2, connects());
    }

    @Test
    void 경합이_섞여도_키_거절은_거절이고_지난_기록을_다시_읽지_않는다() {
        ports.last = 37123;
        dropFirst(RACE, REJECTED, RACE, REJECTED);
        assertEquals(PacesetterStatus.NOT_PAIRED, flow.apply().status());
        assertEquals(4, connects(), "세 번째 끊김을 두 번째의 거절 줄로 세지 않는다");
        adb.calls.clear();
        dropFirst(REJECTED);
        assertEquals(PacesetterStatus.APPLIED, flow.apply().status(), "거절이 한 번뿐이면 adbd 가 다시 뜬 순간이다");
    }

    @Test
    void 붙은_뒤_기기가_안_올라와도_악수_전에_끊긴_것이면_페어링을_지우지_않는다() {
        ports.last = 37123;
        adb.respond = c -> {
            if (c.startsWith("connect")) return PhoneLink.Run.ok("connected to 127.0.0.1:37123\n");
            adb.log.append(RACE);
            return new PhoneLink.Run(-1, "", true);
        };
        assertEquals(PacesetterStatus.NO_PORT, flow.apply().status());
    }

    @Test
    void 지난_포트를_다른_프로그램이_쓰고_있으면_두드리지_않고_다시_찾는다() {
        // #101: 무선 디버깅을 켜 둔 채로도 포트가 바뀐다. adb 로 두드리면 남의 서버가 끊은 것이 키 거절로 보인다
        ports.last = 41001;
        ports.answers = false;
        ports.found = List.of(37123);
        adb.respond = this::phone;
        assertEquals(PacesetterStatus.APPLIED, flow.apply().status());
        assertFalse(adb.calls.contains("connect 127.0.0.1:41001"), adb.calls.toString());
        assertEquals(37123, ports.remembered);
    }

    @Test
    void sfdo_가_없는_안드로이드면_모니터_없음이나_실패가_아니라_안_됨() {
        // #101: 안드로이드 13 실기에서 모니터가 꽂혀 있는데 '모니터 없음' 이었다
        ports.last = 37123;
        adb.respond = c -> c.endsWith("--displays") ? PhoneLink.Run.ok(SfDumpTest.DISPLAYS_13)
                : c.contains("sfdo") ? new PhoneLink.Run(127, "/system/bin/sh: sfdo: inaccessible or not found\n", false) : phone(c);
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals(PacesetterStatus.UNSUPPORTED, o.status());
        assertEquals("이 폰에서 안 됨", o.status().sub());
        assertEquals(-1, PacesetterFlow.retryDelay(o.status(), true, 0));
        assertFalse(o.status().missesMonitor(true), "사람이 할 일이 없다");
    }

    @Test
    void 기준_화면이_걸려_있는데_폰_셸이_거절당하면_다시_걸지_않고_붙어만_본다() {
        // #481 U5·T13: 예전엔 APPLIED 면 아무것도 안 봐 '페어링함' 이 남고, 사용량 패널의 셸 권한 칸이 '—' 로 남았다
        assertEquals(PacesetterFlow.Recheck.CHECK, PacesetterFlow.recheck(PacesetterStatus.APPLIED, true));
        assertEquals(PacesetterFlow.Recheck.APPLY, PacesetterFlow.recheck(PacesetterStatus.NO_PORT, true), "걸려 있지 않으면 걸기가 붙어 본다");
        assertEquals(PacesetterFlow.Recheck.RELEASE, PacesetterFlow.recheck(PacesetterStatus.NO_MONITOR, false), "모니터가 없으면 남은 강제 지정 풀기가 붙어 본다");
    }

    @Test
    void 도는_사이에_껐으면_걸려_있는_것만_풀고_나머지는_꺼짐으로() {
        // #481 리뷰: 걸기의 끝과 붙어 보기의 끝이 같은 판단 하나를 쓴다. held = 일이 끝난 지금 걸려 있다고 보는 상태
        assertEquals(PacesetterFlow.OffWhileBusy.RESET, PacesetterFlow.offWhileBusy(false, PacesetterStatus.APPLIED), "걸기·붙어 보기: 걸린 채 껐다");
        assertEquals(PacesetterFlow.OffWhileBusy.RESET, PacesetterFlow.offWhileBusy(false, PacesetterStatus.IGNORED));
        assertEquals(PacesetterFlow.OffWhileBusy.MARK_OFF, PacesetterFlow.offWhileBusy(false, PacesetterStatus.NO_PORT), "못 걸었으면 풀 것 없이 꺼짐");
        assertEquals(PacesetterFlow.OffWhileBusy.NONE, PacesetterFlow.offWhileBusy(false, PacesetterStatus.OFF));
        assertEquals(PacesetterFlow.OffWhileBusy.NONE, PacesetterFlow.offWhileBusy(true, PacesetterStatus.APPLIED), "켜져 있으면 그대로");
        assertEquals(PacesetterFlow.OffWhileBusy.NONE, PacesetterFlow.offWhileBusy(false, null),
                "남은 강제 지정 풀기의 끝: 걸어 둔 것을 모른다 — 꺼진 채 뽑았다 풀기 도중 다시 꽂아도 끄기를 다시 하지 않는다 (페어링 코드 대기를 끝내지 않게)");
    }

    @Test
    void 붙어만_보기는_키_거절이면_페어링이_풀림이고_셸은_쓰지_않는다() {
        ports.last = 44577;
        ports.found = List.of(44577);
        adb.respond = c -> c.startsWith("connect") ? PhoneLink.Run.ok("failed to connect to 127.0.0.1:44577\n") : PhoneLink.Run.ok("");
        PacesetterFlow.Outcome o = flow.check();
        assertEquals(PacesetterStatus.NOT_PAIRED, o.status());
        assertFalse(adb.calls.stream().anyMatch(c -> c.contains("shell")), adb.calls.toString());
        assertEquals(1, adb.stops);
    }

    @Test
    void 붙어만_보기가_붙으면_키를_받는다는_결과이고_다시_걸지_않는다() {
        ports.last = 37123;
        adb.respond = this::phone;
        PacesetterFlow.Outcome o = flow.check();
        assertEquals(PacesetterStatus.PAIRED, o.status());
        assertEquals(List.of("connect 127.0.0.1:37123", "-s 127.0.0.1:37123 wait-for-device"), adb.calls, "sfdo·dumpsys 를 부르지 않는다");
        assertEquals(1, adb.stops);
    }

    @Test
    void 끊김이_한_번뿐이고_다시_보니_닫혔으면_포트_문제() {
        // 무선 디버깅이 꺼지는 순간: 처음엔 붙었다 끊기고, 1초 뒤엔 닫혀 있다. 페어링을 지우면 안 된다
        ports.last = 44577;
        int[] n = {0};
        adb.respond = c -> !c.startsWith("connect") ? PhoneLink.Run.ok("")
                : PhoneLink.Run.ok(n[0]++ == 0 ? "failed to connect to 127.0.0.1:44577\n" : "failed to connect to '127.0.0.1:44577': Connection refused\n");
        assertEquals(PacesetterStatus.NO_PORT, flow.apply().status());
    }

    @Test
    void 끊김이_한_번뿐이고_다시_보니_붙으면_건다() {
        // adbd 재시작 직후
        ports.last = 37123;
        int[] n = {0};
        adb.respond = c -> c.equals("connect 127.0.0.1:37123") && n[0]++ == 0 ? PhoneLink.Run.ok("failed to connect to 127.0.0.1:37123\n") : phone(c);
        assertEquals(PacesetterStatus.APPLIED, flow.apply().status());
    }

    @Test
    void 접속_실패는_모니터가_꽂힌_동안_세_번까지_다시_건다() {
        assertEquals(5_000, PacesetterFlow.retryDelay(PacesetterStatus.NO_PORT, true, 0));
        assertEquals(15_000, PacesetterFlow.retryDelay(PacesetterStatus.FAILED, true, 1));
        assertEquals(30_000, PacesetterFlow.retryDelay(PacesetterStatus.NO_PORT, true, 2));
        assertEquals(-1, PacesetterFlow.retryDelay(PacesetterStatus.NO_PORT, true, 3));
        assertEquals(-1, PacesetterFlow.retryDelay(PacesetterStatus.NO_PORT, false, 0));
        assertEquals(-1, PacesetterFlow.retryDelay(PacesetterStatus.NOT_PAIRED, true, 0));
        assertEquals(-1, PacesetterFlow.retryDelay(PacesetterStatus.APPLIED, true, 0));
    }

    @Test
    void SF_에_외부_화면이_없으면_걸지_않는다() {
        ports.last = 37123;
        adb.respond = c -> c.endsWith("--displays") ? PhoneLink.Run.ok(DISPLAYS.substring(0, DISPLAYS.indexOf("Display " + MONITOR))) : phone(c);
        assertEquals(PacesetterStatus.NO_MONITOR, flow.apply().status());
        assertFalse(adb.calls.stream().anyMatch(c -> c.contains("sfdo")));
    }

    @Test
    void sfdo_가_없으면_안_됨이고_service_call_은_하지_않는다() {
        // service call SurfaceFlingerAIDL 81 은 삼성이 메서드를 끼워 넣었으면 다른 메서드를 부른다
        ports.last = 37123;
        adb.respond = c -> c.contains("sfdo") ? new PhoneLink.Run(127, "/system/bin/sh: sfdo: inaccessible or not found\n", false) : phone(c);
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals(PacesetterStatus.UNSUPPORTED, o.status());
        assertTrue(o.detail().contains("sfdo"), o.detail());
        assertFalse(adb.calls.stream().anyMatch(c -> c.contains("service call")));
    }

    @Test
    void sfdo_가_거절하면_실패와_그_말() {
        ports.last = 37123;
        adb.respond = c -> c.contains("sfdo") ? PhoneLink.Run.ok("forcePacesetter: Operation failed: Status(-8, EX_SERVICE_SPECIFIC)\n") : phone(c);
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals(PacesetterStatus.FAILED, o.status());
        assertTrue(o.detail().contains("Operation failed"), o.detail());
    }

    @Test
    void 걸었는데_기준이_그대로_폰이면_한_번_더_보고_무시됨() {
        ports.last = 37123;
        adb.respond = c -> c.endsWith("--scheduler") ? PhoneLink.Run.ok(scheduler(PHONE, MONITOR)) : phone(c);
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals(PacesetterStatus.IGNORED, o.status());
        assertEquals(2, adb.calls.stream().filter(c -> c.endsWith("--scheduler")).count());
        assertEquals(List.of(PacesetterFlow.VERIFY_PAUSE_MS), adb.pauses);
        assertTrue(o.detail().contains("기준 " + PHONE), o.detail());
    }

    @Test
    void 두번째_확인에서_모니터면_걸림() {
        ports.last = 37123;
        Deque<String> answers = new ArrayDeque<>(List.of(scheduler(PHONE, MONITOR), scheduler(MONITOR, MONITOR)));
        adb.respond = c -> c.endsWith("--scheduler") ? PhoneLink.Run.ok(answers.pop()) : phone(c);
        assertEquals(PacesetterStatus.APPLIED, flow.apply().status());
    }

    @Test
    void adb_가_오류를_내면_실패() {
        ports.last = 37123;
        adb.respond = c -> c.endsWith("--displays") ? new PhoneLink.Run(1, "error: device offline\n", false) : phone(c);
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals(PacesetterStatus.FAILED, o.status());
        assertTrue(o.detail().contains("device offline"), o.detail());
        assertEquals(1, adb.stops);
    }

    @Test
    void 서버를_못_띄우면_실패() {
        adb.serverFails = true;
        PacesetterFlow.Outcome o = flow.apply();
        assertEquals(PacesetterStatus.FAILED, o.status());
        assertEquals("adb 서버를 시작할 수 없습니다: adb 서버가 5초 안에 시작되지 않음", o.detail());
        assertEquals(List.of(), adb.calls);
    }

    @Test
    void 끄면_강제를_풀고_확인한다() {
        ports.last = 37123;
        adb.respond = c -> c.endsWith("--scheduler") ? PhoneLink.Run.ok(scheduler(PHONE, "nullopt")) : phone(c);
        PacesetterFlow.Outcome o = flow.reset();
        assertEquals(PacesetterStatus.OFF, o.status());
        assertTrue(adb.calls.contains("-s 127.0.0.1:37123 shell sfdo reset-forced-pacesetter"));
        assertFalse(adb.calls.stream().anyMatch(c -> c.contains("force-pacesetter")));
        assertTrue(o.detail().contains("강제 없음"), o.detail());
    }

    @Test
    void 모니터를_뺀_뒤_SF_에_강제_지정이_남았으면_푼다() {
        // #383: SF 는 화면이 빠져도 강제 지정을 지우지 않는다. Pocketop 이 건 것을 기억하지 않고 SF 를 읽어 정한다
        ports.last = 37123;
        adb.respond = c -> c.endsWith("--scheduler") && !adb.calls.contains("-s 127.0.0.1:37123 shell sfdo reset-forced-pacesetter")
                ? PhoneLink.Run.ok(scheduler(MONITOR, MONITOR))
                : c.endsWith("--scheduler") ? PhoneLink.Run.ok(scheduler(PHONE, "nullopt")) : phone(c);
        PacesetterFlow.Outcome o = flow.release();
        assertEquals(PacesetterStatus.OFF, o.status());
        assertTrue(adb.calls.contains("-s 127.0.0.1:37123 shell sfdo reset-forced-pacesetter"));
        assertTrue(o.detail().contains("강제 없음"), o.detail());
    }

    @Test
    void 모니터를_뺀_뒤_강제_지정이_없으면_건드리지_않는다() {
        ports.last = 37123;
        adb.respond = c -> c.endsWith("--scheduler") ? PhoneLink.Run.ok(scheduler(PHONE, "nullopt")) : phone(c);
        PacesetterFlow.Outcome o = flow.release();
        assertEquals(PacesetterStatus.OFF, o.status());
        assertFalse(adb.calls.stream().anyMatch(c -> c.contains("sfdo")), adb.calls.toString());
        assertTrue(o.detail().startsWith("해제할 강제 지정 없음"), o.detail());
    }

    @Test
    void 페어링_성공_코드는_기록에_남기지_않는다() {
        adb.respond = c -> PhoneLink.Run.ok("Successfully paired to 127.0.0.1:41235 [guid=adb-R5CX12345-AbCdEf]\n");
        PacesetterFlow.Outcome o = flow.pair(41235, "123456");
        assertEquals(PacesetterStatus.PAIRED, o.status());
        assertEquals(List.of("pair 127.0.0.1:41235 123456"), adb.calls);
        assertFalse(String.join("\n", o.trace()).contains("123456"), "페어링 코드가 로그에 새지 않게");
        assertEquals(1, adb.stops);
    }

    @Test
    void 코드가_틀리면_페어링_필요와_이유() {
        adb.respond = c -> PhoneLink.Run.ok("Failed: Wrong password or connection was dropped.\n");
        PacesetterFlow.Outcome o = flow.pair(41235, "654321");
        assertEquals(PacesetterStatus.NOT_PAIRED, o.status());
        assertTrue(o.detail().contains("코드"), o.detail());
    }

    @Test
    void 페어링이_끊기면_adb_의_글_대신_할_일을_보이고_원문은_기록에() {
        // 12-13 S24U: 닫힌 페어링 창의 포트에 붙었을 때
        adb.respond = c -> new PhoneLink.Run(1, "error: protocol fault (couldn't read status message): Success\n", false);
        PacesetterFlow.Outcome o = flow.pair(41235, "123456");
        assertEquals(PacesetterStatus.NOT_PAIRED, o.status());
        assertFalse(o.detail().contains("protocol"), o.detail());
        assertTrue(o.detail().contains("페어링 창을 다시 열고 새 코드"), o.detail());
        assertTrue(String.join("\n", o.trace()).contains("protocol fault"), o.trace().toString());
    }

    @Test
    void 걸기_전에_막는_것의_순서() {
        PacesetterFlow.Conditions all = new PacesetterFlow.Conditions(true, true, true, true, true);
        assertNull(PacesetterFlow.applyBlocker(null, all));
        assertEquals(PacesetterStatus.OFF, PacesetterFlow.applyBlocker(PacesetterStatus.OFF, all));
        assertNull(PacesetterFlow.turnedOff(true, true));
        assertEquals(PacesetterStatus.OFF, PacesetterFlow.turnedOff(false, true));
        assertEquals(PacesetterStatus.NOT_USED, PacesetterFlow.turnedOff(true, false), "무선 디버깅을 쓰지 않는다 (#18)");
        assertEquals(PacesetterStatus.NOT_USED, PacesetterFlow.turnedOff(false, false));
        assertEquals(PacesetterStatus.NO_GUEST, PacesetterFlow.applyBlocker(null, new PacesetterFlow.Conditions(false, false, false, false, false)));
        assertEquals(PacesetterStatus.NOT_PAIRED, PacesetterFlow.applyBlocker(null, new PacesetterFlow.Conditions(true, false, true, true, true)));
        assertEquals(PacesetterStatus.NOT_PAIRED, PacesetterFlow.applyBlocker(null, new PacesetterFlow.Conditions(true, true, false, true, true)));
        // 모니터가 없으면 무선 디버깅이 꺼져 있어도 조르지 않는다
        assertEquals(PacesetterStatus.NO_MONITOR, PacesetterFlow.applyBlocker(null, new PacesetterFlow.Conditions(true, true, true, false, false)));
        assertEquals(PacesetterStatus.WIRELESS_OFF, PacesetterFlow.applyBlocker(null, new PacesetterFlow.Conditions(true, true, true, true, false)));
    }

    @Test
    void 우분투가_깔리면_없어서_못_걸던_때만_다시_본다() {
        assertTrue(PacesetterFlow.guestArrived(PacesetterStatus.NO_GUEST, true));
        assertFalse(PacesetterFlow.guestArrived(PacesetterStatus.NO_GUEST, false), "아직 까는 중");
        for (PacesetterStatus s : PacesetterStatus.values())
            if (s != PacesetterStatus.NO_GUEST) assertFalse(PacesetterFlow.guestArrived(s, true), s + ": 다시 깔아도 걸린 것을 건드리지 않는다");
    }

    @Test
    void 풀기는_모니터가_있고_붙을_수_있을_때만() {
        assertTrue(PacesetterFlow.canReset(new PacesetterFlow.Conditions(true, true, true, true, true)));
        // 모니터가 없으면 끌 때 풀 일이 없다: 뺄 때 풀었다 (canRelease)
        assertFalse(PacesetterFlow.canReset(new PacesetterFlow.Conditions(true, true, true, false, true)));
        assertFalse(PacesetterFlow.canReset(new PacesetterFlow.Conditions(true, true, true, true, false)));
        assertFalse(PacesetterFlow.canReset(new PacesetterFlow.Conditions(true, true, false, true, true)));
    }

    @Test
    void 모니터를_뺀_뒤의_풀기는_모니터를_보지_않는다() {
        // #383: SF 는 화면이 빠져도 강제 지정을 지우지 않아 뽑은 모니터가 기준 화면으로 남는다
        assertTrue(PacesetterFlow.canRelease(new PacesetterFlow.Conditions(true, true, true, false, true)));
        assertFalse(PacesetterFlow.canRelease(new PacesetterFlow.Conditions(true, true, true, false, false)), "무선 디버깅이 꺼졌으면 못 붙는다");
        assertFalse(PacesetterFlow.canRelease(new PacesetterFlow.Conditions(true, true, false, false, true)));
        assertFalse(PacesetterFlow.canRelease(new PacesetterFlow.Conditions(false, false, false, false, true)));
    }

    // ================= 일꾼 상주 (ADR-0073) =================
    /** 가짜 일꾼 상주: 부탁을 적고 respond 가 답한다. reached 가 false 면 닿지 않는다 */
    static class FakeResident implements PacesetterFlow.Resident {
        boolean alive = true, reached = true;
        final List<String> asked = new ArrayList<>();
        Function<io.github.gjaku1031.pocketop.shellworker.WorkerRequest, String> respond = r -> {
            switch (r.verb()) {
                case DISPLAYS: return DISPLAYS;
                case SCHEDULER: return scheduler(MONITOR, MONITOR);
                case FORCE: return OK;
                case RESET: return "resetForcedPacesetter: Operation successful!\n";
                case WHO: return "/a.apk";   // 내리기 전에 살아 있는지 다시 묻는다
                default: throw new AssertionError("기준 화면은 이 일을 맡기지 않는다: " + r.verb());
            }
        };
        final List<Long> pauses = new ArrayList<>();
        @Override public boolean alive() { return alive; }
        @Override public void pause(long ms) { pauses.add(ms); }
        @Override public io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply call(io.github.gjaku1031.pocketop.shellworker.WorkerRequest r) {
            asked.add(r.line());
            if (!reached) alive = false;   // ShellWorker 처럼: 닿지 않으면 없다고 본다
            return reached ? new io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply(true, 0, respond.apply(r), null)
                    : new io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply(false, 0, "", "닿지 못함");
        }
    }

    private final FakeResident resident = new FakeResident();
    private final PacesetterFlow withResident = new PacesetterFlow(new PhoneLink(new AdbCommands(SOCK), adb, ports, new PhoneLink.Host() {
        @Override public void later(long ms, Runnable r) { r.run(); }
        @Override public void log(String line) { }
    }), resident);

    @Test
    void 상주가_살아_있으면_무선_디버깅에_붙지_않고_건다() {
        PacesetterFlow.Outcome o = withResident.apply();
        assertEquals(PacesetterStatus.APPLIED, o.status());
        assertEquals(List.of("displays", "force " + MONITOR, "scheduler"), resident.asked);
        assertEquals(List.of(), adb.calls, "adb 서버도 띄우지 않는다");
        assertEquals(0, adb.starts);
        assertEquals(PacesetterFlow.BY_RESIDENT, o.trace().get(0));
        assertTrue(o.detail().contains("DELL S2725DC"), o.detail());
    }

    @Test
    void 상주에_닿지_않으면_예전처럼_셸_길() {
        resident.reached = false;
        ports.last = 37123;
        adb.respond = this::phone;
        PacesetterFlow.Outcome o = withResident.apply();
        assertEquals(PacesetterStatus.APPLIED, o.status());
        assertEquals(List.of("displays"), resident.asked, "첫 부탁에서 닿지 않음을 안다");
        assertTrue(adb.calls.contains("-s 127.0.0.1:37123 shell sfdo force-pacesetter " + MONITOR), adb.calls.toString());
    }

    @Test
    void 상주가_없다고_보면_묻지도_않는다() {
        resident.alive = false;
        ports.last = 37123;
        adb.respond = this::phone;
        assertEquals(PacesetterStatus.APPLIED, withResident.apply().status());
        assertEquals(List.of(), resident.asked);
    }

    @Test
    void 뺀_뒤_남은_강제_지정은_상주가_푼다() {
        // #383: 무선 디버깅이 꺼진 뒤에도 상주가 살아 있으면 푼다
        PacesetterFlow.Outcome o = withResident.release();
        assertEquals(PacesetterStatus.OFF, o.status());
        assertEquals(List.of("scheduler", "reset", "scheduler"), resident.asked);
        assertEquals(List.of(), adb.calls);
        assertTrue(PacesetterFlow.canRelease(new PacesetterFlow.Conditions(false, false, false, false, false, true)));
    }

    @Test
    void 상주가_sfdo_가_없다고_하면_지원_안_됨() {
        resident.respond = r -> r.verb() == io.github.gjaku1031.pocketop.shellworker.WorkerVerb.DISPLAYS ? DISPLAYS : "sfdo: inaccessible or not found\n";
        assertEquals(PacesetterStatus.UNSUPPORTED, withResident.apply().status());
    }

    @Test
    void 상주가_살아_있으면_셸_길의_조건을_보지_않는다() {
        PacesetterFlow.Conditions noShell = new PacesetterFlow.Conditions(false, false, false, true, false, true);
        assertNull(PacesetterFlow.applyBlocker(null, noShell));
        assertEquals(PacesetterStatus.NO_MONITOR, PacesetterFlow.applyBlocker(null, new PacesetterFlow.Conditions(false, false, false, false, false, true)));
        assertEquals(PacesetterStatus.OFF, PacesetterFlow.applyBlocker(PacesetterStatus.OFF, noShell), "사람이 끈 것이 먼저");
        assertTrue(PacesetterFlow.canReset(noShell));
    }

    @Test
    void 중간_부탁에서_상주가_사라지면_셸_길로_처음부터() {
        FakeResident dying = new FakeResident() {
            @Override public io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply call(io.github.gjaku1031.pocketop.shellworker.WorkerRequest r) {
                asked.add(r.line());
                return r.verb() == io.github.gjaku1031.pocketop.shellworker.WorkerVerb.FORCE
                        ? new io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply(false, 0, "", "닿지 못함")
                        : new io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply(true, 0, DISPLAYS, null);
            }
        };
        PacesetterFlow f = new PacesetterFlow(new PhoneLink(new AdbCommands(SOCK), adb, ports, new PhoneLink.Host() {
            @Override public void later(long ms, Runnable r) { r.run(); }
            @Override public void log(String line) { }
        }), dying);
        ports.last = 37123;
        adb.respond = this::phone;
        PacesetterFlow.Outcome o = f.apply();
        assertEquals(PacesetterStatus.APPLIED, o.status());
        assertEquals(List.of("displays", "force " + MONITOR), dying.asked);
        assertEquals(List.of(
                "connect 127.0.0.1:37123",
                "-s 127.0.0.1:37123 wait-for-device",
                "-s 127.0.0.1:37123 shell dumpsys SurfaceFlinger --displays",
                "-s 127.0.0.1:37123 shell sfdo force-pacesetter " + MONITOR,
                "-s 127.0.0.1:37123 shell dumpsys SurfaceFlinger --scheduler"), adb.calls, "화면 찾기부터 다시");
    }

    @Test
    void 쓰기를_끄면_상주로_강제_지정을_푼_뒤에_상주를_내린다() {
        // 리뷰 B1: 무선 디버깅이 꺼진 채 상주가 건 지정은 상주만 풀 수 있다. 내리기가 앞서면 남는다
        resident.respond = r -> {
            switch (r.verb()) {
                case SCHEDULER: return scheduler(MONITOR, MONITOR);
                case RESET: return "resetForcedPacesetter: Operation successful!\n";
                default: throw new AssertionError(r.verb().toString());
            }
        };
        String line = withResident.releaseThenQuit(false, false, () -> { resident.asked.add("(quit)"); return "끝냄"; }).line();
        assertEquals(List.of("scheduler", "reset", "scheduler", "(quit)"), resident.asked, "보고, 풀고, 풀렸는지 본 뒤에 내린다");
        assertEquals(List.of(), adb.calls, "셸 길로는 붙지 않는다");
        assertTrue(line.endsWith("끝냄"), line);
    }

    @Test
    void 쓰기를_끌_때_상주에_닿지_않으면_셸로_가지_않고_내리기만() {
        resident.reached = false;
        ports.last = 37123;
        adb.respond = this::phone;
        List<String> quit = new ArrayList<>();
        withResident.releaseThenQuit(false, true, () -> { quit.add("quit"); return "없음"; });
        assertEquals(List.of(), adb.calls);
        assertEquals(0, adb.starts);
        assertEquals(List.of("quit"), quit);
    }

    @Test
    void 종료_때는_상주에_닿지_않으면_셸로_푼_뒤에_내린다() {
        resident.reached = false;
        ports.last = 37123;
        adb.respond = c -> c.endsWith("--scheduler") && adb.calls.stream().noneMatch(x -> x.endsWith("reset-forced-pacesetter"))
                ? PhoneLink.Run.ok(scheduler(MONITOR, MONITOR)) : c.endsWith("--scheduler") ? PhoneLink.Run.ok(scheduler(PHONE, null)) : phone(c);
        List<String> order = new ArrayList<>();
        withResident.releaseThenQuit(true, true, () -> { order.add("quit after " + adb.calls.size()); return "끝냄"; });
        assertTrue(adb.calls.contains("-s 127.0.0.1:37123 shell sfdo reset-forced-pacesetter"), adb.calls.toString());
        assertEquals(List.of("quit after " + adb.calls.size()), order, "풀기를 다 한 뒤에");
    }

    @Test
    void 종료_때_셸_조건이_없고_상주도_없으면_내리기만() {
        resident.alive = false;
        List<String> quit = new ArrayList<>();
        withResident.releaseThenQuit(true, false, () -> { quit.add("quit"); return "없음"; });
        assertEquals(List.of(), adb.calls);
        assertEquals(List.of("quit"), quit);
    }

    // ================= 리뷰 다시 확인 A1: "모름" 을 "없음" 으로 읽지 않는다 =================
    private static io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply busy() {
        return new io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply(true, 0, "", io.github.gjaku1031.pocketop.shellworker.WorkerDoor.BUSY);
    }

    /** 처음 n 번은 바쁘다고 하고 그 뒤로는 FakeResident 처럼 답하는 상주 */
    private static FakeResident busyFirst(int n) {
        return new FakeResident() {
            int left = n;
            @Override public io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply call(io.github.gjaku1031.pocketop.shellworker.WorkerRequest r) {
                if (left > 0) { left--; asked.add(r.line() + " (바쁨)"); return busy(); }
                return super.call(r);
            }
        };
    }

    private PacesetterFlow flowWith(FakeResident r) {
        return new PacesetterFlow(new PhoneLink(new AdbCommands(SOCK), adb, ports, new PhoneLink.Host() {
            @Override public void later(long ms, Runnable x) { x.run(); }
            @Override public void log(String line) { }
        }), r);
    }

    @Test
    void 상주가_한_번_바쁘면_쉬었다가_다시_묻고_푼다() {
        FakeResident r = busyFirst(1);
        List<String> quit = new ArrayList<>();
        flowWith(r).releaseThenQuit(false, false, () -> { quit.add("quit"); return "끝냄"; });
        assertEquals(List.of("scheduler (바쁨)", "scheduler", "reset", "scheduler"), r.asked);
        assertEquals(List.of(PacesetterFlow.BUSY_RETRY_MS), r.pauses);
        assertEquals(List.of("quit"), quit, "풀린 것을 본 뒤에 내린다");
    }

    @Test
    void 상주가_계속_바쁘고_셸도_못_쓰면_풀렸는지_모르니_내리지_않는다() {
        FakeResident r = busyFirst(Integer.MAX_VALUE);
        List<String> quit = new ArrayList<>();
        String line = flowWith(r).releaseThenQuit(false, false, () -> { quit.add("quit"); return "끝냄"; }).line();
        assertEquals(List.of(), quit, "모름을 없음으로 읽고 내리면 지정이 재부팅까지 남는다");
        assertTrue(line.contains("내리지 않음"), line);
        assertEquals(List.of(), adb.calls);
    }

    @Test
    void 상주가_계속_바쁘면_셸을_써도_될_때_셸로_풀고_내린다() {
        FakeResident r = busyFirst(Integer.MAX_VALUE);
        ports.last = 37123;
        adb.respond = c -> c.endsWith("--scheduler") && adb.calls.stream().noneMatch(x -> x.endsWith("reset-forced-pacesetter"))
                ? PhoneLink.Run.ok(scheduler(MONITOR, MONITOR)) : c.endsWith("--scheduler") ? PhoneLink.Run.ok(scheduler(PHONE, null)) : phone(c);
        List<String> quit = new ArrayList<>();
        flowWith(r).releaseThenQuit(true, true, () -> { quit.add("quit"); return "끝냄"; });
        assertTrue(adb.calls.contains("-s 127.0.0.1:37123 shell sfdo reset-forced-pacesetter"), adb.calls.toString());
        assertEquals(List.of("quit"), quit);
    }

    @Test
    void 상주가_강제_지정을_읽지_못하면_없음이_아니다() {
        // 상주가 거절(횟수 넘음 등)하면 실패한 Run 이다. 예전에는 빈 덤프로 읽어 "강제 없음" 이 됐다
        resident.respond = r -> { throw new AssertionError(); };
        FakeResident refusing = new FakeResident() {
            @Override public io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply call(io.github.gjaku1031.pocketop.shellworker.WorkerRequest r) {
                asked.add(r.line());
                return new io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply(true, 0, "", io.github.gjaku1031.pocketop.shellworker.WorkerDoor.LIMIT);
            }
        };
        PacesetterFlow f = flowWith(refusing);
        PacesetterFlow.Outcome o = f.release();
        assertEquals(PacesetterStatus.FAILED, o.status());
        assertFalse(PacesetterFlow.settled(o));
        List<String> quit = new ArrayList<>();
        f.releaseThenQuit(false, false, () -> { quit.add("quit"); return ""; });
        assertEquals(List.of(), quit);
    }

    @Test
    void 걸기에서도_바쁘면_한_번_다시_묻는다() {
        FakeResident r = busyFirst(1);
        assertEquals(PacesetterStatus.APPLIED, flowWith(r).apply().status());
        assertEquals("displays (바쁨)", r.asked.get(0));
        assertEquals(List.of(), adb.calls);
    }

    @Test
    void 풀렸다는_것의_확인() {
        assertFalse(PacesetterFlow.settled(null));
        assertTrue(PacesetterFlow.settled(new PacesetterFlow.Outcome(PacesetterStatus.OFF, null, List.of(), 0)));
        assertFalse(PacesetterFlow.settled(new PacesetterFlow.Outcome(PacesetterStatus.NO_PORT, null, List.of(), 0)));
    }

    @Test
    void 내리기_전에는_상주가_없다고_봐도_한_번_다시_묻는다() {
        // '쓰기' 끔 길도 종료 길처럼: 바쁨이 잇달아 "없음" 으로 내려간 직후라도 상주로 푼다
        FakeResident r = new FakeResident() {
            @Override public io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply call(io.github.gjaku1031.pocketop.shellworker.WorkerRequest q) {
                if (q.verb() == io.github.gjaku1031.pocketop.shellworker.WorkerVerb.WHO) { asked.add("who"); alive = true; return new io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply(true, 0, "/a.apk", null); }
                return super.call(q);
            }
        };
        r.alive = false;
        List<String> quit = new ArrayList<>();
        flowWith(r).releaseThenQuit(false, false, () -> { quit.add("quit"); return ""; });
        assertEquals(List.of("who", "scheduler", "reset", "scheduler"), r.asked);
        assertEquals(List.of("quit"), quit);
    }

    @Test
    void 상주를_남겼는지를_돌려주고_쓰기를_꺼도_다음에_찾아_푼다() {
        // 리뷰 셋째 확인 2: 쓰기가 꺼져 있으면 다시 시작한 뒤 상주가 "살아 있다" 가 오르지 않는다. 남겨 둔 표시로 찾는다
        assertTrue(flowWith(busyFirst(Integer.MAX_VALUE)).releaseThenQuit(false, false, () -> "끝냄").left());
        assertFalse(flowWith(new FakeResident()).releaseThenQuit(false, false, () -> "끝냄").left());
        assertTrue(PacesetterFlow.retireLeftover(false, true, false), "다시 시작한 뒤: 살아 있다고 몰라도 표시가 있으면");
        assertTrue(PacesetterFlow.retireLeftover(false, false, true));
        assertFalse(PacesetterFlow.retireLeftover(false, false, false));
        assertFalse(PacesetterFlow.retireLeftover(true, true, true), "쓰기가 켜져 있으면 보통 길(release)이 상주로 푼다");
    }
}
