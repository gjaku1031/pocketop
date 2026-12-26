package io.github.gjaku1031.pocketop.vt;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** libghostty-vt 터미널 하나. 스레드 안전하지 않음: 한 스레드(메인)에서만 사용. */
public final class GhosttyVt implements AutoCloseable {
    static { System.loadLibrary("pocketopvt"); }

    // 셀 플래그 (pocketopvt.cpp 와 일치)
    public static final int F_BOLD = 1, F_ITALIC = 1 << 1, F_FAINT = 1 << 2, F_UNDERLINE = 1 << 3, F_STRIKE = 1 << 4,
            F_INVERSE = 1 << 5, F_INVISIBLE = 1 << 6, F_WIDE = 1 << 7, F_SPACER = 1 << 8, F_FG_DEFAULT = 1 << 9,
            F_BG_NONE = 1 << 10, F_SELECTED = 1 << 11;
    public static final int EV_BELL = 1, EV_TITLE = 2, EV_CLIPBOARD = 4;
    public static final int MODE_MOUSE = 1, MODE_BRACKETED = 2, MODE_ALT_SCREEN = 4, MODE_CURSOR_KEYS = 8,
            MODE_FOCUS = 16, MODE_SYNC = 32, MODE_ALT_SCROLL = 64;
    public static final int HEADER_INTS = 12, ROW_HEADER_INTS = 4, CELL_BYTES = 16;

    private long h;

    /**
     * 네이티브 터미널 하나를 만든다. 다 쓰면 {@link #close} 로 놓는다 (GC 가 놓지 않는다).
     *
     * @param cols       칸 수
     * @param rows       줄 수
     * @param scrollback 스크롤백에 남길 줄 수
     * @throws IllegalStateException 네이티브 쪽이 만들지 못했다
     */
    public GhosttyVt(int cols, int rows, int scrollback) {
        h = nCreate(cols, rows, scrollback);
        if (h == 0) throw new IllegalStateException("ghostty terminal 생성 실패");
    }

