package io.github.gjaku1031.pocketop.session;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

/**
 * 종료 타일 (용어집): Pocketop 을 통째로 끈다. 확인 없이 바로, 순서는 adb(게스트 adb → 이 폰의 무선 디버깅, ADR-0025)가 필요한 일 먼저.
 * <ol>
 * <li>꺼둠 표시 ({@link PocketopOff}): 도중에 프로세스가 죽어도 감시 작업·재부팅·업데이트가 다시 띄우지 않게 맨 먼저.</li>
 * <li>연결 순간 경주 상주(셸 uid, ADR-0030) 내리기 → SF 기준 화면 풀기. 문라이트 끊기와 PC 세션 끝내기는 adb 가 필요 없어 이 둘과
 *     함께 돌고, 데스크탑을 끄기 전에 합친다 (PC 가 꺼져 답을 기다려도 전체가 늦지 않게).</li>
 * <li>데스크탑(:wayland) 정상 종료와 로컬 터미널 셸 멈춤 → 우분투가 가상 머신인 판이면 그것을 끄고 기다림({@link Device#guestOff}) → 게스트 프로세스 SIGTERM → {@value #GUEST_GRACE_MS}ms 안에 안 끝나면 SIGKILL.</li>
 * <li>무선 디버깅 끄기 (시험용 디버그 인텐트는 건너뜀: VM 의 adb 가 끊기지 않게).</li>
 * <li>Pocketop 알림 지우기 → 감시 작업 취소 → '나중에(종료 때)' 로 미룬 업데이트의 설치 확인 창 (화면이 있어야 뜬다) → 화면 닫기(finishAndRemoveTask) → 프로세스 내리기.</li>
 * </ol>
 * PocketopService 만 멈추면 프로세스 안 리스너(기준 화면·경주·메모리 몰아주기·명령 소켓)가 남는다: 끝까지 밟고 프로세스를 내린다.
 * 한 단계가 실패해도 다음 단계로 간다 (끄려고 누른 것이다). 긴 일(우분투 설치·예약한 명령의 일·Pocketop 백업)이 돌면 아무것도 끄지 않는다.
 * 안드로이드 클래스를 쓰지 않는다: 기기 일은 {@link Device} (진짜는 {@code screen.AndroidPocketopQuit}, 시험은 가짜).
 */
public final class PocketopQuit {
    /** 게스트 프로세스에 SIGTERM 을 보낸 뒤 SIGKILL 까지 기다리는 시간 (사용자 12-09 결정 '3초 뒤 강제로') */
    static final long GUEST_GRACE_MS = 3_000;

    /** 끄는 단계. 차례는 {@link #steps} */
    @NotShown("로그")
    public enum Step {
        RACE("연결 순간 경주 상주 내리기"),
        PACESETTER("기준 화면 풀기"),
        MOONLIGHT("문라이트 끊기·PC 세션 끝내기"),
        DESKTOP("데스크탑 끄기·로컬 터미널 셸 멈춤"),
        GUEST_TERM("게스트 프로세스 SIGTERM"),
        GUEST_KILL("남은 게스트 프로세스 SIGKILL"),
        WIRELESS_OFF("무선 디버깅 끄기"),
        NOTIFICATIONS("Pocketop 알림 지우기"),
        WATCHDOG("감시 작업 취소"),
        UPDATE("미룬 업데이트 설치"),
        TASK("화면 닫기"),
        PROCESS("프로세스 내리기");

        final String text;
        Step(String text) { this.text = text; }
    }

    /** 끄는 일을 실제로 하는 쪽 (진짜는 화면 층의 {@code screen.AndroidPocketopQuit}: 화면·서비스를 만진다, 시험은 가짜) */
    public interface Device {
        /**
         * 지금 도는 긴 일을 묻는다 (메인 스레드).
         *
         * @return 그 일의 이름 ('우분투 설치', 예약한 명령의 제목 …, 머리줄에 보인다). 없으면 null
         */
        String longWork();
        /** 꺼둠 표시를 남긴다 (디스크에 바로) */
        void markOff();
        /**
         * 그 단계를 한다 (뒷 스레드, 막혀도 된다).
         *
         * @param s 할 단계
         * @return 로그 한 줄 (무엇을 했는지)
         * @throws Exception 그 단계가 안 됐다. 부르는 쪽은 {@link #failed} 로 남기고 다음 단계로 간다
         */
        String run(Step s) throws Exception;
        /**
         * 앱의 프로세스들에 시그널을 보내기 전에 우분투를 끄고 기다린다. 가상 머신을 쥔 프로세스도 같은 uid 라 그 시그널을 받는다: 먼저 끄지 않으면
         * 전원이 끊긴다. 한도는 끄는 쪽이 둔다.
         *
         * @return 로그 한 줄. 따로 끌 것이 없는 판이면 null (로그도 남기지 않는다)
         * @throws Exception 꺼진 것을 보지 못했다. {@link #failed} 로 남기고 다음 단계로 간다
         */
        default String guestOff() throws Exception { return null; }
        /**
         * 게스트 프로세스가 끝나기를 기다린다 ({@link PocketopQuit#awaited}).
         *
         * @param ms 길어야 이만큼 (ms)
         * @throws InterruptedException 기다리다 끊겼다
         */
        void awaitGuestExit(long ms) throws InterruptedException;
        /**
         * 앱 로그에 한 줄 남긴다.
         *
         * @param line 남길 줄 (화면에 보이지 않는다)
         */
        void log(@NotShown("로그") String line);
        /**
         * 한 단계의 실패를 남긴다 (예외는 로그에만).
         *
         * @param line 무엇이 안 됐는지 (로그)
         * @param e    던져진 예외
         */
        void failed(@NotShown("로그") String line, Exception e);
    }

