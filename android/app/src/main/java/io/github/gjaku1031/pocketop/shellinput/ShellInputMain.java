package io.github.gjaku1031.pocketop.shellinput;

import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;

import io.github.gjaku1031.pocketop.door.DoorAuth;
import io.github.gjaku1031.pocketop.door.DoorKeys;
import io.github.gjaku1031.pocketop.door.Residents;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 입력 상주의 진입점 (ADR-0037). <b>앱 프로세스가 아니다</b>: 앱이 제 셸 권한(게스트 adb, ADR-0025)으로
 * {@code CLASSPATH=<APK> app_process /system/bin io.github.gjaku1031.pocketop.shellinput.ShellInputMain <명령>} 을 돌린다.
 * 셸 uid 라야 입력 장치를 직접 읽고 독점할 수 있다. 그렇게 읽은 키보드·마우스는 다른 앱이 앞에 있어도 앱에 온다.
 * <ul>
 * <li>{@code run <APK 경로> <토큰> <앱 uid>}: 상주. 입력 문({@link InputDoor})을 열고 앱을 기다린다. 앱이 붙어 부탁하기 전에는
 *   장치를 열지 않는다 ({@link InputRelay}). APK 경로는 쓰지 않고 명령 줄에만 남긴다: 앱이 새로 깔리면 인자가 달라져 새 상주가 옛것을
 *   갈아 치운다 ({@link Residents}). 토큰은 명령 줄에 남는다: 남의 프로세스의 명령 줄은 셸만 읽는다.</li>
 * <li>{@code stop}: 상주를 모두 내린다. 독점은 프로세스가 죽을 때 커널이 푼다.</li>
 * <li>{@code status}: 한 줄 ({@value #STATUS_HEAD} 로 시작): 상주가 떠 있는지와 문의 포트.</li>
 * </ul>
 * 연결 순간 경주의 상주({@code connectrace.ConnectRaceMain})와는 다른 프로세스다: 한쪽이 죽어도 다른 쪽은 돈다.
 * 로그 태그 {@value #TAG} (셸 uid 의 로그라 앱 로그에는 없다). <b>친 키와 토큰은 로그에 남기지 않는다.</b>
 */
@NotShown("셸 프로세스의 로그와 상태 줄")
public final class ShellInputMain {
    public static final String TAG = InputRelay.TAG;
    public static final String RUN = "run", STOP = "stop", STATUS = "status";
    /** status·stop 이 내는 한 줄의 머리 (앱이 app_process 의 다른 출력과 가려 읽는다) */
    public static final String STATUS_HEAD = "입력 상주 상태: ";
    /** 떠 있으면 그 뒤가 이렇게 시작한다 ({@link InputShell#running}) */
    static final String RUNNING = "입력 상주 pid ";
    private static final String MAIN = ShellInputMain.class.getName();
    /** 문에 붙은 쪽이 서로 확인을 마칠 때까지의 시한 (느린 쪽이 문을 붙잡지 못하게) */
    private static final int DOOR_AUTH_MS = 1_000;
    /** 장치를 쥔 동안 고리가 깨는 간격: 멈춘 앱을 {@link InputRelay#SILENCE_NS} 안에 가려낸다. 쥔 것이 없으면 깨지 않는다 */
    private static final int TICK_MS = 250;
    /** 지킴 스레드가 고리의 박자를 보는 간격 ({@link LoopGuard}) */
    private static final int GUARD_MS = 500;
    /** 지킴 스레드가 프로세스를 끝낼 때의 종료 값 */
    private static final int EXIT_STALLED = 3;
    private static final String DUMPSYS = "/system/bin/dumpsys";
    /** linux/socket.h 의 값 (안드로이드가 도는 모든 CPU 에서 같다). OsConstants 에는 없다 */
    private static final int MSG_DONTWAIT = 0x40, MSG_NOSIGNAL = 0x4000;

    private ShellInputMain() { }

    /**
     * {@code app_process} 가 부르는 진입점 (셸 uid). 명령은 run·stop·status 가운데 하나다.
     *
     * @param args 첫 칸이 명령, run 이면 그 뒤에 APK 경로·앱 패키지·앱 uid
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
            // 소리 없이 사라지지 않게 남기고 끝낸다. 프로세스가 끝나면 커널이 독점을 푼다
            Log.e(TAG, cmd + " 가 예외로 끝남", t);
            if (!cmd.equals(RUN)) System.out.println(STATUS_HEAD + "실패: " + cmd + " 가 예외로 끝남 (logcat " + TAG + ")");
            System.exit(1);
        }
        System.exit(0);
    }

    // ================= run =================
    private static void run(String[] args) throws IOException, ErrnoException {
        if (args.length < 4 || !args[3].matches("\\d{1,9}") || !DoorKeys.validPackage(args[2])) {
            Log.w(TAG, "run 은 인자 셋: <APK 경로> <앱 패키지> <앱 uid>");
            System.exit(2);
        }
        // 앱의 서명은 Provider 에게서 받은 공개 키로 확인한다. 제 증명은 문을 열 때 만드는 제 키로 한다 (ADR-0074)
        DoorAuth.Verifier appKey = DoorKeys.forPackage(args[2]);
        int appUid = Integer.parseInt(args[3]);
        int me = android.os.Process.myPid();

        // 하나만 돈다. 내 인자는 /proc 에서 다시 읽는다: 남의 것과 같은 잣대로 견준다
        Residents.Proc self = Residents.read(me, MAIN);
        if (self == null) self = new Residents.Proc(me, Long.MAX_VALUE, List.of(args));
        Residents.Plan plan = Residents.plan(self, Residents.running(me, MAIN, RUN));
        for (int pid : plan.kill()) Log.i(TAG, "인자가 다른 옛 입력 상주 pid " + pid + " 를 내림: " + kill(pid));
        if (plan.quit()) {
            Log.i(TAG, "입력 상주 pid " + plan.twin() + " 가 이미 떠 있어 물러남");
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

        ServerSocket door = new ServerSocket(0, 4, InetAddress.getLoopbackAddress());
        // 제 키는 물러나지 않기로 정한 뒤, 포트보다 먼저 적는다: 떠 있는 쌍둥이의 공개 키를 덮지 않고, 앱이 새 포트를 읽을 때 새 공개 키가 있게
        DoorAuth.Door verifier = new DoorAuth.Door(appKey, DoorKeys.selfKey(InputDoor.PORT_FILE));
        DoorAuth.writePort(InputDoor.PORT_FILE, door.getLocalPort());
        FileDescriptor[] wake = Os.pipe();
        Queue<Socket> admitted = new ConcurrentLinkedQueue<>();
        PhoneDevices devices = new PhoneDevices();
        InputRelay relay = new InputRelay(devices, new KeyInjector(), Evdev.RECORD_BYTES);
        LoopGuard guard = new LoopGuard(relay::holdingDevices, System.nanoTime());
        // 우선순위를 올리기 전에 띄운다: 새 스레드는 만든 스레드의 nice 를 물려받는다 (문과 지킴은 급하지 않다)
        startDoor(door, verifier, appUid, admitted, wake[1]);
        startGuard(guard);
        String priority;
        try {
            // 키와 마우스가 지나는 길이다: 폰이 바쁠 때 밀리지 않게 (셸 uid 로 안 되면 그대로 돈다)
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
            priority = "우선순위 올림";
        } catch (RuntimeException e) {
            priority = "우선순위 그대로";
            Log.w(TAG, "우선순위를 올리지 못함", e);
        }
        Log.i(TAG, "입력 상주 시작: pid " + me + ", 문 127.0.0.1:" + door.getLocalPort() + ", 앱 uid " + appUid + ", " + session + ", " + priority);

        loop(wake[0], admitted, devices, relay, guard);
        Log.i(TAG, "입력 상주 끝 (앱이 끝내라고 함)");
    }

    /**
     * 지킴 스레드 ({@link LoopGuard}): 장치를 쥔 채 본 고리가 서면 프로세스를 끝낸다. 끝내기는 halt 다: 선 고리가 쥔 잠금을 기다리지 않는다.
     * 끝나면 커널이 독점을 풀고, 앱은 연결이 끊긴 것을 보고 지금 방식으로 돌아간다
     */
    private static void startGuard(LoopGuard guard) {
        Thread t = new Thread(() -> {
            while (true) {
                SystemClock.sleep(GUARD_MS);
                if (!guard.stalled(System.nanoTime())) continue;
                Log.e(TAG, "장치를 쥔 채 본 고리가 " + LoopGuard.STALL_NS / 1_000_000_000L + "초 넘게 돌지 않음: 프로세스를 끝낸다 (커널이 독점을 푼다)");
                Runtime.getRuntime().halt(EXIT_STALLED);
            }
        }, "pocketop-input-guard");
        t.setDaemon(true);
        t.start();
    }

    /**
     * 문 스레드: 연결은 한 번에 하나씩 확인하고, 확인된 것만 고리에 넘긴다. 고리는 확인 안 된 쪽의 말을 기다리느라 서지 않는다.
     * 상대의 uid 가 앱의 것이 아니면 말을 섞기 전에 끊는다
     */
    private static void startDoor(ServerSocket door, DoorAuth.Door verifier, int appUid, Queue<Socket> admitted, FileDescriptor wake) {
        Thread t = new Thread(() -> {
            while (true) {
                Socket s = null;
                try {
                    s = door.accept();
                    int uid = DoorAuth.peerUid(s);
                    if (uid != appUid) {
                        Log.w(TAG, "입력 문: 거절 — 상대 uid " + (uid < 0 ? "모름" : uid) + " 가 앱(" + appUid + ")이 아님");
                        s.close();
                        continue;
                    }
                    DoorAuth.Refusal no = InputDoor.admit(new DoorAuth.Deadline(s, DOOR_AUTH_MS).in(), s.getOutputStream(), verifier, door.getLocalPort());
                    if (no != null) {
                        Log.w(TAG, "입력 문: 거절 — " + (no == DoorAuth.Refusal.PROOF ? "앱의 서명이 아님" : "형식이 틀림"));
                        s.close();
                        continue;
                    }
                    s.setSoTimeout(0);
                    // 사건은 작고 잦다: 모아 보내느라 늦지 않게
                    s.setTcpNoDelay(true);
                    admitted.add(s);
                    Os.write(wake, new byte[]{1}, 0, 1);
                } catch (Throwable e) {
                    // 무엇이 나도 이 연결만 버린다: 상주가 같이 죽지 않게
                    Log.w(TAG, "입력 문: 연결 하나 실패 (" + e.getClass().getSimpleName() + ")");
                    closeQuietly(s);
                    SystemClock.sleep(200);
                }
            }
        }, "pocketop-input-door");
        t.setDaemon(true);
        t.start();
    }

    /**
     * 본 고리: 깨움 파이프(새 연결), 앱 소켓(명령), 열린 장치(사건)를 한꺼번에 기다린다. 판단은 모두 {@link InputRelay} 가 한다.
     * 여기서 예외가 나가면 프로세스가 끝나고, 독점은 커널이 푼다
     */
    private static void loop(FileDescriptor wake, Queue<Socket> admitted, PhoneDevices devices, InputRelay relay, LoopGuard guard)
            throws ErrnoException {
        byte[] buf = new byte[256];
        AppSocket app = null;
        while (!relay.quit()) {
            List<String> nodes = new ArrayList<>();
            List<StructPollfd> fds = new ArrayList<>();
            fds.add(pollIn(wake));
            AppSocket polled = app;
            if (polled != null) fds.add(pollIn(polled.fd));
            devices.listOpen(nodes, fds);
            try {
                Os.poll(fds.toArray(new StructPollfd[0]), relay.holdingDevices() ? TICK_MS : -1);
            } catch (ErrnoException e) {
                if (e.errno != OsConstants.EINTR) throw e;
                continue;
            }
            long now = System.nanoTime();
            // 깬 바로 뒤에 박자를 준다: 이 뒤의 일(장치 목록·눌린 키 읽기)이 서면 지킴 스레드가 본다
            guard.beat(now);
            // 장치 먼저: 판단이 장치를 닫거나 새로 열어도 이름으로 찾으니 닫힌 것은 건너뛴다
            int first = polled == null ? 1 : 2;
            for (int i = 0; i < nodes.size(); i++) if (fds.get(first + i).revents != 0) relay.readable(nodes.get(i), now);
            if (polled != null && !polled.closed && fds.get(1).revents != 0) {
                int n = polled.receive(buf);
                if (n < 0) relay.clientGone();
                else if (n > 0) relay.command(buf, n, now);
            }
            if (fds.get(0).revents != 0) {
                try {
                    Os.read(wake, buf, 0, buf.length);
                } catch (IOException e) {
                    Log.w(TAG, "깨움 파이프를 읽지 못함", e);
                }
                for (Socket s = admitted.poll(); s != null; s = admitted.poll()) {
                    AppSocket next = AppSocket.wrap(s);
                    if (next == null) continue;
                    // 옛 연결은 판단이 끊는다
                    relay.attach(next, now);
                    app = next;
                }
            }
            relay.tick(now);
            if (app != null && app.closed) app = null;
        }
    }

    private static StructPollfd pollIn(FileDescriptor fd) {
        StructPollfd p = new StructPollfd();
        p.fd = fd;
        p.events = (short) OsConstants.POLLIN;
        return p;
    }

    /** 붙은 앱의 소켓. 보내기는 기다리지 않는다: 앱이 읽지 않아 밀리면 멈춘 앱으로 본다 */
    private static final class AppSocket implements InputRelay.Client {
        private final Socket socket;
        private final ParcelFileDescriptor dup;
        final FileDescriptor fd;
        boolean closed;

        private AppSocket(Socket socket, ParcelFileDescriptor dup) {
            this.socket = socket;
            this.dup = dup;
            fd = dup.getFileDescriptor();
        }

        static AppSocket wrap(Socket s) {
            ParcelFileDescriptor dup = null;
            try {
                // 소켓의 fd 를 하나 더 얻는다: 기다리기(poll)와 기다리지 않는 보내기는 fd 로만 된다
                dup = ParcelFileDescriptor.fromSocket(s);
            } catch (RuntimeException e) {
                Log.w(TAG, "앱 소켓의 fd 를 얻지 못함", e);
            }
            if (dup == null) {
                closeQuietly(s);
                return null;
            }
            return new AppSocket(s, dup);
        }

        @Override public boolean send(byte[] b, int len) {
            if (closed) return false;
            try {
                // 일부만 들어가면 메시지가 어긋난다: 그것도 못 보낸 것이다 (판단이 끊는다)
                return Os.sendto(fd, b, 0, len, MSG_DONTWAIT | MSG_NOSIGNAL, null, 0) == len;
            } catch (ErrnoException | IOException e) {
                return false;
            }
        }

        /** 와 있는 명령. 없으면 0, 끊겼으면 -1 */
        int receive(byte[] buf) {
            try {
                int n = Os.recvfrom(fd, buf, 0, buf.length, MSG_DONTWAIT, null);
                return n == 0 ? -1 : n;
            } catch (ErrnoException e) {
                return e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR ? 0 : -1;
            } catch (IOException e) {
                return -1;
            }
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            try {
                dup.close();
            } catch (IOException e) {
                Log.w(TAG, "앱 소켓을 닫지 못함", e);
            }
            closeQuietly(socket);
        }
    }

    /** 이 폰의 장치: 목록은 {@code dumpsys input} 에서 ({@link DeviceCatalog}), 열기는 {@link Evdev} */
    private static final class PhoneDevices implements InputRelay.Devices, DeviceCatalog.Source {
        private static final File DEV = new File("/dev/input");
        private final DeviceCatalog catalog = new DeviceCatalog(this);
        private final Map<String, Evdev> open = new LinkedHashMap<>();

        @Override public ExternalDevices.Scan scan(long now) { return catalog.scan(now); }

        @Override public InputRelay.Device open(ExternalDevices.Identity id) {
            Evdev e = Evdev.open(id.node());
            if (e != null) open.put(id.node(), e);
            return e;
        }

        /** 열려 있는 장치의 이름과 기다릴 fd 를 같은 순서로 더한다. 닫힌 것은 잊는다 */
        void listOpen(List<String> nodes, List<StructPollfd> fds) {
            open.values().removeIf(e -> e.fd() == null);
            for (Map.Entry<String, Evdev> e : open.entrySet()) {
                nodes.add(e.getKey());
                fds.add(pollIn(e.getValue().fd()));
            }
        }

        @Override public Set<String> nodes() {
            String[] names = DEV.list();
            if (names == null) return null;
            Set<String> out = new HashSet<>();
            for (String n : names) if (n.startsWith("event")) out.add(n);
            return out;
        }

        @Override public long created(String node) { return new File(DEV, node).lastModified(); }

        @Override public String dump() {
            Process p = null;
            try {
                // -t 2: dumpsys 가 스스로 2초에 끊는다 (system_server 가 막혀도 고리가 오래 서지 않게)
                p = new ProcessBuilder(DUMPSYS, "-t", "2", "input").redirectErrorStream(true).start();
                try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    return ExternalDevices.section(in);
                }
            } catch (IOException e) {
                Log.w(TAG, "dumpsys input 을 돌리지 못함", e);
                return null;
            } finally {
                if (p != null) p.destroy();
            }
        }
    }

    // ================= stop · status =================
    private static String stop() {
        List<Residents.Proc> all = Residents.running(android.os.Process.myPid(), MAIN, RUN);
        if (all.isEmpty()) return "입력 상주 없음 (내릴 것 없음)";
        List<String> done = new ArrayList<>();
        for (Residents.Proc p : all) done.add("pid " + p.pid() + " " + kill(p.pid()));
        Log.i(TAG, "입력 상주를 내림: " + String.join(", ", done));
        return "입력 상주 " + all.size() + "개를 내림 (" + String.join(", ", done) + ")";
    }

    private static String status() {
        List<Residents.Proc> all = Residents.running(android.os.Process.myPid(), MAIN, RUN);
        if (all.isEmpty()) return "입력 상주 없음";
        List<String> parts = new ArrayList<>();
        // 인자(토큰이 있다)는 찍지 않는다
        for (Residents.Proc p : all) parts.add(RUNNING + p.pid());
        int port = DoorAuth.readPort(InputDoor.PORT_FILE);
        parts.add(port < 0 ? "문의 포트 모름" : "문 127.0.0.1:" + port);
        return String.join(" · ", parts);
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

    private static void closeQuietly(Socket s) {
        if (s == null) return;
        try {
            s.close();
        } catch (IOException e) {
            Log.w(TAG, "소켓을 닫지 못함", e);
        }
    }
}