    /**
     * 프로그램 출력을 넣는다. 프로그램의 물음(DA 따위)에 대한 답이 생기면 돌려준다.
     *
     * @param data 프로그램이 PTY 로 낸 바이트
     * @param off  data 에서 읽기 시작할 곳
     * @param len  넣을 길이
     * @return 프로그램에 돌려보낼 응답 바이트, 없으면 null
     */
    public byte[] write(byte[] data, int off, int len) { return nWrite(h, data, off, len); }
    /**
     * 화면 크기를 바꾼다. PTY 의 크기는 따로 {@link Pty#resize} 로 알린다.
     *
     * @param cols  칸 수
     * @param rows  줄 수
     * @param cellW 칸 너비 (픽셀, 마우스 보고와 그림 프로토콜에 쓴다)
     * @param cellH 칸 높이 (픽셀)
     * @return 프로그램에 돌려보낼 크기 알림 (모드 2048 을 켠 프로그램은 SIGWINCH 대신 이것을 본다), 없으면 null
     */
    public byte[] resize(int cols, int rows, int cellW, int cellH) { return nResize(h, cols, rows, cellW, cellH); }
    /**
     * 지난 부름 뒤로 쌓인 사건을 꺼내고 비운다.
     *
     * @return {@link #EV_BELL}·{@link #EV_TITLE}·{@link #EV_CLIPBOARD} 비트, 없으면 0
     */
    public int takeEvents() { return nTakeEvents(h); }
    /**
     * 프로그램이 OSC 로 정한 창 제목.
     *
     * @return 제목, 없거나 읽지 못하면 null
     */
    public String title() { byte[] b = nTitle(h); return b == null ? null : new String(b, java.nio.charset.StandardCharsets.UTF_8); }
    /**
     * 프로그램이 켠 터미널 모드.
     *
     * @return {@link #MODE_MOUSE}·{@link #MODE_BRACKETED}·{@link #MODE_ALT_SCREEN} 같은 MODE_ 비트
     */
    public int modes() { return nModes(h); }
    /**
     * 보이는 곳을 줄 단위로 옮긴다 (스크롤백 안에서).
     *
     * @param rows 옮길 줄 수 (음수면 위로, 과거 쪽)
     */
    public void scrollDelta(int rows) { nScroll(h, 2, rows); }
    /** 보이는 곳을 맨 아래(지금 화면)로 돌린다. */
    public void scrollToBottom() { nScroll(h, 1, 0); }
    /**
     * 바뀐 줄을 버퍼에 적는다 (머리 {@value #HEADER_INTS} int, 줄마다 머리·칸·글). 꼴은 {@link #debugText} 가 읽는 대로다.
     *
     * @param direct    {@link #allocSnapshotBuffer} 로 만든 direct 버퍼
     * @param forceFull 바뀌지 않은 줄도 모두 적는다 (크기가 바뀐 뒤, 처음 그릴 때)
     * @return 적은 줄 수 (0 이면 변화 없음), 버퍼가 모자라거나 읽지 못하면 -1
     */
    public int snapshot(ByteBuffer direct, boolean forceFull) { return nSnapshot(h, direct, forceFull); }
    /**
     * 안드로이드 키를 프로그램이 켠 키보드 꼴(레거시·Kitty 프로토콜)의 바이트로 만든다.
     *
     * @param keyCode            안드로이드 키코드 (KeyEvent.KEYCODE_*)
     * @param action             0 뗌 · 1 누름 · 2 반복
     * @param metaState          안드로이드 메타 상태 (KeyEvent.META_*)
     * @param unshiftedCodepoint Shift 를 뺀 그 키의 글자 (없으면 0)
     * @param text               키가 낸 글 (없으면 null)
     * @return 프로그램에 쓸 바이트, 낼 것이 없거나 인코딩하지 못하면 null
     */
    public byte[] encodeKey(int keyCode, int action, int metaState, int unshiftedCodepoint, String text) {
        return nEncodeKey(h, keyCode, action, metaState, unshiftedCodepoint,
                text == null ? null : text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    /**
     * 스크롤바 위치 (줄 단위).
     *
     * @return {total, offset, len}: offset+len == total 이면 맨 아래. 읽지 못하면 null
     */
    public long[] scrollbar() { return nScrollbar(h); }
    /**
     * 휠 한 칸을 프로그램이 켠 마우스 보고 꼴(X10·SGR 따위)의 바이트로 만든다. 꼴과 추적 모드는 엔진이 터미널 상태로 정한다.
     *
     * @param up 위로 굴렸으면 true (단추 4), 아래면 false (단추 5)
     * @param x 뷰 안의 가로 픽셀
     * @param y 뷰 안의 세로 픽셀
     * @param meta 안드로이드 메타 상태 (KeyEvent.META_*): Shift·Ctrl·Alt 를 보고에 싣는다
     * @param w 뷰 너비 (픽셀)
     * @param hgt 뷰 높이 (픽셀)
     * @param cw 칸 너비 (픽셀)
     * @param ch 칸 높이 (픽셀)
     * @return 프로그램에 쓸 바이트. 마우스 보고가 꺼져 있으면 null
     */
    public byte[] encodeWheel(boolean up, float x, float y, int meta, int w, int hgt, int cw, int ch) {
        return nEncodeWheel(h, up, x, y, meta, w, hgt, cw, ch);
    }
    /**
     * OSC 52 로 프로그램이 쓴 클립보드 텍스트 (없으면 null)
     *
     * @return 글, 쓴 것이 없으면 null (꺼내면 비운다)
     */
    public String takeClipboard() { byte[] b = nTakeClipboard(h); return b == null ? null : new String(b, java.nio.charset.StandardCharsets.UTF_8); }
    /**
     * 두 칸 사이(끝 포함)의 글을 꺼낸다.
     *
     * @param c1     시작 칸
     * @param r1     시작 줄
     * @param c2     끝 칸
     * @param r2     끝 줄
     * @param screen 거짓이면 viewport 좌표, 참이면 스크롤백 포함 화면 전체 좌표
     * @return 글, 없으면 빈 글
     */
    public String selectionText(int c1, int r1, int c2, int r2, boolean screen) {
        byte[] b = nSelectionText(h, c1, r1, c2, r2, screen);
        return b == null ? "" : new String(b, java.nio.charset.StandardCharsets.UTF_8);
    }
    /**
     * 그 칸이 든 줄(줄바꿈으로 이어진 논리 줄)의 범위. 세 번 눌러 줄 고르기에 쓴다.
     *
     * @param col 칸 (viewport 좌표)
     * @param row 줄 (viewport 좌표)
     * @return viewport 의 {c1, r1, c2, r2}, 없으면 null
     */
    public int[] selectLine(int col, int row) { return nSelectLine(h, col, row); }
    /**
     * 붙여넣을 글을 프로그램에 쓸 바이트로 만든다. bracketed paste 모드면 앞뒤를 감싼다.
     *
     * @param text 붙여넣을 글 (null 은 안 된다)
     * @return 프로그램에 쓸 바이트, 인코딩하지 못하면 null
     */
    public byte[] encodePaste(String text) { return nEncodePaste(h, text.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }

    /**
     * 색 테마: {글자, 바탕, 커서(-1 = 글자색), 팔레트 256칸(없으면 내장)} 0xRRGGBB ({@code settings.TermTheme#toNative})
     *
     * @param rgb 0xRRGGBB 배열
     */
    public void setColors(int[] rgb) { nSetColors(h, rgb); }
    /**
     * 기본 커서 모양 0 막대 · 1 블록 · 2 밑줄. 프로그램의 DECSCUSR 가 앞선다
     *
     * @param style 0 막대 · 1 블록 · 2 밑줄
     * @param blink 깜박이게
     */
    public void setCursorStyle(int style, boolean blink) { nSetCursorStyle(h, style, blink); }

    @Override public void close() { if (h != 0) { nFree(h); h = 0; } }

    /**
     * {@link #snapshot} 에 넘길 버퍼를 만든다. 크기가 바뀌면 새로 만든다.
     *
     * @param cols 칸 수
     * @param rows 줄 수
     * @return 그 크기의 화면 전체를 담을 direct 버퍼 (기기 바이트 순서)
     */
    public static ByteBuffer allocSnapshotBuffer(int cols, int rows) {
        int bytes = HEADER_INTS * 4 + rows * (ROW_HEADER_INTS * 4 + cols * CELL_BYTES + cols * 2 * 4 + 4);
        return ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
    }

    /**
     * 디버그용: 스냅샷을 행 텍스트로
     *
     * @param b {@link #snapshot} 이 채운 버퍼
     * @return 줄마다 "줄번호: 글" 꼴의 여러 줄
     */
    public static String debugText(ByteBuffer b) {
        StringBuilder sb = new StringBuilder();
        int cols = b.getInt(4), rowCount = b.getInt(9 * 4);
        int off = HEADER_INTS * 4;
        for (int r = 0; r < rowCount; r++) {
            int rowIndex = b.getInt(off), units = b.getInt(off + 4);
            int cellsOff = off + ROW_HEADER_INTS * 4, textOff = cellsOff + cols * CELL_BYTES;
            sb.append(rowIndex).append(": ");
            for (int c = 0; c < cols; c++) {
                int rec = cellsOff + c * CELL_BYTES;
                int start = b.getShort(rec + 8) & 0xFFFF, len = b.getShort(rec + 10) & 0xFFFF, fl = b.getShort(rec + 12) & 0xFFFF;
                if ((fl & F_SPACER) != 0) continue;
                if (len == 0) { sb.append(' '); continue; }
                for (int i = 0; i < len; i++) sb.append(b.getChar(textOff + (start + i) * 2));
            }
            sb.append('\n');
            int next = textOff + units * 2;
            off = (next + 3) & ~3;
        }
        return sb.toString();
    }

    private static native void nSetColors(long h, int[] rgb);
    private static native void nSetCursorStyle(long h, int style, boolean blink);
    private static native long nCreate(int cols, int rows, int scrollback);
    private static native void nFree(long h);
    private static native byte[] nWrite(long h, byte[] data, int off, int len);
    private static native int nTakeEvents(long h);
    private static native byte[] nTitle(long h);
    private static native byte[] nResize(long h, int cols, int rows, int cw, int ch);
    private static native void nScroll(long h, int kind, int delta);
    private static native int nModes(long h);
    private static native int nSnapshot(long h, ByteBuffer buf, boolean forceFull);
    private static native byte[] nEncodeKey(long h, int keyCode, int action, int meta, int unshifted, byte[] utf8);
    private static native byte[] nEncodePaste(long h, byte[] data);
    private static native long[] nScrollbar(long h);
    private static native int[] nSelectLine(long h, int col, int row);
    private static native byte[] nEncodeWheel(long h, boolean up, float x, float y, int meta, int w, int hgt, int cw, int ch);
    private static native byte[] nSelectionText(long h, int c1, int r1, int c2, int r2, boolean screen);
    private static native byte[] nTakeClipboard(long h);
}
