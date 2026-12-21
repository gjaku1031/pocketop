package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.door.DoorAuth;
import io.github.gjaku1031.pocketop.door.DoorKeys;
import io.github.gjaku1031.pocketop.door.ResidentLog;
import io.github.gjaku1031.pocketop.door.Residents;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import io.github.gjaku1031.pocketop.pacesetter.SfDump;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/**
 * 연결 순간 경주의 셸 쪽 진입점 (ADR-0030). <b>Pocketop 앱 프로세스가 아니다</b>: Pocketop 이 제 셸 권한(게스트 adb, ADR-0025)으로
 * {@code CLASSPATH=<Pocketop APK> app_process /system/bin io.github.gjaku1031.pocketop.connectrace.ConnectRaceMain <명령>} 을 돌린다 ({@link RaceShell}).
 * 셸 uid 라야 디스플레이 HAL 을 부를 수 있다 ({@link QtiDisplayConfig}).
 * <ul>
 * <li>{@code run <목표Hz> <폴링us> <APK 경로> [Pocketop 패키지 Pocketop uid 세대]}: 상주. 모니터를 꽂기 전부터 떠서 {@link RaceLoop} 를 돈다. 받는 것은
 *   클립보드 문({@link ClipDoor}) 하나뿐이다: 토큰을 주면 문을 열어 Pocketop 이 넘긴 글을 셸 이름으로 폰 클립보드에 넣고, Pocketop 이
 *   부탁한 동안 폰에서 새로 복사한 글을 알린다 (ADR-0030 결정 2·2-1, ADR-0079). 경주의 설정은 시작 인자뿐이고, 끄는 길은 죽이는 것이다. APK 경로는 쓰지 않고 명령 줄에만 남긴다:
 *   Pocketop 이 새로 깔리면 인자가 달라져 새 상주가 옛것을 갈아 치운다 ({@link Residents}).</li>
 * <li>{@code stop}: 상주를 모두 내린다. 지금 걸린 모드는 건드리지 않는다 (다시 꽂으면 모니터의 선호 모드로 돌아간다).</li>
 * <li>{@code status}: 한 줄 ({@value #STATUS_HEAD} 로 시작): 상주가 떠 있는지, 외부 화면의 지금 모드, 마지막 결과.</li>
 * </ul>
 * 로그 태그 {@value #TAG} (셸 uid 의 로그라 Pocketop 의 앱 로그에는 없다: {@code adb logcat -s PocketopConnectRace}).
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
public final class ConnectRaceMain {
    public static final String TAG = "PocketopConnectRace";
    static final String RUN = "run", STOP = "stop", STATUS = "status";
    /** 셸의 명령 줄에서 이 상주를 알아보는 main 클래스 이름 ({@link Residents}) */
    private static final String MAIN = ConnectRaceMain.class.getName();
    /** status·stop 이 내는 한 줄의 머리 (Pocketop 이 app_process 의 다른 출력과 가려 읽는다) */
    static final String STATUS_HEAD = "경주 상태: ";
    /** 상주가 마지막 결과를 적어 두는 파일: status 는 다른 프로세스라 여기서 읽는다. 셸만 쓰는 폴더 */
    static final File STATUS_FILE = new File("/data/local/tmp/pocketop-connect-race.status");
    /** 물러난 모니터의 기억 (셸만 읽는다)과, 앱이 읽는 지금 상태 한 줄 ({@link BackoffFiles}, ADR-0075) */
    static final File BACKOFF_MEMORY = new File("/data/local/tmp/pocketop-connect-race.backoff"), HELD_BACK_FILE = new File("/data/local/tmp/pocketop-connect-race.held");
    /** 예열: 가짜 연결을 이만큼 돌리고, 폴링 호출을 이만큼 잰다 */
    private static final int WARMUP = 20, WARMUP_POLLS = 200;
    /** 클립보드 문의 연결 하나의 시한: 인증까지, 인증 뒤 글을 받기까지 (느린 쪽이 문을 붙잡지 못하게) */
    private static final int DOOR_AUTH_MS = 1_000, DOOR_TEXT_MS = 5_000;

    /** 문제 보고에 실을 이번 실행의 기록 (run 만). 일꾼 상주가 읽어 앱에 넘긴다 */
    private static ResidentLog record;

    private ConnectRaceMain() { }

    /**
     * {@code app_process} 가 부르는 진입점 (셸 uid). 명령은 위의 run·stop·status 가운데 하나다.
     *
     * @param args 첫 칸이 명령, run 이면 그 뒤에 목표Hz·폴링us·APK 경로·[패키지 이름·Pocketop uid·물러남 기억의 세대]
     */
    public static void main(String[] args) {
        String cmd = args.length > 0 ? args[0] : "";
        try {
            switch (cmd) {
                case RUN: run(args); break;
                case STOP: System.out.println(STATUS_HEAD + stop()); break;
                case STATUS: System.out.println(STATUS_HEAD + status()); break;
                default:
                    System.out.println(STATUS_HEAD + "모르는 명령 '" + cmd + "' (run <목표Hz> <폴링us> <APK> | stop | status)");
                    System.exit(2);
            }
        } catch (Throwable t) {
            // 상주가 소리 없이 사라지지 않게: 로그와 상태 파일에 남기고 끝낸다
            Log.e(TAG, cmd + " 가 예외로 끝남", t);
            if (record != null) {
                record.add("예외로 끝남: " + t.getClass().getName());
                record.flush();
            }
            if (cmd.equals(RUN)) writeStatus("상주가 예외로 끝남 (logcat " + TAG + ")");
            else System.out.println(STATUS_HEAD + "실패: " + cmd + " 가 예외로 끝남 (logcat " + TAG + ")");
            System.exit(1);
        }
        System.exit(0);
    }

    // ================= run =================
    private static void run(String[] args) {
        if (args.length < 4) {
            Log.w(TAG, "run 은 인자 셋(여섯): <목표Hz> <폴링us> <APK 경로> [Pocketop 패키지 Pocketop uid 세대]");
            System.exit(2);
        }
        int hz = Integer.parseInt(args[1]);
        long pollNs = Integer.parseInt(args[2]) * 1000L;
        int epoch = args.length >= 7 ? Integer.parseInt(args[6]) : 0;
        int me = android.os.Process.myPid();

        // 하나만 돈다. 내 인자는 /proc 에서 다시 읽는다: 남의 것과 같은 잣대로 견준다
        Residents.Proc self = Residents.read(me, MAIN);
        if (self == null) self = new Residents.Proc(me, Long.MAX_VALUE, List.of(args));
        Residents.Plan plan = Residents.plan(self, Residents.running(me, MAIN, RUN));
        for (int pid : plan.kill()) {
            Log.i(TAG, "인자가 다른 옛 상주 pid " + pid + " 를 내림: " + kill(pid));
        }
        if (plan.quit()) {
            Log.i(TAG, "상주 pid " + plan.twin() + " 가 이미 떠 있어 물러남");
            return;
        }

        String session;
        try {
            // adb 연결이 끊겨도 남게 제 세션으로 (셸이 & 로 띄운 자식이라 그룹 머리가 아니다)
            Os.setsid();
            session = "세션 분리";
        } catch (ErrnoException e) {
            session = "세션 분리 못 함";
            Log.w(TAG, "setsid 실패", e);
        }
        // 기록 스레드도 우선순위를 올리기 전에 뜬다 (첫 일이 스레드를 만든다)
        record = new ResidentLog(ResidentLog.RACE);
        // 우선순위를 올리기 전에 띄운다: 새 스레드는 만든 스레드의 nice 를 물려받는다 (문은 급하지 않다)
        // 다섯째 인자는 Pocketop 의 패키지 이름: 문 서명의 공개 키를 그 앱의 Provider 에게서 받는다 (ADR-0074)
        String door = args.length >= 6 && DoorKeys.validPackage(args[4])
                ? openClipDoor(DoorKeys.forPackage(args[4]), Integer.parseInt(args[5]), ClipDoor.describe(hz, Integer.parseInt(args[2]), epoch, args[3]))
                : "클립보드 문 없음";
        String priority;
        try {
            // 틈이 좁다: 폰이 바쁠 때 밀리지 않게 (셸 uid 로 안 되면 그대로 돈다)
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
            priority = "우선순위 올림";
        } catch (RuntimeException e) {
            priority = "우선순위 그대로";
            Log.w(TAG, "우선순위를 올리지 못함", e);
        }
        String begun = "상주 시작: pid " + me + ", 목표 " + hz + "Hz, 폴링 " + pollNs / 1000 + "us, " + session + ", " + priority + ", " + door;
        Log.i(TAG, begun);
        record.add(begun);
        writeStatus("상주 시작, 아직 연결 없음");

        warmUp(hz);
        Backoff backoff = new Backoff(hz, epoch, System::currentTimeMillis,
                new BackoffFiles(BACKOFF_MEMORY, HELD_BACK_FILE, e -> Log.w(TAG, "물러난 모니터의 기억을 쓰지 못함", e)));
        RaceLoop loop = new RaceLoop(new QtiDisplayConfig(QtiDisplayConfig.EXTERNAL), ConnectRaceMain::sfExternalActiveMode,
                new RaceLoop.Clock() {
                    @Override public long nanos() { return System.nanoTime(); }
                    @Override public long awakeOrAsleep() { return android.os.SystemClock.elapsedRealtimeNanos(); }
                }, new SamsungPlugHint(), new RaceLoop.Report() {
                    @Override public void log(boolean warn, String line) {
                        if (warn) Log.w(TAG, line); else Log.i(TAG, line);
                        record.add(line);
                    }
                    @Override public void status(String line) { writeStatus(line); }
                }, backoff, hz, pollNs);
        while (true) {
            long ns = loop.tick();
            if (ns > 0) LockSupport.parkNanos(ns);
        }
    }

    /**
     * 예열: 첫 연결의 그 몇 ms 에 클래스 읽기·첫 바인더 호출이 끼지 않게 경주가 지나는 길을 미리 지난다.
     * <ol>
     * <li>Java 쪽: 가짜 표로 경주를 통째로 돌린다 ({@link Rehearsal}). HAL 을 부르지 않는다.</li>
     * <li>바인더 쪽: 고리가 부를 바로 그 호출({@code isDisplayConnected(EXTERNAL)})을 재 둔다. 이것이 안 되면 HAL 을 못 부르는 것이다.</li>
     * </ol>
     * 진짜 HAL 의 모드 읽기는 데울 수 없다: 외부 화면은 아직 없고, 내장 화면은 이 폰(S24U)의 HAL 이 모드 수·지금 모드·모드 값을
     * 모두 거절한다 (12-05 실기: 메서드 4·5·7). 처음 구현은 내장 화면의 표를 읽으려다 첫 호출에서 예열이 통째로 건너뛰어졌다.
     */
    private static void warmUp(int hz) {
        int won = Rehearsal.run(hz, WARMUP);
        String polls;
        try {
            Hal external = new QtiDisplayConfig(QtiDisplayConfig.EXTERNAL);
            long t0 = System.nanoTime();
            for (int i = 0; i < WARMUP_POLLS; i++) external.connected();
            polls = "isDisplayConnected 한 번 ≈ " + (System.nanoTime() - t0) / WARMUP_POLLS / 1000 + "us";
        } catch (HalFailure e) {
            // 서비스가 없거나 답 모양이 다르다: 고리가 1초마다 다시 보고, 상태 줄에도 남는다
            polls = "isDisplayConnected 실패 (" + e.why + ")";
            writeStatus("예열에서 HAL 을 부르지 못함: " + e.why);
        }
        Log.i(TAG, "예열: 가짜 연결 " + WARMUP + "번 (이김 " + won + ") · " + polls);
    }

    // ================= 클립보드 문 =================
    /**
     * 127.0.0.1 의 빈 포트에 문을 열고 포트를 {@link ClipDoor#PORT_FILE} 에 적는다. 연결은 한 번에 하나씩, 상대가 Pocketop 의 uid 일 때만
     * 받는다. 문이 열리지 않거나 문 스레드가 죽어도 경주는 돈다 (Pocketop 은 앱 이름으로 넣는다 — 팝업이 뜬다). 한 줄 (로그용)
     */
    private static String openClipDoor(DoorAuth.Verifier app, int pocketopUid, String about) {
        ServerSocket ss;
        DoorAuth.Door door;
        try {
            ss = new ServerSocket(0, 4, InetAddress.getLoopbackAddress());
            // 제 키를 포트보다 먼저 적는다: 앱이 새 포트를 읽을 때 새 공개 키가 있게
            door = new DoorAuth.Door(app, DoorKeys.selfKey(ClipDoor.PORT_FILE));
            DoorAuth.writePort(ClipDoor.PORT_FILE, ss.getLocalPort());
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "클립보드 문을 열지 못함", e);
            return "클립보드 문 못 엶";
        }
        String where = ss.getInetAddress().getHostAddress() + ":" + ss.getLocalPort();
        int port = ss.getLocalPort();
        Thread t = new Thread(() -> {
            ShellClipboard clip = new ShellClipboard();
            Socket watching = null;   // 지켜보는 연결은 하나: 새로 부탁하면 앞의 것을 끊는다
            while (true) {
                Socket s = null;
                boolean handed = false;
                try {
                    s = ss.accept();
                    // 서명보다 먼저 상대의 uid: 다른 앱(옛 포트를 잡고 중계하는 것 포함)은 말을 섞기 전에 끊는다
                    int uid = DoorAuth.peerUid(s);
                    if (uid != pocketopUid) {
                        Log.w(TAG, "클립보드 문: 거절 — 상대 uid " + (uid < 0 ? "모름" : uid) + " 가 Pocketop(" + pocketopUid + ")이 아님");
                        continue;
                    }
                    DoorAuth.Deadline d = new DoorAuth.Deadline(s, DOOR_AUTH_MS);
                    // 글 내용은 쓰지 않는다: 바이트 수만 (복사한 글이 로그에 남으면 안 된다)
                    String did = ClipDoor.serve(d.in(), s.getOutputStream(), door, port, about, clip, () -> d.extend(DOOR_TEXT_MS));
                    Log.i(TAG, "클립보드 문: " + did);
                    if (did.equals(ClipDoor.WATCHING)) {
                        close(watching);
                        watchClipboard(s);
                        watching = s;
                        handed = true;
                    }
                } catch (Throwable e) {
                    // 무엇이 나도(너무 큰 글의 OutOfMemoryError 포함) 이 연결만 버린다: 상주와 경주가 같이 죽지 않게
                    Log.w(TAG, "클립보드 문: 연결 하나 실패 (" + e.getClass().getSimpleName() + ")");
                } finally {
                    if (!handed) close(s);
                }
            }
        }, "pocketop-clip-door");
        t.setDaemon(true);
        t.start();
        return "클립보드 문 " + where;
    }

    /** 확인을 마친 연결로 폰 클립보드를 지켜본다 ({@link ClipWatch}). 제 스레드에서 돌아 문은 바로 다음 연결을 받는다: 넣기와 물음이 밀리지 않게 */
    private static void watchClipboard(Socket s) throws IOException {
        s.setSoTimeout(0);   // 앱이 앞으로 올 때까지 몇 시간이라도 이어진다
        Thread t = new Thread(() -> {
            try {
                Log.i(TAG, "클립보드 지켜보기 끝: " + ClipWatch.run(s.getInputStream(), s.getOutputStream(), new ShellClipboard()));
            } catch (Throwable e) {
                Log.w(TAG, "클립보드 지켜보기 실패 (" + e.getClass().getSimpleName() + ")");
            } finally {
                close(s);
            }
        }, "pocketop-clip-eye");
        t.setDaemon(true);
        t.start();
    }

    private static void close(Socket s) {
        if (s == null) return;
        try { s.close(); }
        catch (IOException e) { /* 어차피 버리는 소켓이다 */ }
    }

    // ================= stop · status =================
    private static String stop() {
        List<Residents.Proc> all = Residents.running(android.os.Process.myPid(), MAIN, RUN);
        if (all.isEmpty()) return "상주 없음 (내릴 것 없음)";
        List<String> done = new ArrayList<>();
        for (Residents.Proc p : all) done.add("pid " + p.pid() + " " + kill(p.pid()));
        Log.i(TAG, "상주를 내림: " + String.join(", ", done));
        writeStatus("상주를 내림");
        return "상주 " + all.size() + "개를 내림 (" + String.join(", ", done) + ") — 지금 걸린 모드는 그대로, 다시 꽂으면 모니터의 선호 모드";
    }

    private static String kill(int pid) {
        try {
            Os.kill(pid, OsConstants.SIGKILL);
            return "내림";
        } catch (ErrnoException e) {
            Log.w(TAG, "pid " + pid + " 를 내리지 못함", e);
            return "내리지 못함";
        }
    }

    private static String status() {
        List<String> parts = new ArrayList<>();
        List<Residents.Proc> all = Residents.running(android.os.Process.myPid(), MAIN, RUN);
        if (all.isEmpty()) parts.add("상주 없음");
        for (Residents.Proc p : all) {
            List<String> a = p.args();
            parts.add("상주 pid " + p.pid() + (a.size() >= 3 ? " (목표 " + a.get(1) + "Hz, 폴링 " + a.get(2) + "us)" : ""));
        }
        Hal ext = new QtiDisplayConfig(QtiDisplayConfig.EXTERNAL);
        try {
            if (!ext.connected()) parts.add("외부 화면 없음");
            else {
                int active = ext.activeConfig();
                HalMode m = ext.mode(active);
                parts.add("외부 화면 HAL 모드 " + active + " = " + (m == null ? "모름" : m.describe()));
                SfDump.ActiveMode sf = sfExternalActiveMode();
                parts.add(sf == null ? "SF 모드 못 읽음"
                        : "SF 모드 " + sf.hwcId() + " = " + sf.resolution() + " " + String.format(Locale.ROOT, "%.2f", sf.hz()) + "Hz");
            }
        } catch (HalFailure e) {
            parts.add("HAL 을 부르지 못함: " + e.why);
        }
        HeldBack held = BackoffFiles.shown(HELD_BACK_FILE);
        if (held.now()) parts.add("물러남: " + held.goalHz() + "Hz 를 버티지 못해 " + held.usedHz() + "Hz");
        String last = readStatus();
        parts.add("마지막: " + (last == null ? "기록 없음" : last));
        return String.join(" · ", parts);
    }

    // ================= 상태 파일 =================
    /** 한 줄을 시각과 함께 갈아 쓴다 ({@link RaceRecord}: 앱이 꽂은 뒤 읽어 앱 로그에 옮기게 모두 읽기) */
    private static void writeStatus(String line) {
        try {
            RaceRecord.write(STATUS_FILE, line, new Date());
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "상태 파일을 쓰지 못함: " + STATUS_FILE, e);
        }
    }

    private static String readStatus() { return RaceRecord.read(STATUS_FILE); }

    // ================= SurfaceFlinger 의 눈 =================
    /** PATH 를 타지 않게 절대 경로로 (상주는 Pocketop 이 준 환경으로 오래 돈다) */
    private static final String DUMPSYS = "/system/bin/dumpsys";

    /** {@code dumpsys SurfaceFlinger --displays} 의 외부 화면 activeMode (셸 uid 라 읽을 수 있다). 못 읽으면 null */
    private static SfDump.ActiveMode sfExternalActiveMode() {
        Process p = null;
        try {
            // -t 3: dumpsys 가 스스로 3초에 끊는다 (SF 가 막혀도 고리가 서지 않게)
            p = new ProcessBuilder(DUMPSYS, "-t", "3", "SurfaceFlinger", "--displays").redirectErrorStream(true).start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < (4 << 20)) out.write(buf, 0, n);
            }
            p.waitFor(1, TimeUnit.SECONDS);
            return SfDump.externalActiveMode(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "dumpsys SurfaceFlinger 를 돌리지 못함", e);
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (p != null) p.destroy();
        }
    }
}
