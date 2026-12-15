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
    public static final int EV_BELL = 1, EV_TITLE = 2, EV_CLIPBOARD = 4, EV_NOTIFY = 8;
    public static final int MODE_MOUSE = 1, MODE_BRACKETED = 2, MODE_ALT_SCREEN = 4, MODE_CURSOR_KEYS = 8,
            MODE_FOCUS = 16, MODE_SYNC = 32;
    public static final int HEADER_INTS = 12, ROW_HEADER_INTS = 4, CELL_BYTES = 16;

    private long h;

    public GhosttyVt(int cols, int rows, int scrollback) {
        h = nCreate(cols, rows, scrollback);
        if (h == 0) throw new IllegalStateException("ghostty terminal 생성 실패");
    }

    /** 프로그램 출력 넣기. 반환: 프로그램에 돌려보낼 응답 바이트(없으면 null) */
    public byte[] write(byte[] data, int off, int len) { return nWrite(h, data, off, len); }
    public void resize(int cols, int rows, int cellW, int cellH) { nResize(h, cols, rows, cellW, cellH); }
    public int takeEvents() { return nTakeEvents(h); }
    public String title() { byte[] b = nTitle(h); return b == null ? null : new String(b, java.nio.charset.StandardCharsets.UTF_8); }
    public int modes() { return nModes(h); }
    public void scrollDelta(int rows) { nScroll(h, 2, rows); }
    public void scrollToBottom() { nScroll(h, 1, 0); }
    /** 스냅샷: 반환 = 기록된 행 수(0이면 변화 없음), -1 = 버퍼 부족 */
    public int snapshot(ByteBuffer direct, boolean forceFull) { return nSnapshot(h, direct, forceFull); }
    public byte[] encodeKey(int keyCode, int action, int metaState, int unshiftedCodepoint, String text) {
        return nEncodeKey(h, keyCode, action, metaState, unshiftedCodepoint,
                text == null ? null : text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    /** {total, offset, len} */
    public long[] scrollbar() { return nScrollbar(h); }
    /** action 0=press 1=release 2=motion, button 0=없음 1=L 2=M 3=R 4=휠↑ 5=휠↓ */
    public byte[] encodeMouse(int action, int button, float x, float y, int meta, int w, int hgt, int cw, int ch, boolean anyPressed) {
        return nEncodeMouse(h, action, button, x, y, meta, w, hgt, cw, ch, anyPressed);
    }
    /**
     * 프로그램이 낸 데스크탑 알림 하나 {제목, 본문} (OSC 9·777, 받은 차례로). 없으면 null. 제목이 없는 OSC 9 는 제목 "" (ADR-0029 결정 5)
     */
    public String[] takeNotification() {
        byte[] b = nTakeNotification(h);
        if (b == null) return null;
        String s = new String(b, java.nio.charset.StandardCharsets.UTF_8);
        int i = s.indexOf('\0');
        return i < 0 ? new String[]{"", s} : new String[]{s.substring(0, i), s.substring(i + 1)};
    }
    /** OSC 52 로 프로그램이 쓴 클립보드 텍스트 (없으면 null) */
    public String takeClipboard() { byte[] b = nTakeClipboard(h); return b == null ? null : new String(b, java.nio.charset.StandardCharsets.UTF_8); }
    /** screen=false: viewport 좌표, true: 스크롤백 포함 화면 전체 좌표 (끝 포함) */
    public String selectionText(int c1, int r1, int c2, int r2, boolean screen) {
        byte[] b = nSelectionText(h, c1, r1, c2, r2, screen);
        return b == null ? "" : new String(b, java.nio.charset.StandardCharsets.UTF_8);
    }
    /** viewport {c1,r1,c2,r2} 또는 null */
    public int[] selectLine(int col, int row) { return nSelectLine(h, col, row); }
    public byte[] encodePaste(String text) { return nEncodePaste(h, text.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }

    /** 색 테마: {글자, 바탕, 커서(-1 = 글자색), 팔레트 256칸(없으면 내장)} 0xRRGGBB (#229, {@code terminal.TermTheme#native}) */
    public void setColors(int[] rgb) { nSetColors(h, rgb); }
    /** 기본 커서 모양 0 막대 · 1 블록 · 2 밑줄 (#229). 프로그램의 DECSCUSR 가 앞선다 */
    public void setCursorStyle(int style, boolean blink) { nSetCursorStyle(h, style, blink); }

    @Override public void close() { if (h != 0) { nFree(h); h = 0; } }

    public static ByteBuffer allocSnapshotBuffer(int cols, int rows) {
        int bytes = HEADER_INTS * 4 + rows * (ROW_HEADER_INTS * 4 + cols * CELL_BYTES + cols * 2 * 4 + 4);
        return ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
    }

    /** 디버그용: 스냅샷을 행 텍스트로 */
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
    private static native void nResize(long h, int cols, int rows, int cw, int ch);
    private static native void nScroll(long h, int kind, int delta);
    private static native int nModes(long h);
    private static native int nSnapshot(long h, ByteBuffer buf, boolean forceFull);
    private static native byte[] nEncodeKey(long h, int keyCode, int action, int meta, int unshifted, byte[] utf8);
    private static native byte[] nEncodePaste(long h, byte[] data);
    private static native long[] nScrollbar(long h);
    private static native int[] nSelectLine(long h, int col, int row);
    private static native byte[] nEncodeMouse(long h, int action, int button, float x, float y, int meta, int w, int hgt, int cw, int ch, boolean any);
    private static native byte[] nSelectionText(long h, int c1, int r1, int c2, int r2, boolean screen);
    private static native byte[] nTakeClipboard(long h);
    private static native byte[] nTakeNotification(long h);
}
