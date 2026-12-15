package io.github.gjaku1031.pocketop.terminal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.vt.GhosttyVt;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** 바뀐 줄만 다시 기록하게 적는다 (#395): 같은 글로 다시 온 줄은 그대로 둔다 */
class TermRowsTest {
    private static final int COLS = 4, ROWS = 3, BG = 0xFF000000, FG = 0xFFE6E6E6;
    private TermRows screen;

    @BeforeEach
    void setUp() {
        screen = new TermRows();
        screen.resize(COLS, ROWS);
        assertTrue(screen.apply(snapshot(BG, FG, row(0, "ab"), row(1, "cd"), row(2, "")), 3));
        recordAll();
    }

    @Test
    void 처음_받은_줄은_모두_다시_기록한다() {
        TermRows fresh = new TermRows();
        fresh.resize(COLS, ROWS);
        assertArrayEquals(new boolean[]{true, true, true}, fresh.stale);
        assertTrue(fresh.apply(snapshot(BG, FG, row(1, "x")), 1));
        assertEquals('x', fresh.txt[1][0]);
    }

    @Test
    void 같은_글로_다시_온_줄은_바뀐_것이_아니다() {
        assertFalse(screen.apply(snapshot(BG, FG, row(0, "ab"), row(1, "cd")), 2));
        assertArrayEquals(new boolean[]{false, false, false}, screen.stale);
    }

    @Test
    void 글이_바뀐_줄만_적는다() {
        assertTrue(screen.apply(snapshot(BG, FG, row(0, "ab"), row(1, "ce")), 2));
        assertArrayEquals(new boolean[]{false, true, false}, screen.stale);
        assertEquals('e', screen.txt[1][1]);
    }

    @Test
    void 글이_길어지거나_짧아지면_바뀐_것이다() {
        assertTrue(screen.apply(snapshot(BG, FG, row(2, "z")), 1));
        assertArrayEquals(new boolean[]{false, false, true}, screen.stale);
    }

    @Test
    void 칸의_색이나_모양만_바뀌어도_적는다() {
        Row bold = row(0, "ab");
        bold.flags[1] |= GhosttyVt.F_BOLD;
        Row red = row(1, "cd");
        red.fg[0] = 0xFFFF0000;
        assertTrue(screen.apply(snapshot(BG, FG, bold, red), 2));
        assertArrayEquals(new boolean[]{true, true, false}, screen.stale);
        assertEquals(GhosttyVt.F_BOLD, screen.flags[0][1] & GhosttyVt.F_BOLD);
        assertEquals(0xFFFF0000, screen.fg[1][0]);
    }

    @Test
    void 기본_색이_바뀌면_모든_줄을_다시_기록한다() {
        assertTrue(screen.apply(snapshot(0xFF101010, FG), 0));
        assertArrayEquals(new boolean[]{true, true, true}, screen.stale);
        assertEquals(0xFF101010, screen.defBg);
    }

    @Test
    void 화면_밖_줄은_건너뛰고_뒤의_줄은_읽는다() {
        assertTrue(screen.apply(snapshot(BG, FG, row(7, "qq"), row(2, "w")), 2));
        assertArrayEquals(new boolean[]{false, false, true}, screen.stale);
        assertEquals('w', screen.txt[2][0]);
    }

    @Test
    void 크기가_바뀌면_비우고_모두_적는다() {
        assertFalse(screen.resize(COLS, ROWS));
        assertTrue(screen.resize(COLS + 1, ROWS + 1));
        assertEquals(ROWS + 1, screen.stale.length);
        for (boolean s : screen.stale) assertTrue(s);
        assertEquals(null, screen.txt[0]);
    }

    // ---- 스냅샷 만들기 (cpp/pocketopvt.cpp nSnapshot 형식) ----

    private void recordAll() { java.util.Arrays.fill(screen.stale, false); }

    private static final class Row {
        final int index;
        final String text;
        final int[] fg = new int[COLS], bg = new int[COLS];
        final short[] flags = new short[COLS];

        Row(int index, String text) {
            this.index = index;
            this.text = text;
            for (int c = 0; c < COLS; c++) flags[c] = (short) (GhosttyVt.F_FG_DEFAULT | GhosttyVt.F_BG_NONE);
        }
    }

    private static Row row(int index, String text) { return new Row(index, text); }

    private static ByteBuffer snapshot(int bg, int fg, Row... rows) {
        ByteBuffer b = ByteBuffer.allocate(4096).order(ByteOrder.nativeOrder());
        b.putInt(0, 1);
        b.putInt(4, COLS);
        b.putInt(8, ROWS);
        b.putInt(12, bg);
        b.putInt(16, fg);
        b.putInt(36, rows.length);
        int off = GhosttyVt.HEADER_INTS * 4;
        for (Row r : rows) {
            int units = r.text.length();
            b.putInt(off, r.index);
            b.putInt(off + 4, units);
            int cellsOff = off + GhosttyVt.ROW_HEADER_INTS * 4, textOff = cellsOff + COLS * GhosttyVt.CELL_BYTES;
            for (int c = 0; c < COLS; c++) {
                int rec = cellsOff + c * GhosttyVt.CELL_BYTES;
                boolean has = c < units;
                b.putInt(rec, r.fg[c]);
                b.putInt(rec + 4, r.bg[c]);
                b.putShort(rec + 8, (short) (has ? c : 0));
                b.putShort(rec + 10, (short) (has ? 1 : 0));
                b.putShort(rec + 12, r.flags[c]);
                b.putShort(rec + 14, (short) 0);
            }
            for (int i = 0; i < units; i++) b.putChar(textOff + i * 2, r.text.charAt(i));
            off = (textOff + units * 2 + 3) & ~3;
        }
        return b;
    }
}
