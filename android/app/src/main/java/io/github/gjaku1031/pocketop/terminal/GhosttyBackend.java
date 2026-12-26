package io.github.gjaku1031.pocketop.terminal;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;

import io.github.gjaku1031.pocketop.screen.terminal.GhosttyView;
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
 * 입출력 통로(start/finish/writeBytes/sendReply/transportResize)만 바꾸면 다른 연결에도 쓴다.
 */
public class GhosttyBackend implements TerminalBackend {
    static final String TAG = "PocketopGhostty";
    protected Listener listener;
    protected final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    GhosttyVt vt;
    public GhosttyView view;
    public int textSize;
    public Typeface typeface = Typeface.MONOSPACE;
    /** 글자 획을 덧그리는 두께 px, 0 이면 덧그리지 않음 */
    public float thicken;

    /**
     * 글자 획을 덧그리는 두께를 바꾼다. 붙은 View 는 글꼴을 다시 입힌다 (메인 스레드).
     *
     * @param px 두께 (픽셀, 음수는 0 으로)
     */
    public void setThicken(float px) {
        thicken = Math.max(0f, px);
        if (view != null) view.applyFont();
    }

    /** 굵게/기울임 전용 글꼴 (없으면 흉내) */
    public Typeface bold, italic, boldItalic;

    /**
     * 굵게·기울임 전용 글꼴을 준다. 붙은 View 는 글꼴을 다시 입힌다 (메인 스레드).
     *
     * @param b  굵게 글꼴, 없으면 null (흉내 낸다)
     * @param i  기울임 글꼴, 없으면 null
     * @param bi 굵은 기울임 글꼴, 없으면 null
     */
    public void setStyleTypefaces(Typeface b, Typeface i, Typeface bi) {
        bold = b; italic = i; boldItalic = bi;
        if (view != null) view.applyFont();
    }
    public int cols = 80, rows = 24, cellW = 10, cellH = 20;

    private int fd = -1, pid;
    private ParcelFileDescriptor pfd;
    private FileOutputStream out;
    private int generation;

    /**
     * 엔진을 만든다. 셸은 {@link #start} 로 띄운다 (메인 스레드).
     *
     * @param listener 세션 사건을 받을 쪽
     * @param textSize 글자 크기 (픽셀)
     */
    public GhosttyBackend(Listener listener, int textSize) {
        this.listener = listener;
        this.textSize = textSize;
    }

    /** 색 테마가 바뀜 ({@link TermLook}): 살아 있는 터미널에 입히고 다시 그린다 */
    public void applyLook() {
        if (vt == null) return;
        TermLook.apply(vt);
        if (view != null) view.requestRender(true);
    }

