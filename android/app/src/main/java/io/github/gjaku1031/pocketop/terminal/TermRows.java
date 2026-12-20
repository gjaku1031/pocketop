package io.github.gjaku1031.pocketop.terminal;

import io.github.gjaku1031.pocketop.vt.GhosttyVt;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * 터미널 화면 모델 (줄마다): libghostty-vt 스냅샷(cpp/pocketopvt.cpp {@code nSnapshot} 형식)의 칸을 간직하고,
 * 그림이 바뀐 줄을 {@link #stale} 에 적는다. {@link GhosttyView} 는 적힌 줄만 다시 기록한다.
 * libghostty 는 프로그램이 같은 글을 다시 써도 그 줄을 바뀐 줄로 넘기므로, 칸을 견줘 실제로 바뀐 줄만 적는다.
 * 메인 스레드 전용.
 */
public final class TermRows {
    int cols, rows;
    public int[][] fg, bg;
    public short[][] flags, ul, start, len;
    public char[][] txt;
    /** 기본 글자색·바탕색 (칸의 색이 "기본" 이면 이 값으로 그린다) */
    public int defFg = 0xFFE6E6E6, defBg = 0xFF000000;
    /** 다시 기록해야 하는 줄. 그린 쪽이 기록한 뒤 false 로 */
    public boolean[] stale = new boolean[0];

    /**
     * 크기가 바뀌었으면 칸을 비우고 true (다음 스냅샷은 전체로 받아야 한다)
     *
     * @param c 칸 수
     * @param r 줄 수
     * @return 크기가 바뀌어 칸을 비웠으면 참
     */
    public boolean resize(int c, int r) {
        if (txt != null && c == cols && r == rows) return false;
        cols = c; rows = r;
        fg = new int[r][c]; bg = new int[r][c];
        flags = new short[r][c]; ul = new short[r][c]; start = new short[r][c]; len = new short[r][c];
        txt = new char[r][];
        stale = new boolean[r];
        staleAll();
        return true;
    }

    /** 모든 줄을 다시 기록하게 표시한다 (글꼴·색이 바뀌었을 때). */
    public void staleAll() { Arrays.fill(stale, true); }

    /**
     * 스냅샷의 기본 색과 줄 n 개를 넣는다.
     * @param b {@link GhosttyVt#snapshot} 이 채운 버퍼
     * @param n 그 스냅샷이 적은 줄 수
     * @return 그림이 바뀌었는가 (바뀐 줄이 있거나 기본 색이 바뀜). 같은 내용으로 다시 온 줄은 바뀐 것이 아니다
     */
    public boolean apply(ByteBuffer b, int n) {
        boolean changed = false;
        int nb = b.getInt(3 * 4), nf = b.getInt(4 * 4);
        if (nb != defBg || nf != defFg) {   // 기본 색은 모든 칸의 색에 든다 (cellFg·cellBg)
            defBg = nb; defFg = nf;
            staleAll();
            changed = true;
        }
        int sc = b.getInt(4);
        int off = GhosttyVt.HEADER_INTS * 4;
        for (int i = 0; i < n; i++) {
            int row = b.getInt(off), units = b.getInt(off + 4);
            int cellsOff = off + GhosttyVt.ROW_HEADER_INTS * 4, textOff = cellsOff + sc * GhosttyVt.CELL_BYTES;
            if (row >= 0 && row < rows && readRow(b, row, sc, cellsOff, textOff, units)) {
                stale[row] = true;
                changed = true;
            }
            off = (textOff + units * 2 + 3) & ~3;
        }
        return changed;
    }

    /** 줄 하나를 옮겨 담는다. 반환: 앞과 달랐는가 */
    private boolean readRow(ByteBuffer b, int row, int sc, int cellsOff, int textOff, int units) {
        boolean diff = txt[row] == null;
        int[] f = fg[row], k = bg[row];
        short[] fl = flags[row], u = ul[row], st = start[row], ln = len[row];
        int m = Math.min(sc, cols);
        for (int col = 0; col < m; col++) {
            int rec = cellsOff + col * GhosttyVt.CELL_BYTES;
            int vf = b.getInt(rec), vb = b.getInt(rec + 4);
            short vs = b.getShort(rec + 8), vl = b.getShort(rec + 10), vfl = b.getShort(rec + 12), vu = b.getShort(rec + 14);
            if (!diff && (f[col] != vf || k[col] != vb || st[col] != vs || ln[col] != vl || fl[col] != vfl || u[col] != vu)) diff = true;
            f[col] = vf; k[col] = vb; st[col] = vs; ln[col] = vl; fl[col] = vfl; u[col] = vu;
        }
        char[] old = txt[row];
        if (!diff && old.length == units) {
            for (int i = 0; i < units; i++) {
                if (old[i] != b.getChar(textOff + i * 2)) { diff = true; break; }
            }
        } else {
            diff = true;
        }
        if (diff) {
            char[] t = new char[units];
            for (int i = 0; i < units; i++) t[i] = b.getChar(textOff + i * 2);
            txt[row] = t;
        }
        return diff;
    }
}
