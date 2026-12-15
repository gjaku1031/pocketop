package io.github.gjaku1031.pocketop.terminal;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;

import io.github.gjaku1031.pocketop.vt.GhosttyVt;
import io.github.gjaku1031.pocketop.vt.Pty;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * libghostty-vt 엔진 + 내장 우분투 bash(로컬 PTY). GhosttyVt 는 메인 스레드에서만 만진다.
 * 입출력 통로(start/finish/writeBytes/sendReply/transportResize)만 바꾸면 다른 연결(herdr 원격 등)에도 쓴다.
 * {@link #run} 으로 셸 대신 게스트 명령 하나를 돌릴 수 있다 (모니터의 herdr TUI, #334).
 */
public class GhosttyBackend implements TerminalBackend {
    static final String TAG = "PocketopGhostty";
    protected Listener listener;
    protected final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    GhosttyVt vt;
    GhosttyView view;
    int textSize;
    Typeface typeface = Typeface.MONOSPACE;
    /** 줄 간격·글자 폭 배율 (1.0 = 폰트 기본) */
    float lineScale = 1f, cellScale = 1f;
    /** 글자 획을 덧그리는 두께 px, 0 이면 덧그리지 않음 (#222) */
    float thicken;

    public void setThicken(float px) {
        thicken = Math.max(0f, px);
        if (view != null) view.applyFont();
    }

    public void setSpacing(float line, float cell) {
        lineScale = line; cellScale = cell;
        if (view != null) view.applyFont();
    }

    /** 굵게/기울임 전용 글꼴 (없으면 흉내) */
    Typeface bold, italic, boldItalic;

    public void setStyleTypefaces(Typeface b, Typeface i, Typeface bi) {
        bold = b; italic = i; boldItalic = bi;
        if (view != null) view.applyFont();
    }
    int cols = 80, rows = 24, cellW = 10, cellH = 20;

    private int fd = -1, pid;
    private boolean inGuest;
    private ParcelFileDescriptor pfd;
    private FileOutputStream out;
    private int generation;

    /** 게스트 셸 환경에 더할 "K=V" (어느 Pocketop 터미널인지 POCKETOP_TERM, #377). start 전에 */
    private String[] shellEnv = new String[0];

    public void setShellEnv(String... kv) { shellEnv = kv.clone(); }

    /** 셸 대신 돌릴 게스트 프로그램 (#40): 로더까지 붙은 argv 와 환경 전부. start 전에 */
    private String[] program, programEnv;

    public void setProgram(ProcessBuilder pb) {
        program = pb.command().toArray(new String[0]);
        programEnv = pb.environment().entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toArray(String[]::new);
    }

    public GhosttyBackend(Listener listener, int textSize) {
        this.listener = listener;
        this.textSize = textSize;
    }

    /** 색 테마·커서 모양이 바뀜 (#229, {@link TermLook}): 살아 있는 터미널에 입히고 다시 그린다 */
    public void applyLook() {
        if (vt == null) return;
        TermLook.apply(vt);
        if (view != null) view.requestRender(true);
    }

    // ---- 세션 ----
    @Override public void setListener(Listener l) { listener = l; }
    @Override public void start() {
        if (vt == null) vt = TermLook.newVt(cols, rows);
        final int gen = ++generation;
        int[] pidOut = new int[1];
        inGuest = io.github.gjaku1031.pocketop.guest.LinuxRuntime.available();
        if (program != null) {
            fd = Pty.create(program[0], io.github.gjaku1031.pocketop.guest.LinuxRuntime.hostHome(), program, programEnv, pidOut, rows, cols, cellW, cellH);
        } else if (inGuest) {
            // 내장 우분투의 bash (로그인 셸)
            String[] argv = io.github.gjaku1031.pocketop.guest.LinuxRuntime.argv("/usr/bin/bash", "-bash");
            fd = Pty.create(argv[0], io.github.gjaku1031.pocketop.guest.LinuxRuntime.hostHome(), argv,
                    io.github.gjaku1031.pocketop.guest.LinuxRuntime.env("/usr/bin/bash", shellEnv), pidOut, rows, cols, cellW, cellH);
        } else {
            // 우분투 런타임이 아직 없으면 Android 기본 셸
            fd = Pty.create("/system/bin/sh", "/", new String[]{"sh"},
                    new String[]{"TERM=xterm-256color", "PATH=/system/bin", "HOME=/"}, pidOut, rows, cols, cellW, cellH);
        }
        pid = pidOut[0];
        pfd = ParcelFileDescriptor.adoptFd(fd);
        out = new FileOutputStream(pfd.getFileDescriptor());
        final FileInputStream in = new FileInputStream(pfd.getFileDescriptor());
        final Backlog backlog = new Backlog(main::post);
        Thread reader = new Thread(() -> {
            byte[] buf = new byte[16384];
            try {
                int n;
                while ((n = in.read(buf)) > 0) backlog.pass(java.util.Arrays.copyOf(buf, n), chunk -> { if (gen == generation) feed(chunk); });
            } catch (IOException | InterruptedException ignored) { }
        }, "pocketop-pty-read");
        reader.setDaemon(true);
        reader.start();
        final int myPid = pid;
        Thread waiter = new Thread(() -> {
            int code = Pty.waitFor(myPid);
            Log.i(TAG, "shell exit " + code);
            main.post(() -> { if (gen == generation) { inGuest = false; listener.onSessionEnded(code); } });
        }, "pocketop-pty-wait");
        waiter.setDaemon(true);
        waiter.start();
    }

    @Override public void restart() {
        finish();
        if (vt != null) { vt.close(); vt = null; }
        start();
        if (view != null) { view.vt = vt; view.requestRender(true); }
    }

    @Override public boolean inGuest() { return inGuest; }

    @Override public void finish() {
        generation++;
        inGuest = false;
        if (pid > 0) { try { android.os.Process.sendSignal(pid, 1); } catch (Exception ignored) { } }
        try { if (pfd != null) pfd.close(); } catch (IOException ignored) { }
        pfd = null; out = null; pid = 0; fd = -1;
    }

    protected void feed(byte[] data) {
        if (vt == null) return;
        byte[] reply = vt.write(data, 0, data.length);
        if (reply != null) sendReply(reply);
        int ev = vt.takeEvents();
        if ((ev & GhosttyVt.EV_CLIPBOARD) != 0) {
            String clip = vt.takeClipboard();
            if (clip != null && !clip.isEmpty()) listener.onCopyRequested(clip);
        }
        if ((ev & GhosttyVt.EV_NOTIFY) != 0) {
            for (String[] n; (n = vt.takeNotification()) != null; ) listener.onNotification(n[0], n[1]);
        }
        if (view != null) view.requestRender(false);
    }

    /** 터미널 엔진이 만든 응답(DA/DSR 등). 원격에선 "자동 입력"으로 구분해 보낸다 */
    protected void sendReply(byte[] b) { writeBytes(b); }

    protected void writeBytes(byte[] b) {
        final FileOutputStream o = out;
        if (o == null || b == null || b.length == 0) return;
        writer.execute(() -> { try { o.write(b); } catch (IOException e) { Log.w(TAG, "pty write", e); } });
    }

    /** View 가 격자 크기를 정하면 호출 */
    void onGrid(int c, int r, int cw, int ch) {
        if (c == cols && r == rows && cw == cellW && ch == cellH) return;
        cols = c; rows = r; cellW = cw; cellH = ch;
        if (vt != null) vt.resize(c, r, cw, ch);
        transportResize(c, r, cw, ch);
    }

    protected void transportResize(int c, int r, int cw, int ch) {
        if (fd >= 0) Pty.resize(fd, r, c, cw, ch);
    }

    // ---- 화면 ----
    @Override public View createView(Context c) {
        view = new GhosttyView(c, this);
        view.vt = vt;
        return view;
    }
    @Override public void releaseView(View v) { if (view == v) view = null; }
    @Override public boolean hasView() { return view != null && vt != null; }
    @Override public void setTextSize(int px) { textSize = px; if (view != null) view.applyFont(); }
    @Override public void setTypeface(Typeface tf) { typeface = tf; if (view != null) view.applyFont(); }

    // ---- 입력 ----
    @Override public void write(String text) { if (text != null && !text.isEmpty()) writeBytes(text.getBytes(StandardCharsets.UTF_8)); }

    @Override public boolean keyDown(int k, KeyEvent e) {
        if (vt == null) return false;
        if (view != null) view.wake();
        if (e.getAction() == KeyEvent.ACTION_MULTIPLE && k == KeyEvent.KEYCODE_UNKNOWN) { write(e.getCharacters()); return true; }
        int meta = e.getMetaState();
        int unshifted = e.getUnicodeChar(0);
        int uc = e.getUnicodeChar(meta & ~(KeyEvent.META_CTRL_MASK | KeyEvent.META_ALT_MASK | KeyEvent.META_META_MASK));
        String text = (uc > 0 && (uc & KeyCharacterMapCombining) == 0) ? new String(Character.toChars(uc)) : null;
        byte[] b = vt.encodeKey(k, e.getRepeatCount() > 0 ? 2 : 1, meta, unshifted & ~KeyCharacterMapCombining, text);
        if (b != null) { vt.scrollToBottom(); writeBytes(b); if (view != null) view.requestRender(false); }
        return true;
    }
    private static final int KeyCharacterMapCombining = 0x80000000;

    @Override public boolean keyUp(int k, KeyEvent e) {
        if (vt == null) return false;
        byte[] b = vt.encodeKey(k, 0, e.getMetaState(), e.getUnicodeChar(0) & ~KeyCharacterMapCombining, null);
        if (b != null) writeBytes(b);
        return true;
    }
    @Override public void sendKey(int k) { if (vt != null) writeBytes(vt.encodeKey(k, 1, 0, 0, null)); }
    @Override public void setLatchedModifiers(boolean c, boolean a) { }

    // ---- 기하 ----
    @Override public float cellWidth() { return view == null ? cellW : view.cellW; }
    @Override public int lineHeight() { return view == null ? cellH : view.lineH; }
    @Override public int columns() { return cols; }
    @Override public int rows() { return rows; }
    @Override public int cursorCol() { return view == null ? 0 : Math.max(0, view.cursorX); }
    @Override public int cursorRow() { return view == null ? 0 : Math.max(0, view.cursorY); }
    @Override public int topRow() {
        if (vt == null) return 0;
        long[] sb = vt.scrollbar();
        if (sb == null) return 0;
        return (int) -(sb[0] - (sb[1] + sb[2]));
    }
    @Override public void scrollBy(int lines) {
        if (vt == null) return;
        vt.scrollDelta(lines);
        if (view != null) view.requestRender(true);
    }

    // ---- 모드 ----
    @Override public boolean isMouseTracking() { return vt != null && (vt.modes() & GhosttyVt.MODE_MOUSE) != 0; }
    @Override public boolean isAlternateBuffer() { return vt != null && (vt.modes() & GhosttyVt.MODE_ALT_SCREEN) != 0; }

    private boolean leftHeld;
    @Override public void sendMouse(int button, int col1, int row1, boolean pressed) {
        if (vt == null || view == null) return;
        float x = (col1 - 0.5f) * view.cellW, y = (row1 - 0.5f) * view.lineH;
        int action, btn;
        switch (button) {
            case MOUSE_LEFT: action = pressed ? 0 : 1; btn = 1; leftHeld = pressed; break;
            case MOUSE_MIDDLE: action = pressed ? 0 : 1; btn = 2; break;
            case MOUSE_RIGHT: action = pressed ? 0 : 1; btn = 3; break;
            case MOUSE_LEFT_MOVED: action = 2; btn = leftHeld ? 1 : 0; break;
            case MOUSE_WHEEL_UP: action = 0; btn = 4; break;
            case MOUSE_WHEEL_DOWN: action = 0; btn = 5; break;
            default: return;
        }
        writeBytes(vt.encodeMouse(action, btn, x, y, 0, view.getWidth(), view.getHeight(),
                Math.round(view.cellW), view.lineH, leftHeld));
    }

    @Override public int[] selectLine(int col, int screenRow) {
        if (vt == null) return null;
        int[] v = vt.selectLine(col, screenRow);
        if (v == null) return null;
        int top = topRow();
        return new int[]{v[0], v[1] + top, v[2], v[3] + top};
    }

    @Override public String getText(int c1, int r1, int c2, int r2) {
        if (vt == null) return "";
        // 절대 행(0 = 맨 아래 화면의 첫 줄, 음수 = 스크롤백) → 스크롤백 포함 화면 좌표
        long[] sb = vt.scrollbar();
        long base = sb == null ? 0 : sb[0] - sb[2];
        long a = Math.max(0, base + r1), b = Math.max(0, base + r2);
        return vt.selectionText(c1, (int) a, c2, (int) b, true);
    }
}
