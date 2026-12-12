package io.github.gjaku1031.pocketop.pacesetter;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.ShownText;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 기준 화면을 모니터로 거는 순서 (#242, ADR-0025). 안드로이드 API 를 쓰지 않는다: 게스트 adb 는 {@link Adb},
 * 무선 디버깅 포트 찾기는 {@link Ports} 뒤에 있다 (운영은 {@link GuestAdb}·{@link AdbPorts}, 시험은 가짜).
 * 모든 일은 뒷 스레드에서 막히며 돈다 (adb 가 끝날 때까지 기다린다).
 * <p>
 * 걸기: 서버 띄우기 → 마지막 포트, 안 되면 찾은 포트로 connect + wait-for-device → {@code dumpsys SurfaceFlinger --displays} 의
 * 외부 화면 → {@code sfdo force-pacesetter <id>} → {@code --scheduler} 로 확인 → 서버 내리기.
 * 꽂을 때마다 다시 건다. 강제 지정은 SF 가 그 화면을 빼도(모니터를 뽑아도) 지워지지 않아(#383, 12-05 실기: 상류 코드의
 * Scheduler::unregisterDisplay 를 읽고 지운다고 보았다) 뽑을 때 {@code sfdo reset-forced-pacesetter} 로 푼다 ({@link #canRelease}).
 */
final class PacesetterFlow {
    static final String DISPLAYS = "dumpsys SurfaceFlinger --displays", SCHEDULER = "dumpsys SurfaceFlinger --scheduler",
            FORCE = "sfdo force-pacesetter ", RESET = "sfdo reset-forced-pacesetter";
    /** CONNECT_MS 는 adb 안의 연결 기다림({@link AdbCommands#ADB_WAIT_FOR_CONNECTION_MS}, 10초)보다 짧아야 한다 (#456, 시험이 지킨다) */
    static final long CONNECT_MS = 6_000, READY_MS = 5_000, SHELL_MS = 10_000, PAIR_MS = 20_000;
    /** connect 가 키 거절로 보이면 이만큼 쉬고 한 번 더 본다 (#456: 무선 디버깅이 꺼지는 순간·adbd 재시작과 가른다) */
    static final long RECONNECT_PAUSE_MS = 1_000;
    /**
     * 악수가 끝나기 전에 끊긴 것({@link AdbCommands.Drop#IN_HANDSHAKE})은 adb 의 경합이라 (#72) 조금 쉬고 여러 번 해 본다.
     * 바쁜 기계에서는 네 번에 세 번까지 났다 (12-12, 코어 4 arm64 서버)
     */
    static final int CONNECT_TRIES = 8;
    static final long DROPPED_PAUSE_MS = 300;
    /** 서버는 기록을 남긴 뒤에 클라이언트에 답하지만, 그 기록을 파이프에서 읽는 것은 다른 스레드라 조금 늦을 수 있다 */
    static final long LOG_SETTLE_MS = 50;
    /** 걸고 바로 본 기준 화면이 그대로면 이만큼 쉬고 한 번 더 본다 */
    static final long VERIFY_PAUSE_MS = 300;
    /** 모니터가 꽂힌 채 걸기가 접속 실패로 끝나면 이만큼 쉬고 다시 건다 (#321: 모니터를 다시 붙인 직후 한 번 거절된 적이 있다) */
    static final long[] RETRY_MS = {5_000, 15_000, 30_000};

    /** adb 한 번의 결과. timedOut 이면 프로세스를 죽였다 */
    record Run(int exit, String out, boolean timedOut) {
        static Run ok(String out) { return new Run(0, out, false); }
    }

    /** 게스트 adb. 서버를 띄운 사이에만 run 을 부른다 */
    interface Adb {
        void startServer() throws IOException;
        Run run(List<String> args, long timeoutMs);
        void stopServer();
        void pause(long ms);
        /** 지금 서버가 여기까지 낸 기록. 끊긴 까닭은 여기에만 있다 ({@link AdbCommands#drop}) */
        String serverLog();
    }

    /** 이 폰의 무선 디버깅(TLS) 포트. 재부팅·무선 디버깅을 껐다 켜기마다 바뀐다 */
    interface Ports {
        /** 마지막으로 붙은 포트 (없으면 0) */
        int last();
        /** 이 폰의 그 포트에서 무선 디버깅의 adbd 가 답하는가 */
        boolean answers(int port);
        /** 찾기 (느리다: 몇 초) */
        List<Integer> discover();
        void remember(int port);
    }

    /**
     * 결과: 상태, 사람이 읽을 한 줄(오래 남으므로 번호로, #11), 단계마다의 기록 (로그용, 페어링 코드는 넣지 않는다), 걸 때 SurfaceFlinger 에서 읽은 모니터의
     * 지금 모드 주사율 (Hz, {@link SfDump#externalActiveMode}. 연결 순간 경주로 120 에 붙었으면 120, #270). 못 읽었으면 0
     */
    record Outcome(PacesetterStatus status, ShownText text, List<String> trace, double sfHz) {
        Outcome(PacesetterStatus status, ShownText text, List<String> trace) { this(status, text, trace, 0); }

        String detail() { return text.get(); }
    }

    /** 걸 수 있는지 보는 것들 (운영은 MonitorPacesetter 가 기기에서 읽는다) */
    record Conditions(boolean guest, boolean adb, boolean paired, boolean monitor, boolean wireless) { }

    private final AdbCommands cmd;
    private final Adb adb;
    private final Ports ports;

    PacesetterFlow(AdbCommands cmd, Adb adb, Ports ports) {
        this.cmd = cmd;
        this.adb = adb;
        this.ports = ports;
    }

    /** 사람이 꺼 둔 까닭 (null = 켜져 있다). on = 기준 화면 설정, use = 무선 디버깅 쓰기 (#18) */
    static PacesetterStatus turnedOff(boolean on, boolean use) { return !use ? PacesetterStatus.NOT_USED : on ? null : PacesetterStatus.OFF; }

    /**
     * 걸기 전에 막는 것 (null = 건다). off 는 {@link #turnedOff}. 게스트가 없으면(1단계 설치 전) 아무것도 하지 않는다.
     * 모니터가 없으면 무선 디버깅이 꺼져 있어도 조르지 않는다: 걸 일이 없다.
     */
    static PacesetterStatus applyBlocker(PacesetterStatus off, Conditions c) {
        if (off != null) return off;
        if (!c.guest()) return PacesetterStatus.NO_GUEST;
        if (!c.adb() || !c.paired()) return PacesetterStatus.NOT_PAIRED;
        if (!c.monitor()) return PacesetterStatus.NO_MONITOR;
        if (!c.wireless()) return PacesetterStatus.WIRELESS_OFF;
        return null;
    }

    /**
     * 우분투가 없어 걸지 못하던 것을 다시 볼 때인지 (#71). 다른 상태에서는 보지 않는다: 걸려 있는데 우분투를 다시 깔면 adb 가 잠깐 없어,
     * 다시 걸기가 걸려 있는 것을 '페어링 안 됨' 으로 바꿔 버린다
     */
    static boolean guestArrived(PacesetterStatus status, boolean guest) { return status == PacesetterStatus.NO_GUEST && guest; }

    /** 일이 도는 사이 기준 화면을 껐을 때 끝에서 할 일 ({@link #offWhileBusy}) */
    enum OffWhileBusy { NONE, RESET, MARK_OFF }

    /**
     * 뒷 스레드 일이 도는 사이 껐다 (끄기는 도는 동안 풀기를 건너뛴다): 그 일이 끝나면 걸려 있는 것(APPLIED·IGNORED)은 풀고(RESET),
     * 못 걸었으면 꺼짐으로만(MARK_OFF). held = 일이 끝난 지금 걸려 있다고 보는 상태 — 걸기는 그 결과, 붙어 보기는 걸린 채로 시작해
     * APPLIED, 남은 강제 지정 풀기는 걸어 둔 것을 모르므로 null (아무것도 하지 않는다, #481 리뷰)
     */
    static OffWhileBusy offWhileBusy(boolean on, PacesetterStatus held) {
        if (on || held == null || held == PacesetterStatus.OFF || held == PacesetterStatus.NOT_USED) return OffWhileBusy.NONE;
        return held == PacesetterStatus.APPLIED || held == PacesetterStatus.IGNORED ? OffWhileBusy.RESET : OffWhileBusy.MARK_OFF;
    }

    /** 폰 셸이 키를 거절당했을 때 기준 화면 일꾼이 직접 붙어 보는 길 ({@link #recheck}) */
    enum Recheck { CHECK, APPLY, RELEASE }

    /**
     * 폰 셸이 키를 거절당했다 (#456): 기준 화면 일꾼이 어떻게 직접 붙어 보는지. 걸려 있으면(APPLIED) 다시 걸지 않고 붙어만 본다
     * ({@link #check}, #481 U5: 예전엔 건너뛰어 '페어링함' 이 남고 폰 셸이 30초마다 거절당했다). 아니면 모니터가 있으면 걸기,
     * 없으면 남은 강제 지정 풀기
     */
    static Recheck recheck(PacesetterStatus status, boolean monitor) {
        if (status == PacesetterStatus.APPLIED) return Recheck.CHECK;
        return monitor ? Recheck.APPLY : Recheck.RELEASE;
    }

    /** 끌 때 풀 일이 있고 풀 수 있는지. 모니터가 없으면 뺄 때 풀었다 ({@link #canRelease}) */
    static boolean canReset(Conditions c) {
        return c.guest() && c.adb() && c.paired() && c.monitor() && c.wireless();
    }

    /**
     * 모니터를 뺀 뒤 남은 강제 지정을 풀 수 있는지 (#383): 모니터는 보지 않는다. SF 는 화면이 빠져도 강제 지정을 지우지 않는다
     * (12-05 실기: 뽑은 뒤에도 pacesetterDisplayId·forcedPacesetterDisplayId 가 모니터 id)
     */
    static boolean canRelease(Conditions c) {
        return c.guest() && c.adb() && c.paired() && c.wireless();
    }

    // ================= 걸기 · 풀기 · 페어링 =================
    Outcome apply() { return withServer(this::applyOn); }

    Outcome reset() { return withServer(this::resetOn); }

    /**
     * 모니터가 없을 때 SF 에 남은 강제 지정을 푼다 (#383): {@code --scheduler} 의 {@code forcedPacesetterDisplayId} 를 읽어 있을 때만
     * {@code sfdo reset-forced-pacesetter}. Deck 이 건 것을 기억하지 않고 SF 를 보고 정하므로 Deck 프로세스가 다시 떠도 푼다.
     * 없었으면 OFF 와 '강제 없음'. 부르는 쪽이 모니터가 없을 때만 부른다
     */
    Outcome release() {
        return withServer(t -> {
            Integer port = connect(t);
            if (port == null) return notConnected(t);
            SfDump.Scheduler s = SfDump.scheduler(shell(t, port, SCHEDULER).out());
            note(t, "→ " + s.describe());
            if (s.forced() == null) return done(t, PacesetterStatus.OFF, ShownText.of(R.string.pacer_nothing_forced, s.describe()));
            return resetOn(t, port);
        });
    }

    /**
     * 붙어만 본다 (#481 U5): 무선 디버깅이 Deck 키를 받는지. 기준 화면은 건드리지 않는다. 받으면 PAIRED, 아니면 붙지 못한 까닭
     * (키를 모르면 NOT_PAIRED)
     */
    Outcome check() {
        return withServer(t -> {
            Integer port = connect(t);
            if (port == null) return notConnected(t);
            return done(t, PacesetterStatus.PAIRED, ShownText.of(R.string.pacer_key_ok, String.valueOf(port)));
        });
    }

    Outcome pair(int port, String code) {
        return withServer(t -> {
            // 코드는 기록에 남기지 않는다 (logcat 은 adb 를 가진 쪽이면 읽는다)
            note(t, "pair " + AdbCommands.serial(port) + " (코드 숨김)");
            Run r = adb.run(cmd.pair(port, code), PAIR_MS);
            note(t, "→ " + AdbCommands.tail(r.out(), 2));
            switch (AdbCommands.pair(r.out())) {
                case PAIRED: return done(t, PacesetterStatus.PAIRED, ShownText.of(R.string.pacer_pair_ok));
                case WRONG_CODE: return done(t, PacesetterStatus.NOT_PAIRED, ShownText.of(R.string.pacer_pair_wrong));
                // adb 의 글은 위의 기록(로그)에만: 창이 닫혀 코드가 낡은 것이 거의 다다 (#110)
                default: return done(t, PacesetterStatus.NOT_PAIRED, ShownText.of(R.string.pacer_pair_failed));
            }
        });
    }

    private interface Job { Outcome run(List<String> trace); }

    private Outcome withServer(Job job) {
        List<String> t = new ArrayList<>();
        try {
            adb.startServer();
        } catch (IOException e) {
            return done(t, PacesetterStatus.FAILED, ShownText.of(R.string.pacer_server_failed, FailureText.text(e)));   // 원문은 GuestAdb 가 로그에 (#288)
        }
        try {
            return job.run(t);
        } finally {
            adb.stopServer();
        }
    }

    private Outcome applyOn(List<String> t) {
        Integer port = connect(t);
        if (port == null) return notConnected(t);
        Run d = shell(t, port, DISPLAYS);
        if (failed(d)) return done(t, PacesetterStatus.FAILED, ShownText.of(R.string.pacer_no_displays, why(d)));
        SfDump.Display ext = SfDump.externalDisplay(d.out());
        if (ext == null) return done(t, PacesetterStatus.NO_MONITOR, ShownText.of(R.string.pacer_no_external));
        Object name = ext.name().isEmpty() ? ShownText.of(R.string.pacer_monitor_name) : ext.name();
        ShownText target = ShownText.of(R.string.pacer_target, name, ext.idText());
        // 같은 덤프의 지금 모드: DisplayManager 는 경주로 120 에 붙은 모니터도 60 모드로 말한다 (F-39). 문라이트가 잰 박자를 믿는 근거
        SfDump.ActiveMode mode = SfDump.externalActiveMode(d.out());
        double sfHz = mode == null ? 0 : mode.hz();
        note(t, "외부 화면: " + target + (mode == null ? " · 지금 모드를 못 읽음" : " · 지금 모드 " + mode.resolution() + "@" + mode.hz() + "Hz"));
        Run f = shell(t, port, FORCE + ext.idText());
        if (AdbCommands.noSfdo(f.exit(), f.out())) return done(t, PacesetterStatus.UNSUPPORTED, ShownText.of(R.string.pacer_no_sfdo));
        if (failed(f) || !AdbCommands.sfdoOk(f.out())) return done(t, PacesetterStatus.FAILED, ShownText.of(R.string.pacer_sfdo, why(f)));
        SfDump.Scheduler s = verify(t, port, ext.id());
        if (s.pacesetter() != null && s.pacesetter() == ext.id())
            return new Outcome(PacesetterStatus.APPLIED, ShownText.of(R.string.pacer_applied_line, target, s.describe(), String.valueOf(port)), t, sfHz);
        return done(t, PacesetterStatus.IGNORED, ShownText.of(R.string.pacer_ignored_line, target, s.describe()));
    }

    /** 걸고 바로 본 기준 화면이 아직 바라는 것이 아니면 한 번 더 본다 (SF 가 다음 합성에서 바꿀 수 있다) */
    private SfDump.Scheduler verify(List<String> t, int port, long want) {
        SfDump.Scheduler s = SfDump.scheduler(shell(t, port, SCHEDULER).out());
        note(t, "→ " + s.describe());
        if (s.pacesetter() != null && s.pacesetter() == want) return s;
        adb.pause(VERIFY_PAUSE_MS);
        s = SfDump.scheduler(shell(t, port, SCHEDULER).out());
        note(t, "→ " + s.describe());
        return s;
    }

    private Outcome resetOn(List<String> t) {
        Integer port = connect(t);
        if (port == null) return notConnected(t);
        return resetOn(t, port);
    }

    private Outcome resetOn(List<String> t, int port) {
        Run r = shell(t, port, RESET);
        if (AdbCommands.noSfdo(r.exit(), r.out())) return done(t, PacesetterStatus.UNSUPPORTED, ShownText.of(R.string.pacer_no_sfdo));
        if (failed(r) || !AdbCommands.sfdoOk(r.out())) return done(t, PacesetterStatus.FAILED, ShownText.of(R.string.pacer_sfdo, why(r)));
        SfDump.Scheduler s = SfDump.scheduler(shell(t, port, SCHEDULER).out());
        return done(t, PacesetterStatus.OFF, ShownText.of(R.string.pacer_released, s.describe()));
    }

    // ================= 붙기 =================
    /** 붙으려다 생긴 일: 키를 거절당한 적이 있는지 (그러면 포트는 맞고 페어링이 없다) */
    private boolean sawNotPaired;

    /** 마지막 {@link #connect} 에서 adbd 가 있다고 본 포트들 (닫힌 지난 포트는 넣지 않는다) */
    private List<Integer> foundPorts = List.of();

    /** 포트 하나에 붙어 본 결과. CLOSED = adbd 가 없다 (다른 포트를 찾는다), REJECTED = 키를 모른다, DROPPED = adbd 는 있는데 거듭 끊겼다 */
    private enum Reach { READY, CLOSED, REJECTED, DROPPED }

    /**
     * 마지막 포트, 거기 adbd 가 없으면 찾은 포트들. 붙어 기기가 올라온 포트 (없으면 null). 서버를 띄운 사이에만 (폰 셸 {@link PhoneShell} 도 쓴다).
     * 지난 포트는 먼저 adbd 인지 묻는다: 그 사이 다른 프로그램이 그 포트를 쓰면 adb 로는 키 거절과 구별되지 않는다 (#101)
     */
    Integer connect(List<String> t) {
        sawNotPaired = false;
        foundPorts = List.of();
        Set<Integer> tried = new LinkedHashSet<>();
        int last = ports.last();
        if (last > 0 && ports.answers(last)) {
            tried.add(last);
            Reach r = reach(t, last);
            if (r == Reach.READY) return remember(last);
            if (r != Reach.CLOSED) {
                // 이 폰의 adbd 는 하나다: 찾아도 같은 포트다
                foundPorts = List.of(last);
                return null;
            }
        } else if (last > 0) {
            note(t, "지난 포트 " + last + " 에 adbd 가 없음");
        }
        List<Integer> found = ports.discover();
        foundPorts = found;
        note(t, "찾은 포트: " + found);
        for (int p : found) {
            if (!tried.add(p)) continue;
            if (reach(t, p) == Reach.READY) return remember(p);
        }
        return null;
    }

    private Integer remember(int port) {
        ports.remember(port);
        return port;
    }

    private Reach reach(List<String> t, int port) {
        int rejected = 0;
        for (int i = 0; i < CONNECT_TRIES; i++) {
            int from = adb.serverLog().length();
            switch (connectOnce(t, port)) {
                case CONNECTED: return up(t, port, from);
                case REFUSED: return Reach.CLOSED;
                case NOT_PAIRED: return rejected();
                case DROPPED: break;
            }
            if (dropSince(t, from) == AdbCommands.Drop.IN_HANDSHAKE) {
                adb.pause(DROPPED_PAUSE_MS);
                continue;
            }
            // 한 번으로는 키를 모른다고 정하지 않는다: 무선 디버깅이 꺼지는 순간·adbd 재시작도 같은 꼴이다 (#456)
            if (++rejected == 2) return rejected();
            adb.pause(RECONNECT_PAUSE_MS);
        }
        return Reach.DROPPED;
    }

    /** TCP 는 붙었다. TLS 인증을 지나 기기가 올라와야 셸을 쓸 수 있다. 끝내 안 올라오면 이 키를 모르는 것이다 */
    private Reach up(List<String> t, int port, int from) {
        Run w = adb.run(cmd.waitForDevice(port), READY_MS);
        if (!w.timedOut() && w.exit() == 0) return Reach.READY;
        note(t, "wait-for-device " + port + " → " + (w.timedOut() ? "시간 초과" : AdbCommands.tail(w.out(), 1)));
        return dropSince(t, from) == AdbCommands.Drop.IN_HANDSHAKE ? Reach.DROPPED : rejected();
    }

    private Reach rejected() {
        sawNotPaired = true;
        return Reach.REJECTED;
    }

    private AdbCommands.Drop dropSince(List<String> t, int from) {
        adb.pause(LOG_SETTLE_MS);
        String log = adb.serverLog();
        AdbCommands.Drop d = AdbCommands.drop(log.substring(Math.min(from, log.length())));
        note(t, "끊긴 때: " + d);
        return d;
    }

    private AdbCommands.Connect connectOnce(List<String> t, int port) {
        Run c = adb.run(cmd.connect(port), CONNECT_MS);
        note(t, "connect " + port + " → " + AdbCommands.tail(c.out(), 3));
        return AdbCommands.connect(c.out());
    }

    /** 마지막 {@link #connect} 가 이 키를 모르는 adbd 를 만났다 (포트는 맞고 페어링이 풀렸다) */
    boolean sawNotPaired() { return sawNotPaired; }

    /** 마지막 {@link #connect} 가 이 폰의 adbd 를 찾기는 했다 */
    boolean sawPort() { return !foundPorts.isEmpty(); }

    private Outcome notConnected(List<String> t) {
        if (sawNotPaired) return done(t, PacesetterStatus.NOT_PAIRED, ShownText.of(R.string.pacer_key_unknown));
        if (!foundPorts.isEmpty()) return done(t, PacesetterStatus.NO_PORT, ShownText.of(R.string.pacer_port_refused, foundPorts));
        return done(t, PacesetterStatus.NO_PORT, ShownText.of(R.string.pacer_no_open_port));
    }

    /**
     * 걸기가 이 상태로 끝났을 때 다시 걸 때까지 쉴 시간 (ms), 다시 걸지 않으면 -1.
     * attempt = 이번 모니터 연결에서 이미 다시 건 횟수. 접속 실패(NO_PORT)·FAILED 만, 모니터가 꽂혀 있을 때만.
     */
    static long retryDelay(PacesetterStatus s, boolean monitor, int attempt) {
        if (!monitor || (s != PacesetterStatus.NO_PORT && s != PacesetterStatus.FAILED)) return -1;
        return attempt < RETRY_MS.length ? RETRY_MS[attempt] : -1;
    }

    // ================= 도우미 =================
    private Run shell(List<String> t, int port, String command) {
        Run r = adb.run(cmd.shell(port, command), SHELL_MS);
        // 덤프는 길어 첫 낱말만, 나머지는 끝 줄
        note(t, command + " → " + (command.startsWith("dumpsys") ? "종료 " + r.exit() + ", " + r.out().length() + "자" : AdbCommands.tail(r.out(), 2)));
        return r;
    }

    /** adb 나 셸이 실패했다 (adb 의 "error: device offline" 등은 종료 1) */
    private static boolean failed(Run r) { return r.timedOut() || r.exit() != 0; }

    /** 실패한 까닭: 도구가 낸 글 그대로이거나 우리 글 (끼울 값) */
    private static Object why(Run r) {
        if (r.timedOut()) return ShownText.of(R.string.pacer_timeout);
        String tail = AdbCommands.tail(r.out(), 2);
        return tail.isEmpty() ? ShownText.of(R.string.pacer_exit, r.exit()) : tail;
    }

    private static Outcome done(List<String> t, PacesetterStatus s, ShownText text) {
        return new Outcome(s, text, t);
    }

    private static void note(List<String> t, @NotShown("단계마다의 기록: 로그로만") String line) { t.add(line); }
}
