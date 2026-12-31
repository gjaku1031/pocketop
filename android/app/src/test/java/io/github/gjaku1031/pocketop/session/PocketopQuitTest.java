package io.github.gjaku1031.pocketop.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** 종료 타일 (#496): 끄는 순서(문라이트는 adb 일과 동시에), 단계별 시간 로그, 긴 일이 돌면 막기, 두 번 눌러도 한 번 */
class PocketopQuitTest {
    /** 한 일을 차례대로 적는 가짜 기기 (문라이트는 다른 스레드에서 돌 수 있어 목록은 동기화) */
    static class FakeDevice implements PocketopQuit.Device {
        final List<String> did = java.util.Collections.synchronizedList(new ArrayList<>());
        final List<String> logs = java.util.Collections.synchronizedList(new ArrayList<>());
        String longWork;
        PocketopQuit.Step fails;
        /**
         * 동시에 도는지 보는 시험 (null = 보지 않음): 기준 화면은 문라이트가 시작하기를, 문라이트는 기준 화면이 끝나기를 서로 기다린다.
         * 둘이 동시에 돌 때만 둘 다 기다림을 채운다 (어느 쪽이 먼저 줄 서든 한쪽이 포기한다)
         */
        CountDownLatch moonWaitsFor, moonStarted;
        volatile boolean gaveUp;

        @Override public String longWork() { return longWork; }
        @Override public void markOff() { did.add("markOff"); }
        @Override public String run(PocketopQuit.Step s) throws Exception {
            if (s == PocketopQuit.Step.MOONLIGHT && moonWaitsFor != null) {
                moonStarted.countDown();
                if (!moonWaitsFor.await(3, TimeUnit.SECONDS)) gaveUp = true;
            }
            if (s == PocketopQuit.Step.PACESETTER && moonStarted != null && !moonStarted.await(3, TimeUnit.SECONDS)) gaveUp = true;
            did.add(s.name());
            if (s == PocketopQuit.Step.PACESETTER && moonWaitsFor != null) moonWaitsFor.countDown();
            if (s == fails) throw new IllegalStateException("시험 실패");
            return "됨";
        }
        @Override public void awaitGuestExit(long ms) { did.add("wait " + ms); }
        @Override public void log(String line) { logs.add(line); }
        @Override public void failed(String line, Exception e) { did.add("failed " + e.getMessage()); logs.add(line); }
    }

    private final FakeDevice device = new FakeDevice();
    /** 뒷 스레드 대신 바로 돌린다 (문라이트도 그 자리에서 먼저) */
    private final PocketopQuit quit = new PocketopQuit(device, Runnable::run);

    @Test
    void 꺼둠_표시부터_하고_adb_가_필요한_일을_게스트보다_먼저_끈다() {
        assertNull(quit.press(true));
        // 문라이트는 경주·기준 화면과 함께 돌기 시작하고(여기선 바로 돈다), 데스크탑을 끄기 전에 합친다
        assertEquals(List.of("markOff", "MOONLIGHT", "RACE", "PACESETTER", "DESKTOP", "GUEST_TERM", "wait 3000", "GUEST_KILL",
                "WIRELESS_OFF", "NOTIFICATIONS", "WATCHDOG", "UPDATE", "TASK", "PROCESS"), device.did);
    }

    /** 우분투가 가상 머신인 판 */
    private static final class MachineDevice extends FakeDevice {
        boolean stuck;

        @Override public String guestOff() throws Exception {
            did.add("guestOff");
            if (stuck) throw new java.io.IOException("꺼지지 않음");
            return "OFF";
        }
    }

    @Test
    void 우분투가_가상_머신이면_앱의_프로세스에_시그널을_보내기_전에_끈다() {
        MachineDevice machine = new MachineDevice();
        new PocketopQuit(machine, Runnable::run).press(true);
        assertEquals(List.of("markOff", "MOONLIGHT", "RACE", "PACESETTER", "DESKTOP", "guestOff", "GUEST_TERM", "wait 3000", "GUEST_KILL",
                "WIRELESS_OFF", "NOTIFICATIONS", "WATCHDOG", "UPDATE", "TASK", "PROCESS"), machine.did);
        assertTrue(machine.logs.stream().anyMatch(l -> l.matches("종료 우분투 끄기 → OFF \\(\\d+ms, 누른 뒤 \\d+ms\\)")), "" + machine.logs);
    }

    @Test
    void 가상_머신이_꺼지지_않아도_남기고_끝까지_끈다() {
        MachineDevice machine = new MachineDevice();
        machine.stuck = true;
        new PocketopQuit(machine, Runnable::run).press(true);
        assertEquals(List.of("guestOff", "failed 꺼지지 않음", "GUEST_TERM"), machine.did.subList(5, 8));
        assertEquals("PROCESS", machine.did.get(machine.did.size() - 1));
    }

    @Test
    void 따로_끌_것이_없는_판은_로그도_남기지_않는다() {
        quit.press(true);
        assertTrue(device.logs.stream().noneMatch(l -> l.contains("우분투 끄기")), "" + device.logs);
    }

    @Test
    void 문라이트는_경주_기준_화면과_동시에_돌고_데스크탑_전에_끝난다() {
        // 10초 조건 (#496 리뷰): adb 가 필요 없는 문라이트(PC 의 답 기다림)를 adb 일 뒤에 줄 세우지 않는다.
        // 기준 화면(adb)이 도는 동안 문라이트도 돌고 있어야 한다
        device.moonWaitsFor = new CountDownLatch(1);
        device.moonStarted = new CountDownLatch(1);
        PocketopQuit threaded = new PocketopQuit(device, r -> new Thread(r, "시험").start());
        assertNull(threaded.press(false));
        long until = System.currentTimeMillis() + 10_000;
        while (!device.did.contains("PROCESS") && System.currentTimeMillis() < until) Thread.onSpinWait();
        assertFalse(device.gaveUp, "문라이트와 기준 화면이 동시에 돌지 않았다: " + device.did);
        assertTrue(device.did.indexOf("MOONLIGHT") < device.did.indexOf("DESKTOP"), "데스크탑을 끄기 전에 문라이트를 합친다: " + device.did);
    }

    @Test
    void 단계마다_걸린_시간과_누른_뒤_시간을_로그에_남긴다() {
        // 실기 때 단계별 상한을 정하는 근거 (#496 리뷰)
        quit.press(true);
        for (PocketopQuit.Step s : PocketopQuit.Step.values()) {
            String line = device.logs.stream().filter(l -> l.startsWith("종료 " + s.text + " →")).findFirst().orElse(null);
            assertTrue(line != null && line.matches(".* \\(\\d+ms, 누른 뒤 \\d+ms\\)"), s + ": " + line);
        }
    }

    @Test
    void 시험용은_무선_디버깅만_끄지_않는다() {
        // VM 의 adb 가 끊기지 않게 (#496 기술 결정)
        assertNull(quit.press(false));
        assertEquals(List.of("markOff", "MOONLIGHT", "RACE", "PACESETTER", "DESKTOP", "GUEST_TERM", "wait 3000", "GUEST_KILL",
                "NOTIFICATIONS", "WATCHDOG", "UPDATE", "TASK", "PROCESS"), device.did);
    }

    @Test
    void 한_단계가_실패해도_끝까지_간다() {
        device.fails = PocketopQuit.Step.PACESETTER;
        quit.press(true);
        assertEquals("PROCESS", device.did.get(device.did.size() - 1));
        assertTrue(device.did.contains("MOONLIGHT"));
        assertEquals(device.did.indexOf("PACESETTER") + 1, device.did.indexOf("failed 시험 실패"), "실패는 로그로 남기고 다음으로");
    }

    @Test
    void 긴_일이_돌면_아무것도_끄지_않고_머리줄_글() {
        device.longWork = "우분투 설치";
        assertEquals("우분투 설치 중 — 끝난 뒤 다시 누르기", quit.press(true));
        assertEquals(List.of(), device.did, "꺼둠 표시도 하지 않는다");
    }

    @Test
    void 끄는_중에_또_누르면_한_번만() {
        List<Runnable> later = new ArrayList<>();
        PocketopQuit slow = new PocketopQuit(device, later::add);
        assertNull(slow.press(true));
        assertNull(slow.press(true));
        assertEquals(1, later.size(), "두 번째 누름은 새로 시작하지 않는다");
    }

    // ================= 게스트 프로세스 고르기 =================
    private static final int POCKETOP = 10345;
    private final List<PocketopQuit.Proc> procs = List.of(
            new PocketopQuit.Proc(100, POCKETOP, "io.github.gjaku1031.pocketop", false),            // 나 (메인 프로세스)
            new PocketopQuit.Proc(200, POCKETOP, "io.github.gjaku1031.pocketop:wayland", false),    // 컴포지터: 제가 데스크탑을 내리고 내려간다
            new PocketopQuit.Proc(300, POCKETOP, "/data/data/io.github.gjaku1031.pocketop/files/linuxfs/lib/ld-linux-aarch64.so.1", false),
            new PocketopQuit.Proc(301, POCKETOP, "bash", false),
            new PocketopQuit.Proc(400, 2000, "app_process", false),             // 셸 uid (경주 상주): Pocketop 이 시그널을 보낼 수 없다
            new PocketopQuit.Proc(500, 10200, "com.android.chrome", false));

    @Test
    void SIGTERM_은_같은_uid_의_게스트에만_나와_컴포지터는_뺀다() {
        assertEquals(List.of(300, 301), PocketopQuit.guests(procs, 100, POCKETOP, "io.github.gjaku1031.pocketop:wayland"));
    }

    @Test
    void SIGKILL_은_나만_빼고_같은_uid_전부() {
        assertEquals(List.of(200, 300, 301), PocketopQuit.guests(procs, 100, POCKETOP, null));
    }

    @Test
    void SIGTERM_이_막힌_것은_기다리지_않고_컴포지터는_기다린다() {
        List<PocketopQuit.Proc> all = List.of(
                new PocketopQuit.Proc(100, POCKETOP, "io.github.gjaku1031.pocketop", true),
                new PocketopQuit.Proc(200, POCKETOP, "io.github.gjaku1031.pocketop:wayland", true),
                new PocketopQuit.Proc(300, POCKETOP, "pulseaudio", true),
                new PocketopQuit.Proc(301, POCKETOP, "bash", false),
                new PocketopQuit.Proc(400, 2000, "app_process", false));
        assertEquals(List.of(200, 301), PocketopQuit.awaited(all, 100, POCKETOP, "io.github.gjaku1031.pocketop:wayland"));
        assertEquals(List.of(200, 300, 301), PocketopQuit.guests(all, 100, POCKETOP, null), "강제로 끝낼 때는 막힌 것도 고른다");
    }

    @Test
    void status_의_SigBlk_에서_SIGTERM_이_막혔는지() {
        assertTrue(PocketopQuit.deaf("Name:\tbash\nSigBlk:\t0000000000004000\nSigIgn:\t0000000000000000\n"));
        assertTrue(PocketopQuit.deaf("SigBlk:\tfffffffe7ffbfeff\n"));
        assertFalse(PocketopQuit.deaf("SigBlk:\t0000000000010200\nSigCgt:\t0000000000004000\n"), "처리기를 단 것은 막은 것이 아니다");
        assertFalse(PocketopQuit.deaf("Name:\tx\n"));
    }

    @Test
    void status_의_Uid_줄에서_실제_uid() {
        assertEquals(POCKETOP, PocketopQuit.uid("Name:\tbash\nUmask:\t0077\nUid:\t10345\t10345\t10345\t10345\nGid:\t10345\n"));
        assertEquals(-1, PocketopQuit.uid("Name:\tx\n"));
    }

    @Test void 기다리는_사이_화면을_다시_열면_내리고_다시_연다() {
        // 리뷰 셋째 확인 1: 꺼둠 표시는 화면이 열리면 풀린다. 그대로 내리면 사용자는 "열었는데 꺼짐" 을 본다
        org.junit.jupiter.api.Assertions.assertEquals(PocketopQuit.Last.KILL, PocketopQuit.last(true));
        org.junit.jupiter.api.Assertions.assertEquals(PocketopQuit.Last.REOPEN, PocketopQuit.last(false));
    }
}
