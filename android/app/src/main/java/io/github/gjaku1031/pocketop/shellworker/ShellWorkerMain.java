package io.github.gjaku1031.pocketop.shellworker;

import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import io.github.gjaku1031.pocketop.door.DoorAuth;
import io.github.gjaku1031.pocketop.door.DoorKeys;
import io.github.gjaku1031.pocketop.door.ResidentLog;
import io.github.gjaku1031.pocketop.door.Residents;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 일꾼 상주의 진입점 (ADR-0073). <b>앱 프로세스가 아니다</b>: 앱이 제 셸 권한(게스트 adb, ADR-0025)으로
 * {@code CLASSPATH=<APK> app_process /system/bin io.github.gjaku1031.pocketop.shellworker.ShellWorkerMain <명령>} 을 돌린다 ({@link WorkerShell}).
 * 셸 uid 라야 {@code am kill-all}·{@code sfdo}·{@code dumpsys SurfaceFlinger}·{@code /proc/stat} 을 쓸 수 있다.
 * <ul>
 * <li>{@code run <APK 경로> <토큰> <앱 uid>}: 상주. 문({@link WorkerDoor})을 열고 정해 둔 일({@link WorkerVerb})만 받는다. 스스로 재거나 돌지 않는다:
 *   부탁이 없으면 문 앞에서 잠자고 있다(배터리). APK 경로는 {@link WorkerVerb#WHO} 의 답이자 명령 줄의 인자다: 앱이 새로 깔리면 인자가 달라져
 *   새 상주가 옛것을 갈아 치운다 ({@link Residents}).</li>
 * <li>{@code stop}: 상주를 모두 내린다.</li>
 * <li>{@code status}: 한 줄 ({@value #STATUS_HEAD} 로 시작).</li>
 * </ul>
 * 연결 순간 경주·입력 상주와는 다른 프로세스다: 한쪽이 죽어도 다른 쪽은 돈다. 로그 태그 {@value #TAG} (셸 uid 의 로그라 앱 로그에는 없다).
 */
@NotShown("셸 프로세스의 로그와 상태 줄")
public final class ShellWorkerMain {
    public static final String TAG = "PocketopWorker";
    public static final String RUN = "run", STOP = "stop", STATUS = "status";
    /** status·stop 이 내는 한 줄의 머리 */
    public static final String STATUS_HEAD = "일꾼 상주 상태: ";
    private static final String MAIN = ShellWorkerMain.class.getName();
    /** 문에 붙은 쪽이 서로 확인을 마칠 때까지, 확인 뒤 일을 마칠 때까지의 시한 */
    private static final int DOOR_AUTH_MS = 1_000, DOOR_JOB_MS = 15_000;
    /** 프로그램 하나의 시한 (dumpsys 는 스스로 5초에 끊는다) */
    private static final long EXEC_MS = 8_000;

    /** 문제 보고에 실을 이번 실행의 기록 (run 만). 예외로 끝난 까닭도 여기 남아 다음 상주가 넘겨준다 */
    private static ResidentLog record;

    private ShellWorkerMain() { }

    /**
     * {@code app_process} 가 부르는 진입점 (셸 uid). 명령은 위의 run·stop·status 가운데 하나다.
     *
     * @param args 첫 칸이 명령, run 이면 그 뒤에 APK 경로·토큰·앱 uid
     */
    public static void main(String[] args) {
        String cmd = args.length > 0 ? args[0] : "";
        try {
            switch (cmd) {
                case RUN: run(args); break;
                case STOP: System.out.println(STATUS_HEAD + stop()); break;
                case STATUS: System.out.println(STATUS_HEAD + status()); break;
                default:
                    System.out.println(STATUS_HEAD + "모르는 명령 (run <APK> <앱 패키지> <앱 uid> | stop | status)");
                    System.exit(2);
            }
        } catch (Throwable t) {
            Log.e(TAG, cmd + " 가 예외로 끝남", t);
            if (record != null) {
                record.add("예외로 끝남: " + t.getClass().getName());
                record.flush();
            }
            if (!cmd.equals(RUN)) System.out.println(STATUS_HEAD + "실패: " + cmd + " 가 예외로 끝남 (logcat " + TAG + ")");
            System.exit(1);
        }
        System.exit(0);
    }

    // ================= run =================
    private static void run(String[] args) throws IOException {
        if (args.length < 4 || !args[3].matches("\\d{1,9}") || !DoorKeys.validPackage(args[2])) {
            Log.w(TAG, "run 은 인자 셋: <APK 경로> <앱 패키지> <앱 uid>");
            System.exit(2);
        }
        String apk = args[1];
        // 앱의 서명은 Provider 에게서 받은 공개 키로 확인한다. 제 증명은 문을 열 때 만드는 제 키로 한다 (ADR-0074)
        DoorAuth.Verifier appKey = DoorKeys.forPackage(args[2]);
        int appUid = Integer.parseInt(args[3]);
        int me = android.os.Process.myPid();

        // 하나만 돈다. 내 인자는 /proc 에서 다시 읽는다: 남의 것과 같은 잣대로 견준다
        Residents.Proc self = Residents.read(me, MAIN);
        if (self == null) self = new Residents.Proc(me, Long.MAX_VALUE, List.of(args));
        Residents.Plan plan = Residents.plan(self, Residents.running(me, MAIN, RUN));
        for (int pid : plan.kill()) Log.i(TAG, "인자가 다른 옛 일꾼 상주 pid " + pid + " 를 내림: " + kill(pid));
        if (plan.quit()) {
            Log.i(TAG, "일꾼 상주 pid " + plan.twin() + " 가 이미 떠 있어 물러남");
            return;
        }
        record = new ResidentLog(ResidentLog.WORKER);
        String session;
        try {
            // adb 연결이 끊겨도 남게 제 세션으로 (셸이 & 로 띄운 자식이라 그룹 머리가 아니다)
            Os.setsid();
            session = "세션 분리";
        } catch (ErrnoException e) {
            session = "세션 분리 못 함";
            Log.w(TAG, "setsid 실패", e);
        }
        // 급하지 않은 일이다: 폰이 바쁠 때 앞의 앱을 밀지 않게
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);

        ServerSocket door = new ServerSocket(0, 4, InetAddress.getLoopbackAddress());
        // 제 키는 물러나지 않기로 정한 뒤, 포트보다 먼저 적는다: 떠 있는 쌍둥이의 공개 키를 덮지 않고, 앱이 새 포트를 읽을 때 새 공개 키가 있게
        DoorAuth.Door verifier = new DoorAuth.Door(appKey, DoorKeys.selfKey(WorkerDoor.PORT_FILE));
        DoorAuth.writePort(WorkerDoor.PORT_FILE, door.getLocalPort());
        boolean[] quit = {false};
        WorkerJobs jobs = new WorkerJobs(PHONE, apk, args[2], appUid, io.github.gjaku1031.pocketop.capability.Api.level(), () -> quit[0] = true,
                io.github.gjaku1031.pocketop.panel.ResidentPanel.open(apk, args[2], appUid));
        WorkerLimits limits = new WorkerLimits();
        say("일꾼 상주 시작: pid " + me + ", 문 127.0.0.1:" + door.getLocalPort() + ", 앱 uid " + appUid + ", " + session);
        // 연결은 한 번에 하나씩: 일이 겹치지 않고(메모리 정리와 SF 덤프), 프로세스가 커지지 않는다. 화면 기록 모으기만 비켜 준다 (DoorTurns)
        DoorTurns.run(door, () -> quit[0], (s, pass) -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            try {
                // 서명보다 먼저 상대의 uid: 다른 앱은 말을 섞기 전에 끊는다
                String no = WorkerDoor.admit(DoorAuth.peerUid(s), appUid);
                if (no != null) {
                    Log.w(TAG, "문: " + no);
                    record.add("문: " + no);
                    return;
                }
                DoorAuth.Deadline d = new DoorAuth.Deadline(s, DOOR_AUTH_MS);
                String did = WorkerDoor.serve(d.in(), s.getOutputStream(), verifier, door.getLocalPort(), DoorTurns.passing(jobs, pass), limits, SystemClock.elapsedRealtime(),
                        () -> d.extend(DOOR_JOB_MS));
                Log.i(TAG, "문: " + did);
                // 사용량은 패널이 보이는 내내 2초마다 온다: 기록을 다 채운다
                if (!did.startsWith(WorkerVerb.USAGE.wire())) record.add("문: " + did);
            } catch (Throwable e) {
                // 무엇이 나도 이 연결만 버린다: 상주가 같이 죽지 않게
                Log.w(TAG, "문: 연결 하나 실패 (" + e.getClass().getSimpleName() + ")");
                record.add("문: 연결 하나 실패 (" + e.getClass().getSimpleName() + ")");
            }
        });
        say("일꾼 상주 끝 (앱이 끝내라고 함)");
        record.flush();
    }

    /** 로그와 기록 파일 둘 다 */
    private static void say(String line) {
        Log.i(TAG, line);
        record.add(line);
    }

    /** 상주가 폰에 닿는 길: 프로그램은 셸 없이 인자 배열로 띄운다 */
    private static final WorkerJobs.Phone PHONE = new WorkerJobs.Phone() {
        @Override public WorkerDoor.Done exec(List<String> argv) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int exit = run(argv, EXEC_MS, in -> {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (out.size() < WorkerDoor.MAX_OUT) out.write(buf, 0, Math.min(n, WorkerDoor.MAX_OUT - out.size()));
                }
            });
            // 프로그램이 없다 (sfdo 가 없는 안드로이드): 셸 길의 'not found' 와 같게 읽힌다
            if (exit == NOT_RUN) return new WorkerDoor.Done(127, argv.get(0).substring(argv.get(0).lastIndexOf('/') + 1) + ": inaccessible or not found\n");
            return new WorkerDoor.Done(exit, new String(out.toByteArray(), StandardCharsets.UTF_8));
        }

        @Override public WorkerDoor.Done lines(List<String> argv, long ms, java.util.function.UnaryOperator<String> line, int max) {
            DisplayLog.Tail tail = new DisplayLog.Tail(line, max);
            int exit = run(argv, ms, in -> {
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                for (String l; (l = r.readLine()) != null; ) tail.add(l);
            });
            return new WorkerDoor.Done(exit == NOT_RUN ? 127 : exit, tail.text());
        }

        /** 실행하지 못했다 (프로그램의 종료 값과 겹치지 않는 수) */
        private static final int NOT_RUN = -1;

        /** 프로그램의 출력을 끝까지 읽는 쪽 */
        interface Reading { void from(InputStream in) throws IOException; }

        /** 띄우고, 출력을 읽히고, 종료 값을 준다. 시한을 넘겼으면 124, 실행하지 못했으면 {@link #NOT_RUN} */
        private int run(List<String> argv, long ms, Reading reading) {
            Process p;
            try {
                p = new ProcessBuilder(argv).redirectErrorStream(true).start();
            } catch (IOException e) {
                return NOT_RUN;
            }
            // 출력 없이 서는 프로그램도 시한에 끊는다: 지킴 스레드가 죽이면 읽기가 끝난다
            Process running = p;
            boolean[] late = {false};
            Thread watch = new Thread(() -> {
                try { if (!running.waitFor(ms, TimeUnit.MILLISECONDS)) { late[0] = true; running.destroyForcibly(); } }
                catch (InterruptedException ignored) { /* 끝났다 */ }
            }, "pocketop-worker-watch");
            watch.setDaemon(true);
            watch.start();
            try (InputStream in = p.getInputStream()) {
                reading.from(in);
            } catch (IOException e) {
                // 죽인 프로세스의 파이프가 닫혔다
            }
            try {
                return p.waitFor(ms, TimeUnit.MILLISECONDS) && !late[0] ? p.exitValue() : 124;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return 124;
            } finally {
                watch.interrupt();
                p.destroy();
            }
        }

        @Override public String read(String path) {
            try (FileInputStream in = new FileInputStream(path)) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && b.size() < (1 << 20)) b.write(buf, 0, n);
                return b.toString(StandardCharsets.UTF_8.name());
            } catch (IOException e) {
                return null;
            }
        }

        @Override public boolean exists(String path) { return new java.io.File(path).exists(); }

        @Override public void sleep(long ms) { SystemClock.sleep(ms); }
    };

    // ================= stop · status =================
    private static String stop() {
        List<Residents.Proc> all = Residents.running(android.os.Process.myPid(), MAIN, RUN);
        if (all.isEmpty()) return "상주 없음 (내릴 것 없음)";
        List<String> done = new ArrayList<>();
        for (Residents.Proc p : all) done.add("pid " + p.pid() + " " + kill(p.pid()));
        return "일꾼 상주를 내림 (" + String.join(", ", done) + ")";
    }

    private static String status() {
        List<Residents.Proc> all = Residents.running(android.os.Process.myPid(), MAIN, RUN);
        if (all.isEmpty()) return "상주 없음";
        List<String> parts = new ArrayList<>();
        for (Residents.Proc p : all) parts.add("pid " + p.pid());
        return "일꾼 상주 " + String.join(", ", parts) + " · 문 포트 " + DoorAuth.readPort(WorkerDoor.PORT_FILE);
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
}
