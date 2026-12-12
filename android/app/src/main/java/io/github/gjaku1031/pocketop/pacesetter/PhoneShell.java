package io.github.gjaku1031.pocketop.pacesetter;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.settings.DeckSettings;
import io.github.gjaku1031.pocketop.text.Texts;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Deck 의 셸 권한으로 폰에서 오래 도는 명령 하나를 띄워 출력을 줄마다 넘긴다 (#283 폰 사용량 패널).
 * 길은 기준 화면 걸기와 같다 (ADR-0025): 게스트 우분투의 adb 가 이 폰의 무선 디버깅에 127.0.0.1 로 붙는다.
 * <ul>
 * <li>adb 서버는 걸기({@link MonitorPacesetter})와 따로 제 것을 띄운다 (소켓 {@code shell.sock}): 걸기는 일이 끝나면 제 서버를
 *   내리는데 그때 이 셸이 같이 끊기지 않게. 페어링 키({@code files/pacesetter-adb/.android})·마지막 포트는 같이 쓴다.</li>
 * <li>{@link #start}·{@link #stop} 사이에만 돈다 (폰 덱이 보이는 동안). 멈추면 셸과 서버를 내린다: 소켓이 열린 동안만 셸 권한이 열려 있다.</li>
 * <li>못 붙거나 셸이 끝나면 {@link #RETRY_MS} 뒤 다시 붙는다. 페어링·무선 디버깅은 이 클래스가 조르지 않는다
 *   (알림·안내는 폰 머리줄과 MCP 의 몫). 까닭은 {@link Output#state} 로 한 줄.</li>
 * </ul>
 * 프로세스에 하나 ({@link #of}): 소켓 파일이 하나라 둘이 같이 돌면 서로의 서버를 지운다 (Activity 가 다시 만들어질 때).
 * 스레드 하나("deck-phone-shell", 가장 낮은 우선순위)에서 돈다. 출력·상태 콜백도 그 스레드이고, 늘 마지막으로 {@link #start} 에 준 곳으로 간다.
 */
public final class PhoneShell {
    /** 못 붙었거나 셸이 끝난 뒤 다시 붙기까지 */
    static final long RETRY_MS = 30_000;

    public interface Output {
        /** 셸이 낸 한 줄 */
        void line(String line);
        /** 붙어 돌기 시작함 (null) 또는 돌지 않는 까닭 한 줄 */
        void state(String why);
    }

    private final Context app;
    private final SharedPreferences prefs;
    /** '페어링함' 을 읽기만 한다 (지우고 알리는 것은 기준 화면 일꾼, #456) */
    private final PairingRecord record;
    private final GuestAdb adb;
    private final PacesetterFlow flow;

    private final Object lock = new Object();
    private boolean wanted;
    /** start 마다 는다: 쉬는 동안 다시 시작하면 바로 깬다 */
    private int starts;
    private String command;
    /** 출력을 받을 곳: 셸이 도는 사이에 다시 시작하면(새 Activity) 도는 셸의 다음 줄부터 새 곳으로 */
    private volatile Output out;
    private Thread thread;
    /** 지금 도는 셸 (멈출 때 죽인다) */
    private Process shell;

    private static PhoneShell instance;

    public static synchronized PhoneShell of(Context c) {
        if (instance == null) instance = new PhoneShell(c);
        return instance;
    }

    private PhoneShell(Context c) {
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(MonitorPacesetter.PREFS, Context.MODE_PRIVATE);
        record = new PairingRecord(new PairingPrefs(prefs));
        adb = new GuestAdb(new File(app.getFilesDir(), "pacesetter-adb"), "shell.sock");
        flow = new PacesetterFlow(adb.commands(), adb, new AdbPorts(app.getSystemService(NsdManager.class), prefs));
    }

    /** 이 셸 명령을 돌리기 시작한다 (돌던 것이 있으면 다음 붙을 때부터 새 명령). 메인 스레드에서 불러도 된다 */
    public void start(String command, Output out) {
        synchronized (lock) {
            this.command = command;
            this.out = out;
            wanted = true;
            starts++;
            if (thread == null) {
                thread = new Thread(this::loop, "deck-phone-shell");
                thread.setDaemon(true);
                thread.setPriority(Thread.MIN_PRIORITY);
                thread.start();
            }
            lock.notifyAll();
        }
    }

    /** 멈춘다: 셸을 죽이고 (스레드가) 서버를 내린다. 메인 스레드에서 불러도 된다 */
    public void stop() {
        synchronized (lock) {
            wanted = false;
            if (shell != null) shell.destroy();
            lock.notifyAll();
        }
    }

    /** 설정 '무선 디버깅 쓰기' 가 바뀌었다 (#18): 돌던 셸을 내리고 붙어 볼 수 있는지 바로 다시 본다. 만든 적이 없으면 아무 일 없다 */
    public static synchronized void useChanged() {
        PhoneShell s = instance;
        if (s == null) return;
        synchronized (s.lock) {
            s.starts++;
            if (s.shell != null) s.shell.destroy();
            s.lock.notifyAll();
        }
    }

    private boolean wanted() { synchronized (lock) { return wanted; } }

    private void loop() {
        while (true) {
            String cmd;
            int seen;
            synchronized (lock) {
                while (!wanted) {
                    try { lock.wait(); } catch (InterruptedException e) { return; }
                }
                cmd = command;
                seen = starts;
            }
            String why = blocked(app, record, adb);
            if (why == null) why = runOnce(cmd);
            if (!wanted()) continue;
            out.state(why);
            // 다시 붙기 전에 쉰다. 멈추거나 다시 시작하면 바로 깬다
            long until = System.currentTimeMillis() + RETRY_MS;
            synchronized (lock) {
                long left;
                while (wanted && starts == seen && (left = until - System.currentTimeMillis()) > 0) {
                    try { lock.wait(left); } catch (InterruptedException e) { return; }
                }
            }
        }
    }

    /** 붙어 볼 수 없는 까닭 (null = 붙어 본다). 한 번 돌리는 셸({@link PhoneCommand}, #312)도 같다 */
    static String blocked(Context app, PairingRecord record, GuestAdb adb) {
        return DeckSettings.wirelessUse(app) ? unable(app, record, adb) : Texts.get(R.string.shell_not_used);
    }

    /** 쓰기로 했어도 붙어 볼 수 없는 까닭 (null = 붙어 본다) */
    static String unable(Context app, PairingRecord record, GuestAdb adb) {
        if (!GuestAdb.guest()) return Texts.get(R.string.shell_no_guest);
        if (!adb.installed() || !record.paired())
            return Texts.get(R.string.shell_not_paired);
        if (!WirelessDebugging.on(app)) return Texts.get(R.string.shell_wireless_off);
        return null;
    }

    /** 서버를 띄우고 붙어 셸을 끝날 때까지 돌린다. 끝난 까닭 */
    private String runOnce(String cmd) {
        try {
            adb.startServer();
        } catch (IOException e) {
            return io.github.gjaku1031.pocketop.failure.FailureText.of("DeckUsage", Texts.get(R.string.shell_no_server), e);
        }
        try {
            List<String> trace = new ArrayList<>();
            Integer port = flow.connect(trace);
            if (port == null) {
                if (!flow.sawNotPaired()) return Texts.get(flow.sawPort() ? R.string.shell_port_dropped : R.string.shell_no_port);
                // 페어링함을 지우고 알리는 것은 기준 화면 일꾼이 직접 붙어 본 뒤에 (#456). 지워지면 다음부터 blocked 가 막아 붙어 보지 않는다
                MonitorPacesetter.of(app).recheckPairing();
                return Texts.get(R.string.shell_pairing_lost);
            }
            Process p;
            synchronized (lock) {
                if (!wanted || !DeckSettings.wirelessUse(app)) return Texts.get(R.string.shell_stopped);
                p = adb.spawn(adb.commands().shell(port, cmd));
                shell = p;
            }
            out.state(null);
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String l;
                while ((l = r.readLine()) != null) out.line(l);
            } catch (IOException ignored) {
                // 멈출 때 프로세스를 죽이면 파이프가 닫힌다
            }
            p.destroy();
            return Texts.get(R.string.shell_ended);
        } catch (IOException e) {
            return io.github.gjaku1031.pocketop.failure.FailureText.of("DeckUsage", Texts.get(R.string.shell_no_start), e);
        } finally {
            synchronized (lock) { shell = null; }
            adb.stopServer();
        }
    }
}
