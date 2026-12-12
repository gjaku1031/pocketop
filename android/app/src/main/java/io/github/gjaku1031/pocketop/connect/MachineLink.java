package io.github.gjaku1031.pocketop.connect;

import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 머신 하나에 오래 붙여 두는 게스트 ssh (#372): 칩(10초)·모니터링 창(2초)·연결 창이 매번 로그인하지 않게.
 * ssh ControlMaster 는 폰 앱 샌드박스가 link() 를 막아 못 쓴다 (12-05 실기: "link mux listener … No such device or address").
 * <ul>
 * <li>리눅스·맥: {@code ssh <머신> sh -s} 를 띄우고 표준 입력으로 probe 함수(guest/assets/linux/deck-machine-probe)를 넣어 둔 뒤,
 *     값은 {@code deck_probe <폰 IP>} 한 줄, 지연은 {@code echo deckpong} 한 줄로 받는다.</li>
 * <li>Windows (기본 셸 PowerShell·cmd 라 {@code sh} 가 없다): 처음 실패 모양("is not recognized")으로 알아 두고,
 *     그 뒤로는 {@code powershell -Command -} 를 붙여 두고 {@code echo deckpong} 으로 지연만 잰다 (probe 는 보내지 않는다).</li>
 * </ul>
 * 끊기거나 답이 상한을 넘으면 닫고, 다음 요청 때 다시 붙는다. {@link #IDLE_MS} 동안 안 쓴 연결은 닫는다.
 * 남겨 두는 연결은 붙은 머신({@link #keep}, 바탕 터미널·폰 터미널의 herdr) 하나뿐이다 (#377): 연결 창의 확인은 창이 닫혀 있으면
 * 확인 때만 열고 끝나면 닫는다 ({@link #closeAfterCheck}). 45초 확인과 60초 닫힘이 엇갈려 모든 머신 ssh 가 남거나,
 * 느린 머신 하나 때문에 정상 머신까지 닫았다 다시 로그인하는 것을 막는다.
 * 요청은 머신마다 한 번에 하나 ({@link #lock}). 알림 쪽 읽기({@link #tryAgents})만 기다림에 상한을 둔다. 뒷 스레드 전용.
 */
public final class MachineLink {
    static final String TAG = MachineCheck.TAG;
    /** 안 쓴 채 이만큼 지나면 닫는다 (칩은 10초마다 써서 붙은 머신 것은 남는다) */
    static final long IDLE_MS = 60_000;
    /** 지연 재기의 표지 (PowerShell 에서 @ 는 splat 이라 쓰지 않는다) */
    static final String PONG = "deckpong";
    private static final String END = "@end";
    /** 한 번에 받을 줄 상한 (probe 출력은 수십 줄) */
    private static final int MAX_LINES = 2000;

    private static final Map<String, MachineLink> LINKS = new ConcurrentHashMap<>();
    /** Windows 로 본 머신 (앱이 도는 동안 기억) */
    private static final Map<String, Boolean> WINDOWS = new ConcurrentHashMap<>();
    private static final ScheduledExecutorService REAPER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "deck-link-reaper");
        t.setDaemon(true);
        return t;
    });
    static {
        REAPER.scheduleWithFixedDelay(MachineLink::reap, 30, 30, TimeUnit.SECONDS);
    }

    /** 붙기 한 번의 결과 */
    public static final class Opened {
        public final SshCheck check;
        public final boolean windows;
        Opened(SshCheck check, boolean windows) { this.check = check; this.windows = windows; }
    }

    /** 남겨 두는 머신 (붙은 머신, 없으면 null) */
    private static volatile String kept;

    private final String host;
    /** 요청은 머신마다 한 번에 하나 (synchronized 대신: {@link #tryAgents} 가 기다림에 상한을 둔다) */
    private final ReentrantLock lock = new ReentrantLock();
    private Process proc;
    private OutputStream in;
    private BlockingQueue<String> lines;
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();
    private volatile long lastUsed = SystemClock.elapsedRealtime();
    /** 마지막으로 로그에 남긴 상태 (바뀔 때만 한 줄) */
    private String logged = "";

    private MachineLink(String host) { this.host = host; }

    public static MachineLink of(String host) { return LINKS.computeIfAbsent(host, MachineLink::new); }

    /** 붙은 머신이 바뀜 (MachineWatch): 이 머신의 연결만 남겨 둔다. null = 없음 */
    public static void keep(String host) { kept = host; }

    /** 연결 창의 확인 뒤 그 연결을 닫나: 창이 닫혀 있고 붙은 머신이 아니면 (창이 열린 동안은 5초마다 다시 쓰므로 둔다) */
    static boolean closeAfterCheck(String host, String kept, boolean panelOpen) {
        return !panelOpen && !host.equals(kept);
    }

    /** 확인이 끝난 연결을 규칙대로 닫는다 ({@link #closeAfterCheck}) */
    static void afterCheck(String host, boolean panelOpen) {
        if (closeAfterCheck(host, kept, panelOpen)) {
            MachineLink l = LINKS.get(host);
            if (l != null) l.close();
        }
    }

    /** 연결 창이 닫힘: 붙은 머신 밖의 연결을 닫는다. 뒷 스레드에서 (돌던 요청이 끝나길 기다린다) */
    public static void closeUnkept() {
        for (MachineLink l : LINKS.values()) if (closeAfterCheck(l.host, kept, false)) l.close();
    }

    /** 그 머신을 Windows 로 보았나 (연결 창이 흐리게 그린다) */
    public static boolean isWindows(String host) { return WINDOWS.containsKey(host); }

    /** 붙어 있지 않으면 붙고, 붙었는지 답한다. 이미 붙어 있으면 한 번 오가 본다 (ms = 그 시간) */
    public Opened open(long deadlineMs) {
        lock.lock();
        try {
            lastUsed = SystemClock.elapsedRealtime();
            if (alive()) {
                long ms = pingLocked(deadlineMs);
                if (ms >= 0) return new Opened(SshCheck.of(0, "", false, ms), isWindows(host));
            }
            long t0 = SystemClock.elapsedRealtime();
            boolean win = isWindows(host);
            if (!start(win)) return new Opened(SshCheck.of(255, "", false, 0), win);
            List<String> got = readUntil(PONG, deadlineMs);
            long ms = SystemClock.elapsedRealtime() - t0;
            if (got != null) {
                note(win ? "붙음 (Windows: 지연만 잰다)" : "붙음");
                return new Opened(SshCheck.of(0, "", false, ms), win);
            }
            // 답이 없다: 끝났으면 끝 코드와 stderr 로, 아니면 시간 넘김
            Integer exit = exitCode(1_000);
            String e = errText();
            close();
            if (exit == null) { note("닿지 않음 (" + deadlineMs + "ms 넘김)"); return new Opened(SshCheck.of(-1, e, true, ms), win); }
            if (!win && exit != 255 && notRecognized(e)) {
                // sh 가 없는 머신 (Windows 의 PowerShell·cmd): 기억하고 PowerShell 로 다시
                WINDOWS.put(host, true);
                note("Windows 로 봄 (sh 가 없음)");
                return open(deadlineMs);
            }
            note("붙지 못함 (끝 코드 " + exit + ")" + (e.trim().isEmpty() ? "" : " — " + e.trim()));
            return new Opened(SshCheck.of(exit, e, false, ms), win);
        } finally {
            lock.unlock();
        }
    }

    /** 붙은 연결로 한 번 오가는 시간 (ms). 못 붙었거나 답이 없으면 -1 */
    public long ping(long deadlineMs) {
        lock.lock();
        try {
            lastUsed = SystemClock.elapsedRealtime();
            if (!alive() && !open(deadlineMs).check.state.equals(SshCheck.State.OK)) return -1;
            return pingLocked(deadlineMs);
        } finally {
            lock.unlock();
        }
    }

    /** 머신 값 한 번 (Windows·못 붙음·답 없음이면 null) */
    public MachineStats probe(String phoneIp, long deadlineMs) {
        lock.lock();
        try {
            lastUsed = SystemClock.elapsedRealtime();
            if (isWindows(host)) return null;
            if (!alive() && open(deadlineMs).check.state != SshCheck.State.OK) return null;
            if (isWindows(host)) return null;
            String ip = phoneIp != null && MachineStats.isTailscaleIp(phoneIp) ? phoneIp : "";
            if (!send("deck_probe " + ip)) return null;
            List<String> got = readUntil(END, deadlineMs);
            if (got == null) { note("값을 받지 못함 (" + deadlineMs + "ms 안에 답 없음)"); close(); return null; }
            note("값을 받음");
            return MachineStats.parse(String.join("\n", got));
        } finally {
            lock.unlock();
        }
    }

    /** 머신 herdr 의 에이전트들 (#375, probe 함수 deck_agents). Windows·못 붙음·답 없음이면 null, herdr 를 못 읽으면 {@link AgentList#parse} 가 null */
    private List<AgentList.Agent> agents(long deadlineMs) {
        lock.lock();
        try {
            List<String> got = call("deck_agents", deadlineMs, "에이전트 목록을");
            return got == null ? null : AgentList.parse(String.join("\n", got));
        } finally {
            lock.unlock();
        }
    }

    /**
     * 알림의 패인 찾기용 에이전트 목록 (#388): 다른 요청이 연결을 쥐고 있으면 waitMs 까지만 기다리고 null (그 요청을 시간 넘김으로 닫게 하지 않는다).
     * 쥐면 {@link #agents} 와 같다 (deadlineMs 를 넘기면 연결을 닫으므로 알림 쪽 기한보다 길게 준다)
     */
    public List<AgentList.Agent> tryAgents(long waitMs, long deadlineMs) {
        try {
            if (!lock.tryLock(waitMs, TimeUnit.MILLISECONDS)) { Log.i(TAG, host + ": 알림 패인 찾기: 연결이 바빠 건너뜀"); return null; }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        try {
            return agents(deadlineMs);
        } finally {
            lock.unlock();
        }
    }

    /** 머신의 패인과 폰 알림 끄기 목록 */
    public static MachineAlerts alerts(String host) throws ShownFailure { return alerts(host, "deck_agents", ""); }

    /** 머신의 폰 알림 끄기 목록에 이름을 넣거나(mute) 빼고, 고친 뒤의 목록을 준다 */
    public static MachineAlerts muteAlerts(String host, boolean mute, String name) throws ShownFailure {
        return alerts(host, AlertMute.command(mute, name), Texts.get(R.string.alerts_untouched));
    }

    /** 실패하면 까닭을 던진다. untouched = 명령을 보내기 전에 실패했을 때 붙일 글 */
    private static MachineAlerts alerts(String host, String command, String untouched) throws ShownFailure {
        MachineLink l = of(host);
        l.lock.lock();
        try {
            // 붙어 있던 연결이 죽었으면 여기서 드러나 다시 붙는다: 보낸 뒤에 답을 못 받으면 바뀌었는지 알 수 없다
            Opened o = l.open(MachineCheck.DEADLINE_MS);
            if (o.check.state != SshCheck.State.OK) throw new ShownFailure(Texts.get(R.string.alerts_unreachable, host, o.check.state.text()) + untouched);
            if (o.windows) throw new ShownFailure(Texts.get(R.string.alerts_windows, host) + untouched);
            if (!l.send(command)) throw new ShownFailure(Texts.get(R.string.alerts_dropped, host) + untouched);
            List<String> got = l.readUntil(END, MachineCheck.INFO_DEADLINE_MS);
            if (got == null) {
                l.close();
                throw new ShownFailure(Texts.get(untouched.isEmpty() ? R.string.alerts_no_answer : R.string.alerts_no_answer_edit, host));
            }
            return MachineAlerts.parse(String.join("\n", got));
        } finally {
            l.lock.unlock();
            afterCheck(host, false);
        }
    }

    /** 리눅스 머신에서 probe 함수 하나를 부르고 @end 까지의 줄 (Windows·못 붙음·답 없음이면 null) */
    private List<String> call(String line, long deadlineMs, @NotShown("로그") String what) {
        lastUsed = SystemClock.elapsedRealtime();
        if (isWindows(host)) return null;
        if (!alive() && open(deadlineMs).check.state != SshCheck.State.OK) return null;
        if (isWindows(host)) return null;
        if (!send(line)) return null;
        List<String> got = readUntil(END, deadlineMs);
        if (got == null) { note(what + " 받지 못함 (" + deadlineMs + "ms 안에 답 없음)"); close(); return null; }
        return got;
    }

    private long pingLocked(long deadlineMs) {
        long t0 = SystemClock.elapsedRealtime();
        if (!send("echo " + PONG)) return -1;
        if (readUntil(PONG, deadlineMs) == null) { close(); return -1; }
        return SystemClock.elapsedRealtime() - t0;
    }

    private boolean alive() { return proc != null && proc.isAlive(); }

    /** ssh 를 띄우고 (리눅스면 probe 함수를 넣은 뒤) 지연 표지를 보낸다 */
    private boolean start(boolean windows) {
        close();
        if (LinuxRuntime.context() == null || !LinuxRuntime.available()) return false;
        String[] remote = windows ? new String[]{"powershell", "-NoProfile", "-NonInteractive", "-NoLogo", "-Command", "-"}
                : new String[]{"sh", "-s"};
        try {
            String[] argv = GuestSsh.args(host, remote);
            proc = LinuxRuntime.process(argv[0], java.util.Arrays.copyOfRange(argv, 1, argv.length)).start();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, host + ": ssh 를 띄우지 못함", e);
            proc = null;
            return false;
        }
        in = proc.getOutputStream();
        lines = new LinkedBlockingQueue<>();
        synchronized (err) { err.reset(); }
        readLines(proc.getInputStream(), lines);
        drain(proc.getErrorStream(), err);
        if (!windows) {
            try (InputStream s = LinuxRuntime.context().getAssets().open("linux/deck-machine-probe")) {
                byte[] b = readAll(s);
                in.write(b);
                in.write('\n');
            } catch (IOException e) {
                Log.w(TAG, host + ": probe 함수를 넣지 못함", e);
            }
        }
        return send("echo " + PONG);
    }

    private boolean send(String line) {
        if (!alive()) return false;
        lines.clear();   // 지난 요청의 남은 줄은 버린다
        try {
            in.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            in.flush();
            return true;
        } catch (IOException e) {
            close();
            return false;
        }
    }

    /** marker 줄(앞뒤 빈칸 무시)이 올 때까지의 줄들 (marker 는 빼고). 끝나거나 상한을 넘으면 null */
    private List<String> readUntil(String marker, long deadlineMs) {
        long end = SystemClock.elapsedRealtime() + deadlineMs;
        List<String> out = new ArrayList<>();
        while (true) {
            long left = end - SystemClock.elapsedRealtime();
            if (left <= 0) return null;
            String l;
            try { l = lines.poll(left, TimeUnit.MILLISECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
            if (l == null || l == EOF) return null;
            if (l.trim().equals(marker)) return out;
            if (out.size() < MAX_LINES) out.add(l);
        }
    }

    private Integer exitCode(long waitMs) {
        Process p = proc;
        if (p == null) return 255;
        try {
            if (p.waitFor(waitMs, TimeUnit.MILLISECONDS)) return p.exitValue();
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return null;
    }

    private String errText() {
        synchronized (err) { return new String(err.toByteArray(), StandardCharsets.UTF_8); }
    }

    /** PowerShell·cmd 가 sh 를 모를 때의 글 */
    static boolean notRecognized(String err) {
        String e = err == null ? "" : err;
        return e.contains("is not recognized") || e.contains("CommandNotFoundException");
    }

    public void close() {
        lock.lock();
        try {
            Process p = proc;
            proc = null;
            if (p != null) p.destroy();
        } finally {
            lock.unlock();
        }
    }

    private void note(@NotShown("로그") String s) {
        if (s.equals(logged)) return;
        logged = s;
        Log.i(TAG, host + ": 머신 연결 " + s);
    }

    private static void reap() {
        long now = SystemClock.elapsedRealtime();
        for (MachineLink l : LINKS.values()) {
            if (now - l.lastUsed > IDLE_MS && l.proc != null) {
                l.lock.lock();
                try { if (now - l.lastUsed > IDLE_MS) { l.close(); l.note("쓰지 않아 닫음"); } }
                finally { l.lock.unlock(); }
            }
        }
    }

    /** 읽기 끝 표시 */
    private static final String EOF = new String("\u0000EOF");

    private static void readLines(InputStream s, BlockingQueue<String> q) {
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(s, StandardCharsets.UTF_8))) {
                String l;
                while ((l = r.readLine()) != null) q.offer(l);
            } catch (IOException ignored) {
            } finally {
                q.offer(EOF);
            }
        }, "deck-link-out");
        t.setDaemon(true);
        t.start();
    }

    private static void drain(InputStream s, ByteArrayOutputStream out) {
        Thread t = new Thread(() -> {
            byte[] b = new byte[4096];
            int n;
            try {
                while ((n = s.read(b)) > 0) synchronized (out) { if (out.size() < 16 * 1024) out.write(b, 0, n); }
            } catch (IOException ignored) { }
        }, "deck-link-err");
        t.setDaemon(true);
        t.start();
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }
}
