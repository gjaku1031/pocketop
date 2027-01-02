package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayException;
import io.github.gjaku1031.pocketop.relay.RelayFiles;
import io.github.gjaku1031.pocketop.relay.RelayLink;
import io.github.gjaku1031.pocketop.relay.RelayProcess;
import io.github.gjaku1031.pocketop.text.GuestLanguage;
import io.github.gjaku1031.pocketop.vt.PtyProcess;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

/**
 * 가상 머신의 우분투에 시키는 일 가운데 게스트의 데몬(relay)으로 하는 것: 돌리기, 받기, 파일. 깔렸는지와 끄기는 {@link AvfGuest} 가 답한다.
 * <p>
 * 꺼진 가상 머신을 켜는 것은 {@link #ready} 와 터미널({@link #pty})뿐이다. 나머지는 꺼져 있으면 그렇다고 말하며 던진다: 소리 감시처럼 뒤에서 되풀이해
 * 부르는 것이 사람이 끈 가상 머신을 다시 켜지 않게.
 */
class RelayGuest extends NoGuest {
    private static final String TAG = "PocketopGuest";
    /** 우리 프로그램이 있는 게스트의 폴더. 켤 때마다 앱의 것으로 새로 놓인다 (vm/session) */
    private static final String BIN = RUN + "/bin/";
    /** 데스크탑(KWin)의 소켓 */
    private static final String DESKTOP = "/run/user/1000/wayland-0";
    private static final int DESKTOP_MS = 2_000;
    /** 데스크탑의 세션 (vm/system). 켜고 끄는 것은 데스크탑 쪽({@code gui.VmDesktop})이 한다 */
    private static final String SESSION = "pocketop-desktop.service";
    /**
     * 세션이 내려가기를 기다리는 한도 (초). 보통은 이 안에 내려가지만 꼭 그렇지는 않다: systemd 의 15초({@code TimeoutStopSec})는 끄는 명령, 끝나기를
     * 기다리는 것, 끝난 뒤의 명령에 따로 걸려 셋이 다 늦으면 30초를 넘는다. 그때는 곧 내려갈 것도 내려가지 않았다고 답한다
     */
    private static final int CLOSE_SECONDS = 30;
    /** 스스로 답을 읽는 짧은 일의 한도 (초). {@link #endMarked} 는 스스로 5초 안에 끝난다 */
    private static final int SHORT_SECONDS = 15;

    private final GuestLine line;
    final Relay relay;
    private final GuestDoors doors;
    private boolean had;
    private int generation;

    RelayGuest(GuestLine line) {
        this.line = line;
        relay = new Relay(line);
        doors = new GuestDoors(line);
    }

    // ================= 있는지 =================
    @Override public boolean available() { return state().stage1Done(); }

    @Override public boolean ready() {
        if (!available()) return false;
        try {
            line.turnOn();
            return true;
        } catch (IOException e) {
            Log.w(TAG, "우분투를 켜지 못함", e);
            return false;
        }
    }

    /** 없던 우분투가 생긴 횟수. 있던 것을 갈아 끼울 때는 까는 쪽이 셸을 멈췄다 다시 띄운다 */
    @Override public synchronized int generation() {
        boolean has = available();
        if (has && !had) generation++;
        had = has;
        return generation;
    }

    @Override public boolean desktopUp() {
        if (!line.up()) return false;
        try (RelayLink s = relay.socket(DESKTOP, null)) {
            s.readTimeout(DESKTOP_MS);
            return WaylandPing.answers(s.input(), s.output());
        } catch (IOException e) {
            return false;
        }
    }

    /** 내리라고 한 번 더 한다: 데스크탑 쪽이 이미 시켰으면 그 일이 끝나기를 함께 기다리는 것이고, 그쪽이 못 했으면 여기서 내린다 */
    @Override public void closeDesktop() throws IOException {
        if (!line.up()) return;   // 꺼졌거나 꺼지는 우분투다: 데스크탑도 함께 내려간다
        try {
            RelayProcess p = relay.start(new RelayCommand("systemctl", "stop", "--quiet", SESSION).user("root").mergeErrors());
            try {
                if (!p.waitFor(CLOSE_SECONDS, TimeUnit.SECONDS)) throw new IOException("systemctl is still running");
                if (p.exitValue() != 0) throw new IOException("systemctl: " + p.exitValue() + " " + new String(Guest.readAll(p.getInputStream()), StandardCharsets.UTF_8).trim());
            } finally {
                p.destroy();
            }
        } catch (IOException e) {
            if (!line.up()) return;   // 기다리는 사이 우분투가 꺼졌다
            Log.w(TAG, "데스크탑의 세션이 내려가지 않음", e);
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        }
    }

