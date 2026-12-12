package io.github.gjaku1031.pocketop.pacesetter;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 게스트 우분투의 adb 를 띄우는 운영 adapter (#242, ADR-0025). 뒷 스레드에서만 부른다.
 * <ul>
 * <li>adb 의 HOME 은 {@code files/pacesetter-adb}: 페어링 키({@code .android/adbkey})가 linuxfs 밖이고 Deck 백업의 앱 파일 담는 목록에도
 *   없어 백업에 들어가지 않고 (ADR-0023), 게스트에서 사용자가 쓰는 adb 와도 섞이지 않는다. 앱 files 폴더는 게스트에서도 같은 경로다
 *   ({@code LinuxRuntime.binds}).</li>
 * <li>서버는 거는 동안만 앞쪽에서 띄운다 ({@code server nodaemon}): 기본 길(fork 뒤 자기 실행 파일을 다시 exec)은
 *   게스트가 ld.so 로 뜨는 탓에 믿기 어렵고, 끝나면 확실히 내려야 한다 (소켓이 열린 동안은 셸 권한이 열려 있다).</li>
 * </ul>
 */
final class GuestAdb implements PacesetterFlow.Adb {
    /** Debian adb 의 진짜 파일. /usr/bin/adb 는 이리로 가는 링크다: 설치 확인은 호스트에서 파일로 보므로 링크가 아닌 이 경로를 쓴다 */
    static final String ADB = "/usr/lib/android-sdk/platform-tools/adb";
    private static final long SERVER_UP_MS = 5_000, KILL_MS = 3_000;
    /** 출력 상한: --displays 를 모르는 SF 는 전체 덤프(≈600KB)를 낸다 */
    private static final int MAX_OUT = 4 << 20;

    private final File home, socket;
    private final AdbCommands cmd;
    private Process server;
    private ByteArrayOutputStream serverLog = new ByteArrayOutputStream();

    GuestAdb(File home) { this(home, "adb.sock"); }

    /**
     * socketName: 이 서버의 소켓 파일 이름 (home 안). 폰 셸({@link PhoneShell}, #283)은 걸기와 따로 제 서버를 띄운다:
     * 걸기가 끝나며 제 서버를 내릴 때 오래 도는 셸이 같이 끊기지 않게. 페어링 키는 같은 home 이라 같이 쓴다
     */
    GuestAdb(File home, String socketName) {
        this.home = home;
        this.socket = new File(home, socketName);
        this.cmd = new AdbCommands(socket.getPath());
    }

    AdbCommands commands() { return cmd; }

    /** 게스트가 설치돼 있다 (1단계 설치 전이면 false) */
    static boolean guest() { return LinuxRuntime.available(); }

    /** 게스트에 adb 가 깔려 있다 */
    boolean installed() { return guest() && new File(LinuxRuntime.root(), ADB.substring(1)).isFile(); }

    // ================= PacesetterFlow.Adb =================
    @Override public void startServer() throws IOException {
        if (!home.isDirectory() && !home.mkdirs()) throw new ShownFailure(Texts.get(R.string.pacer_adb_home, home));
        // 지난번에 죽은 서버의 소켓 파일이 남아 있으면 지운다 (adb 가 bind 하기 전에)
        if (socket.exists() && !socket.delete()) Log.w(MonitorPacesetter.TAG, "옛 소켓을 지우지 못함: " + socket);
        try {
            server = process(ADB, cmd.server()).start();
        } catch (IOException e) {
            Log.w(MonitorPacesetter.TAG, "adb 서버 실행 실패", e);
            throw new ShownFailure(Texts.get(R.string.pacer_adb_run), e);
        }
        ByteArrayOutputStream log = serverLog = new ByteArrayOutputStream();
        Thread drain = drain(server.getInputStream(), log, "deck-adb-server");
        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SERVER_UP_MS);
        while (!socket.exists()) {
            if (!server.isAlive()) {
                join(drain);
                String out = AdbCommands.tail(text(log), 3);
                server = null;
                Log.w(MonitorPacesetter.TAG, "adb 서버가 끝남: " + (out.isEmpty() ? "출력 없음" : out));
                throw new ShownFailure(Texts.get(R.string.pacer_adb_ended));
            }
            if (System.nanoTime() > until) {
                stopServer();
                throw new ShownFailure(Texts.get(R.string.pacer_adb_slow, SERVER_UP_MS / 1000));
            }
            pause(50);
        }
        // bind 로 파일이 생긴 뒤 listen 까지의 틈: 그 사이에 붙은 클라이언트는 서버를 새로 띄우려다(소켓 파일을 지우고 bind) 이 서버를 가린다
        pause(100);
    }

    @Override public PacesetterFlow.Run run(List<String> args, long timeoutMs) {
        return exec(ADB, args, timeoutMs, null);
    }

    /** 오래 도는 adb 명령 하나 (폰 셸, #283): 출력은 부르는 쪽이 읽고, 끝낼 때 프로세스를 죽인다. 서버를 띄운 사이에만 */
    Process spawn(List<String> args) throws IOException { return process(ADB, args).start(); }

    @Override public void stopServer() {
        if (server == null) return;
        exec(ADB, cmd.killServer(), KILL_MS, null);
        try {
            if (!server.waitFor(1, TimeUnit.SECONDS)) server.destroyForcibly();
        } catch (InterruptedException e) {
            server.destroyForcibly();
            Thread.currentThread().interrupt();
        }
        server = null;
        if (socket.exists() && !socket.delete()) Log.w(MonitorPacesetter.TAG, "소켓을 지우지 못함: " + socket);
    }

    @Override public String serverLog() { return text(serverLog); }

    @Override public void pause(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    // ================= 설치 =================
    /**
     * 게스트에 adb 패키지를 깐다 (한 번, 몇 분). 목록이 낡아 패키지를 못 찾으면 apt-get update 뒤 한 번 더.
     * 앱이 설치한 우분투는 1단계(deck-guest-setup, #230)가 adb 를 함께 깔아 이 길을 쓰지 않는다. 예전에 손으로 넣은 우분투용이다.
     * @return 마지막 출력 몇 줄 (성공 여부는 {@link #installed()} 로 본다)
     */
    String install() {
        List<String> install = List.of("-y", "--no-install-recommends",
                "-o", "Dpkg::Options::=--force-confdef", "-o", "Dpkg::Options::=--force-confold", "install", "adb");
        PacesetterFlow.Run r = exec("/usr/bin/apt-get", install, TimeUnit.MINUTES.toMillis(10), "DEBIAN_FRONTEND=noninteractive");
        if (!installed() && r.out().contains("Unable to locate package")) {
            exec("/usr/bin/apt-get", List.of("update"), TimeUnit.MINUTES.toMillis(5), "DEBIAN_FRONTEND=noninteractive");
            r = exec("/usr/bin/apt-get", install, TimeUnit.MINUTES.toMillis(10), "DEBIAN_FRONTEND=noninteractive");
        }
        Log.i(MonitorPacesetter.TAG, "apt-get install adb → 종료 " + r.exit() + (r.timedOut() ? " (시간 초과)" : "") + ": " + AdbCommands.tail(r.out(), 4));
        return AdbCommands.tail(r.out(), 2);
    }

    // ================= 실행 =================
    /**
     * bash 를 거쳐 exec 한다: 그래야 훅이 RUNPATH 디렉터리를 라이브러리 경로에 넣는다 (F-10, GuiService 의 pulseaudio 와 같다).
     * Debian adb 는 RUNPATH {@code /usr/lib/aarch64-linux-gnu/android} 의 libbase·libcutils… 를 쓴다. ld.so 로 바로 띄우면 못 찾는다.
     * exec 라 프로세스는 그대로 adb 다 (죽이면 adb 가 죽는다).
     */
    private ProcessBuilder process(String program, List<String> args) {
        List<String> a = new ArrayList<>(List.of("-c", "exec \"$0\" \"$@\"", program));
        a.addAll(args);
        ProcessBuilder pb = LinuxRuntime.process("/usr/bin/bash", a.toArray(new String[0]));
        // adb 만: 키·known hosts 를 Deck 전용 폴더에 (adb 는 $HOME/.android 를 쓴다)
        if (program.equals(ADB)) pb.environment().put("HOME", home.getPath());
        pb.redirectErrorStream(true);
        return pb;
    }

    /** 게스트 프로그램 하나를 timeoutMs 안에 끝까지 돌린다 (시간을 넘기면 죽인다). env 는 "K=V" 하나 (null 가능) */
    private PacesetterFlow.Run exec(String program, List<String> args, long timeoutMs, String env) {
        ProcessBuilder pb = process(program, args);
        if (env != null) { int i = env.indexOf('='); pb.environment().put(env.substring(0, i), env.substring(i + 1)); }
        Process p;
        try {
            p = pb.start();
        } catch (IOException e) {
            Log.w(MonitorPacesetter.TAG, "게스트 " + program + " 실행 실패", e);
            return new PacesetterFlow.Run(-1, Texts.get(R.string.pacer_guest_run, program.substring(program.lastIndexOf('/') + 1)), false);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thread drain = drain(p.getInputStream(), out, "deck-adb-out");
        boolean done;
        try {
            done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            done = false;
        }
        if (!done) p.destroyForcibly();
        join(drain);
        return new PacesetterFlow.Run(done ? p.exitValue() : -1, text(out), !done);
    }

    private static Thread drain(InputStream in, ByteArrayOutputStream out, String name) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[8192];
            int n;
            try {
                while ((n = in.read(buf)) > 0) {
                    synchronized (out) { if (out.size() < MAX_OUT) out.write(buf, 0, Math.min(n, MAX_OUT - out.size())); }
                }
            } catch (IOException ignored) {
                // 프로세스를 죽이면 파이프가 닫힌다
            }
        }, name);
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void join(Thread t) {
        try { t.join(1_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static String text(ByteArrayOutputStream out) {
        synchronized (out) { return new String(out.toByteArray(), StandardCharsets.UTF_8); }
    }
}
