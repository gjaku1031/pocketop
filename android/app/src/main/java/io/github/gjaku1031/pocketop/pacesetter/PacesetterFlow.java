package io.github.gjaku1031.pocketop.pacesetter;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;
import io.github.gjaku1031.pocketop.shellworker.WorkerRequest;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.ShownText;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 기준 화면을 모니터로 거는 순서 (ADR-0025, UPSTREAM.md U-62). 안드로이드 API 를 쓰지 않는다: 폰에 붙는 일은 {@link PhoneLink} 가 한다.
 * 모든 일은 뒷 스레드에서 막히며 돈다 (adb 가 끝날 때까지 기다린다).
 * <p>
 * 걸기: 붙기 → {@code dumpsys SurfaceFlinger --displays} 의 외부 화면 → {@code sfdo force-pacesetter <id>} →
 * {@code --scheduler} 로 확인.
 * 일꾼 상주가 살아 있으면 같은 순서를 상주의 정해 둔 일로 한다 (ADR-0073, {@link Resident}): 무선 디버깅에 붙지 않는다. 닿지 않으면 셸 길.
 * 꽂을 때마다 다시 건다. 강제 지정은 SF 가 그 화면을 빼도(모니터를 뽑아도) 지워지지 않아(12-05 실기: 상류 코드의
 * Scheduler::unregisterDisplay 를 읽고 지운다고 보았다) 뽑을 때 {@code sfdo reset-forced-pacesetter} 로 푼다 ({@link #canRelease}).
 * 같은 폰의 다른 조사는 SF 가 뽑힌 화면의 지정을 지운다고 했다. 어느 쪽인지는 뽑을 때마다 {@link UnplugRecord} 가 푸는 앞뒤의 값을 남긴다.
 */
final class PacesetterFlow {
    static final String DISPLAYS = "dumpsys SurfaceFlinger --displays", SCHEDULER = "dumpsys SurfaceFlinger --scheduler",
            FORCE = "sfdo force-pacesetter ", RESET = "sfdo reset-forced-pacesetter";
    static final long SHELL_MS = 10_000, PAIR_MS = 20_000;
    /** 걸고 바로 본 기준 화면이 그대로면 이만큼 쉬고 한 번 더 본다 */
    static final long VERIFY_PAUSE_MS = 300;
    /** 모니터가 꽂힌 채 걸기가 접속 실패로 끝나면 이만큼 쉬고 다시 건다 (모니터를 다시 붙인 직후 한 번 거절된 적이 있다) */
    static final long[] RETRY_MS = {5_000, 15_000, 30_000};

    /**
     * 결과: 상태, 사람이 읽을 한 줄(오래 남으므로 번호로), 단계마다의 기록 (로그용, 페어링 코드는 넣지 않는다), 걸 때 SurfaceFlinger 에서 읽은 모니터의
     * 지금 모드 주사율 (Hz, {@link SfDump#externalActiveMode}. 연결 순간 경주로 120 에 붙었으면 120). 못 읽었으면 0
     */
    record Outcome(PacesetterStatus status, ShownText text, List<String> trace, double sfHz) {
        Outcome(PacesetterStatus status, ShownText text, List<String> trace) { this(status, text, trace, 0); }

        /** 화면에 보일 글. 로그에는 {@link #text} 를 적는다: 모니터의 이름을 두른다 */
        String detail() { return text.get(); }
    }

    /**
     * 걸 수 있는지 보는 것들 (운영은 MonitorPacesetter 가 기기에서 읽는다).
     * guest = adb 가 놓일 자리가 있다 ({@link LocalAdb#available}: 우분투가 깔려 있거나, 앱에 담긴 adb 다).
     * wireless = 무선 디버깅에 붙어 볼 만하다 ({@link DebugFlags#mayReach}).
     * worker = 일꾼 상주가 살아 있다고 본다 (ADR-0073): 그러면 adb·페어링·무선 디버깅 없이 상주에게 맡긴다
     */
    record Conditions(boolean guest, boolean adb, boolean paired, boolean monitor, boolean wireless, boolean worker) {
        Conditions(boolean guest, boolean adb, boolean paired, boolean monitor, boolean wireless) { this(guest, adb, paired, monitor, wireless, false); }
    }

    /** 일꾼 상주 (ADR-0073, 운영은 {@code shellworker.ShellWorker}, 시험은 가짜) */
    interface Resident {
        /** 살아 있다고 본다 (싸다) */
        boolean alive();

        /** 일 하나. 닿지 못하면 {@link WorkerDoor.Reply#reached} 가 false */
        WorkerDoor.Reply call(WorkerRequest r);

        /** 바쁜 상주에게 다시 묻기 전에 쉰다 (시험은 쉬지 않는다) */
        default void pause(long ms) {
            try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    /** 상주가 바쁘다고 하면 이만큼 쉬고 한 번 더 묻는다 (메모리 정리가 끝나기를) */
    static final long BUSY_RETRY_MS = 3_000;

    /** 상주에게 맡긴 일의 기록 첫 줄 (MonitorPacesetter 가 셸 길과 가른다) */
    @NotShown("단계마다의 기록: 로그로만")
    static final String BY_RESIDENT = "일꾼 상주에게 맡김";
    /** 바쁜 상주에 다시 물어도 바빴다: 셸 길로 간다 (로그로만) */
    @NotShown("로그")
    private static final String BUSY_WHY = "일꾼 상주가 바쁨";

    /** 상주가 없는 것 */
    static final Resident NO_RESIDENT = new Resident() {
        @Override public boolean alive() { return false; }
        @Override public WorkerDoor.Reply call(WorkerRequest r) { throw new IllegalStateException("상주 없음"); }
    };

    private final PhoneLink link;
    private final Resident resident;

    PacesetterFlow(PhoneLink link) { this(link, NO_RESIDENT); }

    PacesetterFlow(PhoneLink link, Resident resident) {
        this.link = link;
        this.resident = resident;
    }

    /** 사람이 꺼 둔 까닭 (null = 켜져 있다). on = 기준 화면 설정, use = 무선 디버깅 쓰기 */
    static PacesetterStatus turnedOff(boolean on, boolean use) { return !use ? PacesetterStatus.NOT_USED : on ? null : PacesetterStatus.OFF; }

    /**
     * 걸기 전에 막는 것 (null = 건다). off 는 {@link #turnedOff}. 게스트가 없으면(1단계 설치 전) 아무것도 하지 않는다.
     * 모니터가 없으면 무선 디버깅이 꺼져 있어도 조르지 않는다: 걸 일이 없다.
     */
    static PacesetterStatus applyBlocker(PacesetterStatus off, Conditions c) {
        if (off != null) return off;
        // 상주가 살아 있으면 셸 길의 조건(우분투·adb·페어링·무선 디버깅)이 필요 없다. 닿지 않으면 걸기가 셸 길로 간다
        if (c.worker()) return c.monitor() ? null : PacesetterStatus.NO_MONITOR;
        if (!c.guest()) return PacesetterStatus.NO_GUEST;
        if (!c.adb() || !c.paired()) return PacesetterStatus.NOT_PAIRED;
        if (!c.monitor()) return PacesetterStatus.NO_MONITOR;
        if (!c.wireless()) return PacesetterStatus.WIRELESS_OFF;
        return null;
    }

    /**
     * 우분투가 없어 걸지 못하던 것을 다시 볼 때인지. 다른 상태에서는 보지 않는다: 걸려 있는데 우분투를 다시 깔면 adb 가 잠깐 없어,
     * 다시 걸기가 걸려 있는 것을 '페어링 안 됨' 으로 바꿔 버린다
     */
    static boolean guestArrived(PacesetterStatus status, boolean guest) { return status == PacesetterStatus.NO_GUEST && guest; }

    /** 일이 도는 사이 기준 화면을 껐을 때 끝에서 할 일 ({@link #offWhileBusy}) */
    enum OffWhileBusy { NONE, RESET, MARK_OFF }

    /**
     * 뒷 스레드 일이 도는 사이 껐다 (끄기는 도는 동안 풀기를 건너뛴다): 그 일이 끝나면 걸려 있는 것(APPLIED·IGNORED)은 풀고(RESET),
     * 못 걸었으면 꺼짐으로만(MARK_OFF). held = 일이 끝난 지금 걸려 있다고 보는 상태 — 걸기는 그 결과, 붙어 보기는 걸린 채로 시작해
     * APPLIED, 남은 강제 지정 풀기는 걸어 둔 것을 모르므로 null (아무것도 하지 않는다)
     */
    static OffWhileBusy offWhileBusy(boolean on, PacesetterStatus held) {
        if (on || held == null || held == PacesetterStatus.OFF || held == PacesetterStatus.NOT_USED) return OffWhileBusy.NONE;
        return held == PacesetterStatus.APPLIED || held == PacesetterStatus.IGNORED ? OffWhileBusy.RESET : OffWhileBusy.MARK_OFF;
    }

    /** 폰 셸이 키를 거절당했을 때 기준 화면 일꾼이 직접 붙어 보는 길 ({@link #recheck}) */
    enum Recheck { CHECK, APPLY, RELEASE }

    /**
     * 폰 셸이 키를 거절당했다: 기준 화면 일꾼이 어떻게 직접 붙어 보는지. 걸려 있으면(APPLIED) 다시 걸지 않고 붙어만 본다
     * ({@link #check}: 예전엔 건너뛰어 '페어링함' 이 남고 폰 셸이 30초마다 거절당했다). 아니면 모니터가 있으면 걸기,
     * 없으면 남은 강제 지정 풀기
     */
    static Recheck recheck(PacesetterStatus status, boolean monitor) {
        if (status == PacesetterStatus.APPLIED) return Recheck.CHECK;
        return monitor ? Recheck.APPLY : Recheck.RELEASE;
    }

    /** 끌 때 풀 일이 있고 풀 수 있는지. 모니터가 없으면 뺄 때 풀었다 ({@link #canRelease}) */
    static boolean canReset(Conditions c) {
        return c.worker() && c.monitor() || c.guest() && c.adb() && c.paired() && c.monitor() && c.wireless();
    }

    /**
     * 모니터를 뺀 뒤 남은 강제 지정을 풀 수 있는지: 모니터는 보지 않는다. SF 는 화면이 빠져도 강제 지정을 지우지 않는다
     * (12-05 실기: 뽑은 뒤에도 pacesetterDisplayId·forcedPacesetterDisplayId 가 모니터 id)
     */
    static boolean canRelease(Conditions c) {
        return c.worker() || c.guest() && c.adb() && c.paired() && c.wireless();
    }

    // ================= 걸기 · 풀기 · 페어링 =================
    Outcome apply() {
        Outcome o = viaResident((sf, t) -> applyOn(sf, t, -1));
        return o != null ? o : connected((u, t, port) -> applyOn(adb(u, t), t, port));
    }

    Outcome reset() {
        Outcome o = viaResident(this::resetOn);
        return o != null ? o : connected((u, t, port) -> resetOn(adb(u, t), t));
    }

    /**
     * 모니터가 없을 때 SF 에 남은 강제 지정을 푼다: {@code --scheduler} 의 {@code forcedPacesetterDisplayId} 를 읽어 있을 때만
     * {@code sfdo reset-forced-pacesetter}. Pocketop 이 건 것을 기억하지 않고 SF 를 보고 정하므로 Pocketop 프로세스가 다시 떠도 푼다.
     * 없었으면 OFF 와 '강제 없음'. 부르는 쪽이 모니터가 없을 때만 부른다
     */
    Outcome release() { return release(NO_LOOK); }

    /**
     * {@link #release()} 와 같은 일을 하며 푸는 앞뒤로 읽은 것을 알린다. 읽기를 더하지 않는다: 남았는지 보려고 늘 읽던 것이다
     *
     * @param look 푸는 순서 안에서 부르므로 쥐어 두기만 하는 것 (파일을 쓰지 않는다)
     * @return 풀기의 결과
     */
    Outcome release(Look look) {
        Outcome o = viaResident((sf, t) -> releaseOn(sf, t, look));
        return o != null ? o : connected((u, t, port) -> releaseOn(adb(u, t), t, look));
    }

    /**
     * 강제 지정을 읽기만 한다 (뽑고 몇 초 뒤의 기록). 상주로만 한다: 기록 한 줄 때문에 무선 디버깅에 새로 붙지 않는다
     *
     * @param look 읽은 것을 {@link Look#before} 로 받는다
     * @return 상주에 닿아 읽어 보았다
     */
    boolean peek(Look look) {
        return viaResident((sf, t) -> {
            read(sf, look);
            return done(t, PacesetterStatus.OFF, null);
        }) != null;
    }

    /** 푸는 앞뒤로 SF 에서 읽은 것을 받는 쪽 ({@link UnplugRecord}) */
    interface Look {
        /**
         * 풀기 전에 읽었다.
         *
         * @param s  읽은 것, 읽지 못했으면 null
         * @param ms 읽는 데 걸린 시간
         */
        void before(SfDump.Scheduler s, long ms);

        /**
         * 푼 뒤에 읽었다 (풀 것이 없었으면 부르지 않는다).
         *
         * @param s 읽은 것, 읽지 못했으면 null
         */
        void after(SfDump.Scheduler s);
    }

    private static final Look NO_LOOK = new Look() {
        @Override public void before(SfDump.Scheduler s, long ms) { }
        @Override public void after(SfDump.Scheduler s) { }
    };

    private static PhoneLink.Run read(Sf sf, Look look) {
        long t0 = System.nanoTime();
        PhoneLink.Run r = sf.scheduler();
        look.before(r.failed() ? null : SfDump.scheduler(r.out()), (System.nanoTime() - t0) / 1_000_000);
        return r;
    }

    /**
     * 일꾼 상주를 내리기 전에 (리뷰 B1·R2): 남은 강제 지정을 보고 풀고, <b>그 뒤에</b> quit 를 부른다. 상주가 먼저 끝나면 무선 디버깅이 꺼진 동안 건
     * 지정을 풀 길이 없다. 한 뒷 스레드에서 차례로 돈다.
     *
     * @param shell 상주에 닿지 않으면 셸 길로 풀어도 되는가 (Pocketop 종료는 true, '무선 디버깅 쓰기' 를 끈 때는 false: 더 붙지 않는다)
     * @param check 풀기를 볼 수 있는 조건이 맞다 ({@link #canRelease}). false 면 상주가 살아 있을 때만 상주로 본다
     * @param quit  상주를 끝내는 일 (로그 한 줄을 돌려준다)
     * @return 로그와, 풀렸는지 몰라 상주를 남겼는지
     */
    @NotShown("로그")
    Retire releaseThenQuit(boolean shell, boolean check, java.util.function.Supplier<String> quit) {
        // "상주가 없다" 는 마지막으로 물었을 때의 것이다: 내리기 전 마지막 풀기라 한 번 다시 묻는다 (리뷰 R1·다시 확인)
        if (!resident.alive()) resident.call(WorkerRequest.of(WorkerVerb.WHO));
        Outcome o = viaResident(this::releaseOn);
        if (o == null && shell && check) o = connected((u, t, port) -> releaseOn(adb(u, t), t));
        if (!settled(o) && resident.alive()) {
            // 풀렸는지 모른다 (리뷰 다시 확인 A1): 상주가 살아 있으면 쉬었다가 한 번 더
            resident.pause(BUSY_RETRY_MS);
            Outcome again = viaResident(this::releaseOn);
            if (again != null) o = again;
        }
        String released = o == null ? "남은 강제 지정을 보지 못함 (일꾼 상주에 닿지 않음)" : o.status() + ": " + o.text();
        if (o != null) for (String line : o.trace()) released += "\n  " + line;
        // "모름" 을 "없음" 으로 읽고 내리면 지정이 재부팅까지 남는다: 풀 길(살아 있는 상주)을 남겨 둔다. 다음에 뺄 때나 시작할 때 푼다
        if (!settled(o) && resident.alive()) return new Retire(released + "\n" + LEFT, true);
        return new Retire(released + "\n" + quit.get(), false);
    }

    @NotShown("로그")
    private static final String LEFT = "일꾼 상주를 내리지 않음 (강제 지정이 풀렸는지 모른다)";

    /**
     * {@link #releaseThenQuit} 의 결과.
     *
     * @param line 로그 (여러 줄)
     * @param left 풀렸는지 몰라 상주를 남겼다: 부른 쪽이 표시를 남겨 다음 시작·뺄 때 '쓰기' 와 상관없이 다시 푼다
     */
    record Retire(@NotShown("로그") String line, boolean left) { }

    /**
     * '무선 디버깅 쓰기' 를 끈 동안 뺄 때·시작할 때 상주로 다시 풀고 내릴지 (리뷰 셋째 확인 2). 쓰기를 끄면 상주를 찾지 않으므로(맡기지 않음)
     * 다시 시작한 뒤에는 "살아 있다" 가 오르지 않는다: 남겨 둔 표시를 본다.
     *
     * @param use   설정 '무선 디버깅 쓰기'
     * @param left  앞서 풀렸는지 몰라 상주를 남겼다는 표시 ({@link Retire#left}, 저장해 둔 것)
     * @param alive 상주가 살아 있다고 본다
     * @return 상주를 찾아 풀고 내린다
     */
    static boolean retireLeftover(boolean use, boolean left, boolean alive) { return !use && (left || alive); }

    /**
     * 풀기의 결과가 "SF 에 강제 지정이 없다" 를 확인한 것인가: 없었거나(OFF) 풀었다(OFF). 읽지 못했거나 붙지 못한 것은 확인이 아니다.
     *
     * @param o 풀기의 결과 (해 보지 못했으면 null)
     * @return 확인했다
     */
    static boolean settled(Outcome o) { return o != null && o.status() == PacesetterStatus.OFF; }

    private Outcome releaseOn(Sf sf, List<String> t) { return releaseOn(sf, t, NO_LOOK); }

    private Outcome releaseOn(Sf sf, List<String> t, Look look) {
        PhoneLink.Run read = read(sf, look);
        // 읽지 못한 것(상주의 거절·끊김, 셸의 실패)을 "강제 없음" 으로 읽지 않는다 (리뷰 다시 확인 A1)
        if (read.failed()) return done(t, PacesetterStatus.FAILED, ShownText.of(R.string.pacer_forced_unread, why(read)));
        SfDump.Scheduler s = SfDump.scheduler(read.out());
        note(t, "→ " + s.describe());
        if (s.forced() == null) return done(t, PacesetterStatus.OFF, ShownText.of(R.string.pacer_nothing_forced, s.describe()));
        return resetOn(sf, t, look);
    }

    /**
     * 붙어만 본다: 무선 디버깅이 Pocketop 키를 받는지. 기준 화면은 건드리지 않는다. 받으면 PAIRED, 아니면 붙지 못한 까닭
     * (키를 모르면 NOT_PAIRED)
     */
    Outcome check() {
        return connected((u, t, port) -> done(t, PacesetterStatus.PAIRED, ShownText.of(R.string.pacer_key_ok, String.valueOf(port))));
    }

    Outcome pair(int port, String code) {
        return withLink((u, t) -> {
            // 코드는 기록에 남기지 않는다 (logcat 은 adb 를 가진 쪽이면 읽는다)
            note(t, "pair " + AdbCommands.serial(port) + " (코드 숨김)");
            PhoneLink.Run r = u.pair(port, code, PAIR_MS);
            note(t, "→ " + AdbCommands.tail(r.out(), 2));
            switch (AdbCommands.pair(r.out())) {
                case PAIRED: return done(t, PacesetterStatus.PAIRED, ShownText.of(R.string.pacer_pair_ok));
                case WRONG_CODE: return done(t, PacesetterStatus.NOT_PAIRED, ShownText.of(R.string.pacer_pair_wrong));
                // adb 의 글은 위의 기록(로그)에만: 창이 닫혀 코드가 낡은 것이 거의 다다
                default: return done(t, PacesetterStatus.NOT_PAIRED, ShownText.of(R.string.pacer_pair_failed));
            }
        });
    }

    private interface Job { Outcome run(PhoneLink.Use u, List<String> trace) throws IOException; }

    /**
     * SurfaceFlinger 에 하는 일 넷. 셸 길({@link #adb})과 일꾼 상주의 길({@link #viaResident})이 같은 순서를 쓴다.
     * 결과는 셸 길의 {@link PhoneLink.Run} 꼴이다: 상주는 프로그램의 종료 값과 출력을 그대로 넘긴다
     */
    private interface Sf {
        PhoneLink.Run displays();
        PhoneLink.Run scheduler();
        PhoneLink.Run force(long id, String idText);
        PhoneLink.Run reset();
        void pause(long ms);
    }

    /** 상주의 길에서 일을 하는 순서 */
    private interface ResidentJob { Outcome run(Sf sf, List<String> trace); }

    /** 상주에 닿지 못했다: 셸 길로 간다 */
    private static final class Unreached extends RuntimeException {
        Unreached(String why) { super(why, null, false, false); }
    }

    /** 셸 길: 붙은 adb 의 셸로 */
    private static Sf adb(PhoneLink.Use u, List<String> t) {
        return new Sf() {
            @Override public PhoneLink.Run displays() { return shell(u, t, DISPLAYS); }
            @Override public PhoneLink.Run scheduler() { return shell(u, t, SCHEDULER); }
            @Override public PhoneLink.Run force(long id, String idText) { return shell(u, t, FORCE + idText); }
            @Override public PhoneLink.Run reset() { return shell(u, t, RESET); }
            @Override public void pause(long ms) { u.pause(ms); }
        };
    }

    /**
     * 일꾼 상주가 살아 있다고 보면 그에게 맡긴다 (ADR-0073). 상주에 닿지 못하면 null: 부른 쪽이 셸 길로 간다 (중간에 끊겼으면 처음부터 다시 한다:
     * 걸기·풀기는 되풀이해도 같다). 상주가 없다고 보면 바로 null
     */
    private Outcome viaResident(ResidentJob job) {
        if (!resident.alive()) return null;
        List<String> t = new ArrayList<>();
        note(t, BY_RESIDENT);
        Sf sf = new Sf() {
            @Override public PhoneLink.Run displays() { return ask(t, WorkerRequest.of(WorkerVerb.DISPLAYS)); }
            @Override public PhoneLink.Run scheduler() { return ask(t, WorkerRequest.of(WorkerVerb.SCHEDULER)); }
            @Override public PhoneLink.Run force(long id, String idText) { return ask(t, WorkerRequest.force(id)); }
            @Override public PhoneLink.Run reset() { return ask(t, WorkerRequest.of(WorkerVerb.RESET)); }
            @Override public void pause(long ms) {
                try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        };
        try {
            return job.run(sf, t);
        } catch (Unreached e) {
            return null;
        }
    }

    /** 상주에게 하나. 거절·실패는 셸 길의 실패한 Run 꼴로 (종료 1, 까닭을 출력으로) */
    private PhoneLink.Run ask(List<String> t, WorkerRequest r) {
        WorkerDoor.Reply reply = resident.call(r);
        if (reply.busy()) {
            // 앞 일(메모리 정리)을 하는 중: 쉬었다가 한 번 더. 그래도 바쁘면 닿지 않은 것처럼 셸 길로 (걸기·풀기는 되풀이해도 같다, 리뷰 다시 확인 A1)
            note(t, "상주 " + r.line() + " → 바쁨, " + BUSY_RETRY_MS + "ms 뒤 다시");
            resident.pause(BUSY_RETRY_MS);
            reply = resident.call(r);
            if (reply.busy()) throw new Unreached(BUSY_WHY);
        }
        if (!reply.reached()) throw new Unreached(reply.why());
        PhoneLink.Run run = reply.ok() ? new PhoneLink.Run(reply.exit(), reply.out(), false) : new PhoneLink.Run(1, reply.why(), false);
        note(t, "상주 " + r.line() + " → " + (r.verb() == WorkerVerb.DISPLAYS || r.verb() == WorkerVerb.SCHEDULER
                ? "종료 " + run.exit() + ", " + run.out().length() + "자" : AdbCommands.tail(run.out(), 2)));
        return run;
    }

    /** 붙은 뒤의 일. port 는 사람에게 보일 때만 쓴다 */
    private interface Connected { Outcome run(PhoneLink.Use u, List<String> trace, int port); }

    private Outcome withLink(Job job) {
        List<String> t = new ArrayList<>();
        try (PhoneLink.Use u = link.use()) {
            return job.run(u, t);
        } catch (IOException e) {
            return done(t, PacesetterStatus.FAILED, ShownText.of(R.string.pacer_server_failed, FailureText.text(e)));   // 원문은 LocalAdb 가 로그에
        }
    }

    private Outcome connected(Connected job) {
        return withLink((u, t) -> {
            PhoneLink.Reached r = u.connect(t);
            return r.ready() ? job.run(u, t, r.port()) : notConnected(t, r);
        });
    }

    /** @param port 셸 길이면 붙은 포트, 상주의 길이면 -1 (사람에게 보일 때만 쓴다) */
    private Outcome applyOn(Sf sf, List<String> t, int port) {
        PhoneLink.Run d = sf.displays();
        if (d.failed()) return done(t, PacesetterStatus.FAILED, ShownText.of(R.string.pacer_no_displays, why(d)));
        SfDump.Display ext = SfDump.externalDisplay(d.out());
        if (ext == null) return done(t, PacesetterStatus.NO_MONITOR, ShownText.of(R.string.pacer_no_external));
        Object name = ext.name().isEmpty() ? ShownText.of(R.string.pacer_monitor_name) : new ShownText.Name(ext.name());
        ShownText target = ShownText.of(R.string.pacer_target, name, ext.idText());
        // 같은 덤프의 지금 모드: DisplayManager 는 경주로 120 에 붙은 모니터도 60 모드로 말한다 (F-39). 문라이트가 잰 박자를 믿는 근거
        SfDump.ActiveMode mode = SfDump.externalActiveMode(d.out());
        double sfHz = mode == null ? 0 : mode.hz();
        note(t, "외부 화면: " + target + (mode == null ? " · 지금 모드를 못 읽음" : " · 지금 모드 " + mode.resolution() + "@" + mode.hz() + "Hz"));
        PhoneLink.Run f = sf.force(ext.id(), ext.idText());
        if (AdbCommands.noSfdo(f.exit(), f.out())) return done(t, PacesetterStatus.UNSUPPORTED, ShownText.of(R.string.pacer_no_sfdo));
        if (f.failed() || !AdbCommands.sfdoOk(f.out())) return done(t, PacesetterStatus.FAILED, ShownText.of(R.string.pacer_sfdo, why(f)));
        SfDump.Scheduler s = verify(sf, t, ext.id());
        if (s.pacesetter() != null && s.pacesetter() == ext.id())
            return new Outcome(PacesetterStatus.APPLIED, port < 0 ? ShownText.of(R.string.pacer_applied_worker, target, s.describe())
                    : ShownText.of(R.string.pacer_applied_line, target, s.describe(), String.valueOf(port)), t, sfHz);
        return done(t, PacesetterStatus.IGNORED, ShownText.of(R.string.pacer_ignored_line, target, s.describe()));
    }

    /** 걸고 바로 본 기준 화면이 아직 바라는 것이 아니면 한 번 더 본다 (SF 가 다음 합성에서 바꿀 수 있다) */
    private SfDump.Scheduler verify(Sf sf, List<String> t, long want) {
        SfDump.Scheduler s = SfDump.scheduler(sf.scheduler().out());
        note(t, "→ " + s.describe());
        if (s.pacesetter() != null && s.pacesetter() == want) return s;
        sf.pause(VERIFY_PAUSE_MS);
        s = SfDump.scheduler(sf.scheduler().out());
        note(t, "→ " + s.describe());
        return s;
    }

    private Outcome resetOn(Sf sf, List<String> t) { return resetOn(sf, t, NO_LOOK); }

    private Outcome resetOn(Sf sf, List<String> t, Look look) {
        PhoneLink.Run r = sf.reset();
        if (AdbCommands.noSfdo(r.exit(), r.out())) return done(t, PacesetterStatus.UNSUPPORTED, ShownText.of(R.string.pacer_no_sfdo));
        if (r.failed() || !AdbCommands.sfdoOk(r.out())) return done(t, PacesetterStatus.FAILED, ShownText.of(R.string.pacer_sfdo, why(r)));
        PhoneLink.Run now = sf.scheduler();
        SfDump.Scheduler s = SfDump.scheduler(now.out());
        look.after(now.failed() ? null : s);
        return done(t, PacesetterStatus.OFF, ShownText.of(R.string.pacer_released, s.describe()));
    }

    private static Outcome notConnected(List<String> t, PhoneLink.Reached r) {
        if (r.rejected()) return done(t, PacesetterStatus.NOT_PAIRED, ShownText.of(R.string.pacer_key_unknown));
        if (r.sawPort()) return done(t, PacesetterStatus.NO_PORT, ShownText.of(R.string.pacer_port_refused, r.found()));
        return done(t, PacesetterStatus.NO_PORT, ShownText.of(R.string.pacer_no_open_port));
    }

    /**
     * 걸기가 이 상태로 끝났을 때 다시 걸 때까지 쉴 시간 (ms), 다시 걸지 않으면 -1.
     * attempt = 이번 모니터 연결에서 이미 다시 건 횟수. 접속 실패(NO_PORT)·FAILED 만, 모니터가 꽂혀 있을 때만.
     */
    static long retryDelay(PacesetterStatus s, boolean monitor, int attempt) {
        if (!monitor || (s != PacesetterStatus.NO_PORT && s != PacesetterStatus.WIRELESS_UNKNOWN && s != PacesetterStatus.FAILED)) return -1;
        return attempt < RETRY_MS.length ? RETRY_MS[attempt] : -1;
    }

    // ================= 도우미 =================
    private static PhoneLink.Run shell(PhoneLink.Use u, List<String> t, String command) {
        PhoneLink.Run r = u.shell(command, SHELL_MS);
        // 덤프는 길어 첫 낱말만, 나머지는 끝 줄
        note(t, command + " → " + (command.startsWith("dumpsys") ? "종료 " + r.exit() + ", " + r.out().length() + "자" : AdbCommands.tail(r.out(), 2)));
        return r;
    }

    /** 실패한 까닭: 도구가 낸 글 그대로이거나 우리 글 (끼울 값) */
    private static Object why(PhoneLink.Run r) {
        if (r.timedOut()) return ShownText.of(R.string.pacer_timeout);
        String tail = AdbCommands.tail(r.out(), 2);
        return tail.isEmpty() ? ShownText.of(R.string.pacer_exit, r.exit()) : tail;
    }

    private static Outcome done(List<String> t, PacesetterStatus s, ShownText text) {
        return new Outcome(s, text, t);
    }

    private static void note(List<String> t, @NotShown("단계마다의 기록: 로그로만") String line) { t.add(line); }
}