    // ================= 돌리기 =================
    @Override public Process start(GuestCommand c) throws IOException {
        RelayCommand r = command(c);
        if (c.mergeError) r.mergeErrors();
        RelayProcess p = relay.start(r);
        if (c.noInput) p.getOutputStream().close();
        if (c.dropError) p.getErrorStream().close();
        return p;
    }

    @Override public PtyProcess pty(GuestCommand c, int cols, int rows, int xpixel, int ypixel) {
        return new RelayPty(line, command(c), cols, rows, xpixel, ypixel);
    }

    /** 지금 판이 주는 환경과 같다. HOME, PATH, 세션의 폴더와 버스는 게스트의 relay 가 채운다 */
    private static RelayCommand command(GuestCommand c) {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("LANG", GuestLanguage.FIXED);
        env.put(GuestLanguage.VARIABLE, GuestLanguage.code());
        env.put("TERM", "xterm-256color");
        env.put("COLORTERM", "truecolor");
        env.put("BROWSER", BIN + "pocketop-open");
        env.putAll(c.env);
        RelayCommand r = new RelayCommand(argv(c));
        env.forEach((k, v) -> { if (v != null) r.env(k, v); });
        return r;
    }

    static List<String> argv(GuestCommand c) {
        List<String> argv = new ArrayList<>();
        // relay 는 첫 낱말로 프로그램을 찾는다. 다른 이름으로 보여야 하면 셸이 바꿔 준다
        if (!c.program.endsWith("/" + c.name)) argv.addAll(List.of("/usr/bin/bash", "-c", "exec -a \"$0\" \"$@\"", c.name));
        argv.add(c.program);
        argv.addAll(List.of(c.args));
        return argv;
    }

    @Override public String script(String name) { return BIN + name; }

    @Override public void endMarked(String variable, String value) {
        if (line.up()) finish("end-marked", new RelayCommand(BIN + "pocketop-end-marked", variable, value));
    }

    /** 켤 때의 시간대는 커널 인자로 간다 (vm/system). 이것은 도는 동안 바뀐 것이다 */
    @Override public void syncTimeZone() {
        if (line.up()) finish("set-timezone", new RelayCommand("timedatectl", "set-timezone", TimeZone.getDefault().getID()).user("root"));
    }

    private void finish(String what, RelayCommand c) {
        try {
            RelayProcess p = relay.start(c.mergeErrors());
            p.getOutputStream().close();
            boolean ended = p.waitFor(SHORT_SECONDS, TimeUnit.SECONDS);
            if (!ended || p.exitValue() != 0) Log.w(TAG, what + ": " + (ended ? "끝 코드 " + p.exitValue() : "끝나지 않음"));
            p.hangUp();
        } catch (IOException e) {
            Log.w(TAG, what, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ================= 받기 =================
    @Override public void listen(String tag, String name, GuestStream.Handler handler) {
        doors.listen(tag, name, handler);
    }

    @Override public void secret(String name, byte[] data) { doors.secret(name, data); }

    // ================= 파일 =================
    /** 링크는 늘 따라간다. 게스트가 {@code ubuntu} 의 권한으로 읽으므로 우분투 밖의 것에 닿지 않는다 */
    @Override public byte[] read(String path, int max, boolean link) throws IOException {
        try (RelayFiles.Download in = relay.files().read(path, null)) {
            if (in.size() > max) throw new IOException("너무 큼: " + in.size());
            return Guest.readAll(in);
        } catch (RelayException e) {
            if (e.code.equals("not-found") || e.code.equals("is-directory") || e.code.equals("not-regular")) return null;
            throw e;
        }
    }

    @Override public void write(String path, byte[] data) throws IOException {
        try (RelayFiles.Upload out = relay.files().write(path, null, null, true)) {
            out.write(data);
            out.commit();
        }
    }
}
