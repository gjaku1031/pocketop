package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 폰에서 adb 프로그램을 띄우는 운영 adapter 의 공통 부분 (ADR-0025). 어느 adb 를 어떻게 띄우는지만 둘로 갈린다:
 * 우분투 안의 것({@code GuestAdb}, 지금 판)과 앱에 담긴 것({@code AppAdb}, avf 판, ADR-0086). 뒷 스레드에서만 부른다.
 * <ul>
 * <li>adb 의 HOME 은 {@code files/pacesetter-adb}: 페어링 키({@code .android/adbkey})가 앱 전용 저장소에만 있고, Pocketop 백업의 앱 파일 담는 목록에
 *   없어 백업에 들어가지 않는다 (ADR-0023).</li>
 * <li>서버는 앞쪽에서 띄운다 ({@code server nodaemon}): 내릴 때 확실히 내려야 한다 (소켓이 열린 동안은 셸 권한이 열려 있다).
 *   언제까지 띄울지는 {@link PhoneLink} 가 정한다.</li>
 * </ul>
 */
abstract class LocalAdb implements PhoneLink.Adb {
    /** 판마다 다른 adb 를 만드는 것 ({@link PhoneLinkFeed#plug}) */
    interface Factory { LocalAdb create(Context app); }

    private static final long SERVER_UP_MS = 5_000, KILL_MS = 3_000;
    /** 출력 상한: --displays 를 모르는 SF 는 전체 덤프(≈600KB)를 낸다 */
    private static final int MAX_OUT = 4 << 20;

    /** adb 의 HOME */
    final File home;
    private final File socket;
    final AdbCommands cmd;
    private Process server;
    private ByteArrayOutputStream serverLog = new ByteArrayOutputStream();

    LocalAdb(File home) {
        this.home = home;
        this.socket = new File(home, "adb.sock");
        this.cmd = new AdbCommands(socket.getPath());
    }

    // ================= 갈리는 것 =================
    /** adb 가 놓일 자리가 있다. false 면 사람이 우분투부터 깔아야 한다 */
    abstract boolean available();

    /** adb 를 바로 띄울 수 있다 */
    abstract boolean installed();

    /**
     * 없는 adb 를 깐다 (몇 분).
     * @return 마지막 출력 몇 줄 (성공 여부는 {@link #installed()} 로 본다)
     */
    abstract String install();

    /** {@link #install} 뒤에도 adb 가 없을 때의 사용자 글. out = 그 마지막 출력 */
    ShownText notInstalled(String out) { return ShownText.of(R.string.pacer_no_adb, out); }

    /** adb 를 이 인자로 띄울 준비. HOME 은 {@link #home}, 표준 오류는 표준 출력에 합친다 */
    abstract ProcessBuilder adb(List<String> args);

    /** adb 서버를 실행하지 못했을 때의 사용자 글 */
    abstract String serverFailed();

    /** adb 명령 하나를 실행하지 못했을 때의 사용자 글 */
    abstract String commandFailed();

    // ================= PhoneLink.Adb =================
    @Override public void startServer() throws IOException {
        if (!home.isDirectory() && !home.mkdirs()) throw new ShownFailure(Texts.get(R.string.pacer_adb_home, home));
        if (socket.exists()) {
            // 앱 프로세스만 죽고 서버가 남았으면 먼저 내린다: 그 서버가 같은 키로 붙은 채면 폰이 연결을 둘로 세지 못한다 (PhoneLink)
            run(cmd.killServer(), KILL_MS);
        }
        // 남은 소켓 파일을 지운다 (adb 가 bind 하기 전에)
        if (socket.exists() && !socket.delete()) Log.w(MonitorPacesetter.TAG, "옛 소켓을 지우지 못함: " + socket);
        try {
            server = adb(cmd.server()).start();
        } catch (IOException e) {
            Log.w(MonitorPacesetter.TAG, "adb 서버 실행 실패", e);
            throw new ShownFailure(serverFailed(), e);
        }
        ByteArrayOutputStream log = serverLog = new ByteArrayOutputStream();
        Thread drain = drain(server.getInputStream(), log, "pocketop-adb-server");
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

    @Override public PhoneLink.Run run(List<String> args, long timeoutMs) {
        return exec(adb(args), timeoutMs, commandFailed());
    }

    @Override public boolean serverUp() { return server != null && server.isAlive(); }

    /** 서버를 띄우고 아직 내리지 않았다 (그 사이 죽었어도 참) */
    final boolean serverStarted() { return server != null; }

    @Override public Process spawn(List<String> args) throws IOException { return adb(args).start(); }

    @Override public void stopServer() {
        if (server == null) return;
        run(cmd.killServer(), KILL_MS);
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

    // ================= 실행 =================
    /** 프로그램 하나를 timeoutMs 안에 끝까지 돌린다 (시간을 넘기면 죽인다). failed = 실행하지 못했을 때의 사용자 글 */
    static PhoneLink.Run exec(ProcessBuilder pb, long timeoutMs, String failed) {
        Process p;
        try {
            p = pb.start();
        } catch (IOException e) {
            // 인자는 적지 않는다: 페어링 코드가 들어 있을 수 있다
            Log.w(MonitorPacesetter.TAG, "실행 실패", e);
            return new PhoneLink.Run(-1, failed, false);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thread drain = drain(p.getInputStream(), out, "pocketop-adb-out");
        boolean done;
        try {
            done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            done = false;
        }
        if (!done) p.destroyForcibly();
        join(drain);
        return new PhoneLink.Run(done ? p.exitValue() : -1, text(out), !done);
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