    // ---- 세션 ----
    @Override public void setListener(Listener l) { listener = l; }
    @Override public void start() {
        if (vt == null) {
            vt = TermLook.newVt(cols, rows);
            vt.resize(cols, rows, cellW, cellH);   // 칸의 픽셀 크기도: 크기 물음의 답에 들어간다
        }
        final int gen = ++generation;
        int[] pidOut = new int[1];
        boolean inGuest = io.github.gjaku1031.pocketop.guest.LinuxRuntime.available();
        if (inGuest) {
            // 내장 우분투의 bash (로그인 셸)
            String[] argv = io.github.gjaku1031.pocketop.guest.LinuxRuntime.argv("/usr/bin/bash", "-bash");
            fd = Pty.create(argv[0], io.github.gjaku1031.pocketop.guest.LinuxRuntime.hostHome(), argv,
                    io.github.gjaku1031.pocketop.guest.LinuxRuntime.env("/usr/bin/bash"), pidOut, rows, cols, cellW, cellH);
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
            main.post(() -> {
                if (gen != generation) return;
                pid = 0;   // 거둔 번호는 다른 프로그램이 받을 수 있다: 나중의 finish 가 그것에 신호를 보내지 않게
                listener.onSessionEnded(code);
            });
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

    @Override public void finish() {
        generation++;
        if (pid > 0) { try { android.os.Process.sendSignal(pid, 1); } catch (Exception ignored) { } }
        try { if (pfd != null) pfd.close(); } catch (IOException ignored) { }
        pfd = null; out = null; pid = 0; fd = -1;
    }

    @Override public void notice(String text) { feed(("\r\n\033[0m[" + text + "]\r\n").getBytes(StandardCharsets.UTF_8)); }

    /**
     * 셸 출력을 엔진에 넣는다 (메인 스레드): 엔진의 답은 셸로 돌려보내고, OSC 52 클립보드는 listener 에 넘기고, 다시 그리게 한다.
     *
     * @param data 셸이 낸 바이트
     */
    protected void feed(byte[] data) {
        if (vt == null) return;
        byte[] reply = vt.write(data, 0, data.length);
        if (reply != null) sendReply(reply);
        int ev = vt.takeEvents();
        if ((ev & GhosttyVt.EV_CLIPBOARD) != 0) {
            String clip = vt.takeClipboard();
            if (clip != null && !clip.isEmpty()) listener.onCopyRequested(clip);
        }
        if (view != null) view.requestRender(false);
    }

    /**
     * 터미널 엔진이 만든 응답(DA/DSR 등). 원격에선 "자동 입력"으로 구분해 보낸다
     *
     * @param b 엔진이 만든 답 바이트
     */
    protected void sendReply(byte[] b) { writeBytes(b); }

    /**
     * 셸에 바이트를 쓴다. 쓰기는 글쓴이 스레드 하나에서 차례로 돈다 (메인 스레드를 막지 않는다).
     *
     * @param b 보낼 바이트 (null 이나 빈 배열이면 아무것도 하지 않는다)
     */
    protected void writeBytes(byte[] b) {
        final FileOutputStream o = out;
        if (o == null || b == null || b.length == 0) return;
        writer.execute(() -> { try { o.write(b); } catch (IOException e) { Log.w(TAG, "pty write", e); } });
    }

    /**
     * View 가 격자 크기를 정하면 부른다 (메인 스레드). 바뀌었을 때만 엔진과 PTY 크기를 바꾼다.
     *
     * @param c  칸 수
     * @param r  줄 수
     * @param cw 칸 너비 (픽셀)
     * @param ch 칸 높이 (픽셀)
     */
    public void onGrid(int c, int r, int cw, int ch) {
        if (c == cols && r == rows && cw == cellW && ch == cellH) return;
        cols = c; rows = r; cellW = cw; cellH = ch;
        byte[] reply = vt == null ? null : vt.resize(c, r, cw, ch);
        transportResize(c, r, cw, ch);
        if (reply != null) sendReply(reply);   // PTY 의 크기를 바꾼 뒤에: 알림을 받은 프로그램이 PTY 에 물어도 새 크기다
    }

    /**
     * 통로(로컬 PTY)에 새 크기를 알린다. 다른 통로를 쓰는 하위 클래스가 바꾼다.
     *
     * @param c  칸 수
     * @param r  줄 수
     * @param cw 칸 너비 (픽셀)
     * @param ch 칸 높이 (픽셀)
     */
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

    /** 휠을 받을 때마다 바뀌는 보고 자리와 메타 상태 ({@link #wheelOut} 이 쓴다) */
    private float wheelX, wheelY;
    private int wheelMeta;
    private final TermWheel wheel = new TermWheel();
    private final TermWheel.Out wheelOut = new TermWheel.Out() {
        @Override public void scroll(int lines) { scrollBy(lines); }
        @Override public void report(boolean up) {
            writeBytes(vt.encodeWheel(up, wheelX, wheelY, wheelMeta, view.getWidth(), view.getHeight(), Math.round(view.cellW), view.lineH));
        }
        // 키 인코더가 커서 키 모드(DECCKM)에 맞춰 CSI A 나 SS3 A 를 고른다
        @Override public void arrow(boolean up) { writeBytes(vt.encodeKey(up ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN, 1, 0, 0, null)); }
    };

    @Override public void wheel(float notches, float x, float y, int meta) {
        if (vt == null || view == null) return;
        wheelX = x; wheelY = y; wheelMeta = meta;
        wheel.wheel(notches, vt.modes(), wheelOut);
    }

    // ---- 모드 ----
    @Override public boolean isMouseTracking() { return vt != null && (vt.modes() & GhosttyVt.MODE_MOUSE) != 0; }
    @Override public boolean isAlternateBuffer() { return vt != null && (vt.modes() & GhosttyVt.MODE_ALT_SCREEN) != 0; }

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