    private final Device device;
    private final Consumer<Runnable> background;
    /** 끄는 중 (두 번째 누름은 무시) */
    private boolean running;

    /**
     * 종료기를 만든다. 프로세스에 하나를 {@code PocketopActivity} 가 쥔다.
     *
     * @param device     끄는 일을 실제로 하는 쪽
     * @param background 뒷 스레드 하나를 띄우는 길: 순서 전체, 그리고 그와 함께 도는 문라이트 단계
     */
    public PocketopQuit(Device device, Consumer<Runnable> background) {
        this.device = device;
        this.background = background;
    }

    /** 끄는 단계의 차례 (문라이트는 경주와 함께 돌기 시작해 데스크탑 앞에서 합친다). wireless 가 false 면 무선 디버깅 끄기를 뺀다 (시험용 디버그 인텐트) */
    static List<Step> steps(boolean wireless) {
        List<Step> out = new ArrayList<>(List.of(Step.values()));
        if (!wireless) out.remove(Step.WIRELESS_OFF);
        return out;
    }

    /** 마지막 단계에서 할 일: 프로세스를 내리기만(KILL), 또는 내리고 새 프로세스로 화면을 다시 열기(REOPEN) */
    public enum Last { KILL, REOPEN }

    /**
     * 마지막 단계(프로세스 내리기)에서 할 일 (리뷰 셋째 확인 1). 앞 단계의 뒷 일을 기다리는 사이 사용자가 화면을 다시 열면 꺼둠 표시가 풀린다
     * ({@code PocketopActivity.onCreate}): 그대로 내리면 "열었는데 꺼짐" 이다. 이 프로세스는 반쯤 꺼져 있어, 내리고 새 프로세스로 다시 연다.
     *
     * @param stillOff 꺼둠 표시가 아직 있다 ({@link #press} 가 처음에 남긴 것)
     * @return 할 일
     */
    public static Last last(boolean stillOff) { return stillOff ? Last.KILL : Last.REOPEN; }

    /** 긴 일이 돌 때 머리줄에 띄울 글 */
    static String blocked(String work) { return Texts.get(R.string.pocketop_quit_blocked, work); }

    /**
     * 종료 타일을 누름 (메인 스레드). 긴 일이 돌면 아무것도 끄지 않고 머리줄 글을 돌려준다. 아니면 끄기를 뒷 스레드에서 시작하고 null.
     *
     * @param wireless 무선 디버깅도 끈다 (타일). 시험용 디버그 인텐트는 false
     * @return 막았으면 머리줄에 띄울 글, 끄기를 시작했거나 이미 끄는 중이면 null
     */
    public synchronized String press(boolean wireless) {
        if (running) { device.log("종료: 이미 끄는 중"); return null; }
        String work = device.longWork();
        if (work != null) {
            device.log("종료: 막음 — " + work + " 중");
            return blocked(work);
        }
        running = true;
        device.log("종료 시작" + (wireless ? "" : " (시험: 무선 디버깅은 그대로)"));
        background.accept(() -> runAll(wireless));
        return null;
    }

    // ================= 게스트 프로세스 고르기 =================
    /**
     * {@code /proc} 의 프로세스 하나.
     *
     * @param pid  프로세스 번호
     * @param uid  실제 uid
     * @param name 명령 줄 첫 인자 (안드로이드 프로세스는 프로세스 이름, 예: {@code …:wayland})
     * @param deaf SIGTERM 을 막거나 무시하고 있다 ({@link #deaf}): SIGTERM 차례에 빼고 SIGKILL 로만
     */
    public record Proc(int pid, int uid, String name, boolean deaf) { }

    /**
     * 시그널을 보낼 Pocketop uid 의 프로세스들 (pid 차례): 나(self)와 이름이 spare 인 것은 뺀다.
     * 게스트(우분투 프로그램·게스트 adb 서버)는 Pocketop 과 같은 uid 로 돈다 (ADR-0003): 부모를 죽여도 init 으로 옮겨 살아남으므로 하나씩 보낸다.
     * SIGTERM 때는 컴포지터(:wayland)를 뺀다 — 제가 데스크탑을 정상 종료한 뒤 내려간다. SIGKILL 때는 나만 뺀다.
     * 셸 uid(경주 상주)·남의 앱은 고르지 않는다 (보낼 수도 없다)
     *
     * @param all   {@code /proc} 에서 읽은 프로세스
     * @param self  이 프로세스의 pid
     * @param uid   Pocketop 의 uid
     * @param spare 빼고 보낼 이름 (컴포지터), 없으면 null
     * @return 보낼 pid (차례대로)
     */
    public static List<Integer> guests(List<Proc> all, int self, int uid, String spare) {
        List<Integer> out = new ArrayList<>();
        for (Proc p : all) {
            if (p.uid() != uid || p.pid() == self || p.name().equals(spare)) continue;
            out.add(p.pid());
        }
        out.sort(null);
        return out;
    }

    /**
     * 스스로 끝나기를 기다릴 것들. SIGTERM 이 막힌 것은 들을 수 없으니 기다리지 않고 바로 SIGKILL 로 간다: 앱이 띄운 게스트(소리, 게스트 adb 서버)는
     * 막힌 채 떠서 (F-61), 하나만 남아도 늘 한도를 다 기다렸다. 컴포지터는 막혀 있어도 기다린다 — 시그널이 아니라 시킨 대로 데스크탑을 내리는 중이다
     *
     * @param all        {@code /proc} 에서 읽은 프로세스
     * @param self       이 프로세스의 pid
     * @param uid        Pocketop 의 uid
     * @param compositor 막혀 있어도 기다릴 이름 (컴포지터)
     * @return 기다릴 pid (차례대로)
     */
    public static List<Integer> awaited(List<Proc> all, int self, int uid, String compositor) {
        List<Proc> hearing = new ArrayList<>();
        for (Proc p : all) if (!p.deaf() || p.name().equals(compositor)) hearing.add(p);
        return guests(hearing, self, uid, null);
    }

    /**
     * {@code /proc/<pid>/status} 의 SigBlk(막은 시그널, 16진수)에 SIGTERM(15)이 있는지.
     *
     * @param status status 파일의 글
     * @return 막혀 있다. 줄이 없거나 읽을 수 없으면 false (기다린다)
     */
    public static boolean deaf(String status) {
        for (String line : status.split("\n")) {
            if (!line.startsWith("SigBlk:")) continue;
            try { return (Long.parseUnsignedLong(line.substring(7).trim(), 16) >> 14 & 1) == 1; } catch (NumberFormatException e) { return false; }
        }
        return false;
    }

    /**
     * @param status {@code /proc/<pid>/status} 의 글
     * @return Uid 줄의 실제 uid. 없으면 -1
     */
    public static int uid(String status) {
        for (String line : status.split("\n")) {
            if (!line.startsWith("Uid:")) continue;
            String[] f = line.substring(4).trim().split("\\s+");
            try { return Integer.parseInt(f[0]); } catch (NumberFormatException e) { return -1; }
        }
        return -1;
    }

    private void runAll(boolean wireless) {
        long pressed = System.nanoTime();
        device.markOff();
        // 문라이트(PC 세션 끝내기)는 adb 가 필요 없다: 경주·기준 화면(게스트 adb)과 함께 돌린다. PC 가 꺼져 있어 답을 기다려도
        // 전체가 그만큼 늦지 않게: PC 의 답 기다림을 adb 일 뒤에 줄 세우지 않는다. 데스크탑을 끄기 전에 합친다 (기다림의 상한은 기기 쪽 단계가 둔다)
        CountDownLatch moonlight = new CountDownLatch(1);
        background.accept(() -> {
            try { step(Step.MOONLIGHT, pressed); } finally { moonlight.countDown(); }
        });
        for (Step s : steps(wireless)) {
            if (s == Step.MOONLIGHT) continue;
            if (s == Step.DESKTOP) awaitMoonlight(moonlight);
            if (s == Step.GUEST_TERM) log("우분투 끄기", pressed, device::guestOff);
            step(s, pressed);
        }
    }

    private void awaitMoonlight(CountDownLatch moonlight) {
        try {
            moonlight.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            device.log("종료 " + Step.MOONLIGHT.text + " → 합치기 끊김 (다음 단계로)");
        }
    }

    /** 한 단계를 하고 결과와 걸린 시간(그 단계, 누른 뒤)을 로그에. 실패해도 다음으로: 실기 때 단계별 상한을 정하는 근거 */
    private void step(Step s, long pressed) {
        log(s.text, pressed, () -> {
            if (s == Step.GUEST_KILL) device.awaitGuestExit(GUEST_GRACE_MS);
            return device.run(s);
        });
    }

    /** 일이 null 을 내면 한 일이 없다: 적지 않는다 */
    private void log(@NotShown("로그") String what, long pressed, Callable<String> work) {
        long start = System.nanoTime();
        try {
            String r = work.call();
            if (r != null) device.log("종료 " + what + " → " + r + took(start, pressed));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            device.log("종료 " + what + " → 끊김, 다음 단계로" + took(start, pressed));
        } catch (Exception e) {
            device.failed("종료 " + what + " → 실패, 다음 단계로" + took(start, pressed), e);
        }
    }

    @NotShown("로그")
    private static String took(long start, long pressed) {
        long now = System.nanoTime();
        return " (" + (now - start) / 1_000_000 + "ms, 누른 뒤 " + (now - pressed) / 1_000_000 + "ms)";
    }
}
