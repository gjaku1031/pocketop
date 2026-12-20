package io.github.gjaku1031.pocketop.screen.terminal;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RenderNode;
import android.view.Choreographer;
import android.view.View;

import io.github.gjaku1031.pocketop.terminal.GhosttyBackend;
import io.github.gjaku1031.pocketop.terminal.GlyphWidths;
import io.github.gjaku1031.pocketop.terminal.TermRows;
import io.github.gjaku1031.pocketop.terminal.TerminalGrid;
import io.github.gjaku1031.pocketop.vt.GhosttyVt;

import java.nio.ByteBuffer;

/** libghostty-vt 스냅샷을 Canvas 로 그리는 터미널 화면 */
public class GhosttyView extends View implements Choreographer.FrameCallback {
    /** 2칸 글자(한글 등)가 칸보다 좁을 때 키우는 최대 배율 (가로세로 같이) */
    private static final float WIDE_FALLBACK_MAX_SCALE = 1.1f;
    final GhosttyBackend backend;
    public GhosttyVt vt;
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint fill = new Paint();
    public float cellW = 10;
    public int lineH = 20;
    private float baseline = 16;

    // 화면 모델 (행별, 바뀐 줄 표시 #395)
    private final TermRows screen = new TermRows();
    // 아래는 screen 의 값을 가리키는 별칭 (그리기 코드가 짧게 쓰게, pull 이 맞춘다)
    private int cols, rows;
    private int[][] fg, bg;
    private short[][] flags, ul, start, len;
    private char[][] txt;
    private int defFg = 0xFFE6E6E6, defBg = Color.BLACK, cursorColor;
    /**
     * 줄마다 기록해 둔 그림 (#395). 한 줄만 바뀌어도 모든 줄을 다시 기록하면 메인 스레드가 5~17ms 멈춰
     * 같은 스레드가 받는 마우스가 밀렸다 (F-29 원인 3). onDraw 는 바뀐 줄만 다시 기록하고 나머지는 놓기만 한다.
     * 레이어 구성은 그대로다: 같은 뷰 안의 그리기 단위일 뿐 화면(Surface)이 따로 생기지 않는다 (F-23).
     */
    private RenderNode[] rowNodes = new RenderNode[0];
    /** 글꼴·크기가 바뀌어 모든 줄을 다시 기록해야 함 */
    private boolean layoutStale = true;
    /** 마지막 pull 에서 그림이 바뀜 (같은 글로 다시 쓴 줄은 아님) */
    private boolean drawNeeded;
    private final GlyphWidths widths = new GlyphWidths();
    private final GlyphWidths.Measure measure = (t, s, l) -> text.measureText(t, s, l);
    private static final char[] EM = {'M'};
    public int cursorX = -1, cursorY = -1;
    private int cursorStyle = 1;
    private boolean cursorVisible = true;

    private ByteBuffer snap;
    private boolean renderPending, forceFull = true;

    public GhosttyView(Context c, GhosttyBackend b) {
        super(c);
        backend = b;
        setBackgroundColor(Color.BLACK);
        setKeepScreenOn(true);
        applyFont();
    }

    public void applyFont() {
        text.setTypeface(backend.typeface);
        text.setTextSize(backend.textSize);
        // 획 두껍게 (#222): 안드로이드는 회색 AA 만 하고 맥처럼 획을 굵히지 않아 검은 바탕의 밝은 글자가 가늘고 거칠다.
        // 글자 테두리를 thicken px 만큼 덧그린다 (양쪽에 절반씩)
        text.setStyle(backend.thicken > 0 ? Paint.Style.FILL_AND_STROKE : Paint.Style.FILL);
        text.setStrokeWidth(backend.thicken);
        // 줄 높이 = 폰트 기본 줄 간격(여백 포함) × 배율, 글자는 줄 가운데에
        cellW = text.measureText("M") * backend.cellScale;
        Paint.FontMetrics fm = text.getFontMetrics();
        float glyphH = fm.descent - fm.ascent;
        lineH = Math.max(1, Math.round(text.getFontSpacing() * backend.lineScale));
        baseline = (lineH - glyphH) / 2f - fm.ascent;
        widths.clear();
        layoutStale = true;
        computeGrid(getWidth(), getHeight());
        requestRender(true);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { layoutStale = true; computeGrid(w, h); requestRender(true); }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        // 기록해 둔 줄 그림을 놓는다: 다시 붙으면 처음부터 기록한다
        for (RenderNode n : rowNodes) if (n != null) n.discardDisplayList();
        layoutStale = true;
    }

    private void computeGrid(int w, int h) {
        int[] g = TerminalGrid.of(w, h, cellW, lineH);
        if (g == null) return;
        backend.onGrid(g[0], g[1], Math.round(cellW), lineH);
        forceFull = true;
    }

    /** 다음 프레임에 스냅샷을 다시 읽고 그린다 */
    public void requestRender(boolean full) {
        if (full) forceFull = true;
        if (renderPending) return;
        renderPending = true;
        Choreographer.getInstance().postFrameCallback(this);
    }

    private long syncSince;

    @Override public void doFrame(long t) {
        renderPending = false;
        // 터미널을 쥔 뷰만 스냅샷을 읽는다: 바뀐 줄만 넘겨서 떼인 뷰가 읽으면 쥔 뷰의 갱신을 빼앗는다 (#101)
        if (vt == null || backend.view != this) return;
        if ((vt.modes() & GhosttyVt.MODE_SYNC) != 0) {
            long now = android.os.SystemClock.uptimeMillis();
            if (syncSince == 0) syncSince = now;
            if (now - syncSince < 200) { renderPending = true; Choreographer.getInstance().postFrameCallback(this); return; }
        }
        syncSince = 0;
        if (pull()) {
            boolean wasOn = blinkOn;
            wake();
            // 같은 글로 다시 쓴 줄뿐이면 창을 다시 그리지 않는다 (깜빡임으로 꺼져 있던 커서는 다시 켠다)
            if (drawNeeded || !wasOn) invalidate();
        }
    }

    // ---- 커서 깜빡임 ----
    private boolean blinkOn = true, cursorBlink;
    private final Runnable blinkTick = new Runnable() {
        @Override public void run() {
            if (!cursorBlink || !isAttachedToWindow()) { blinkOn = true; return; }
            blinkOn = !blinkOn;
            invalidate();
            postDelayed(this, 530);
        }
    };

    /** 출력·입력이 있으면 커서를 켠 상태로 되돌리고 깜빡임 다시 시작 */
    public void wake() {
        blinkOn = true;
        removeCallbacks(blinkTick);
        if (cursorBlink) postDelayed(blinkTick, 530);
    }

    private boolean pull() {
        int c = backend.cols, r = backend.rows;
        if (snap == null || cols != c || rows != r) {
            cols = c; rows = r;
            screen.resize(c, r);
            fg = screen.fg; bg = screen.bg;
            flags = screen.flags; ul = screen.ul; start = screen.start; len = screen.len;
            txt = screen.txt;
            for (RenderNode n : rowNodes) if (n != null) n.discardDisplayList();
            rowNodes = new RenderNode[r];
            snap = GhosttyVt.allocSnapshotBuffer(c, r);
            forceFull = true;
        }
        int n = vt.snapshot(snap, forceFull);
        while (n < 0) {   // 텍스트가 많아 버퍼 부족 → 키워서 전체 다시
            snap = java.nio.ByteBuffer.allocateDirect(snap.capacity() * 2).order(java.nio.ByteOrder.nativeOrder());
            n = vt.snapshot(snap, true);
        }
        forceFull = false;
        ByteBuffer b = snap;
        boolean rowsChanged = screen.apply(b, n);
        defBg = screen.defBg; defFg = screen.defFg;
        int nx = b.getInt(5 * 4), ny = b.getInt(6 * 4), style = b.getInt(7 * 4);
        boolean vis = b.getInt(8 * 4) != 0;
        int cc = b.getInt(11 * 4);
        boolean cursorChanged = nx != cursorX || ny != cursorY || vis != cursorVisible || style != cursorStyle;
        // 글꼴·크기가 바뀌면 글이 같아도 다시 그린다 (layoutStale 은 onDraw 가 줄 그림을 다시 기록하며 끈다)
        drawNeeded = layoutStale || rowsChanged || cursorChanged || cc != cursorColor;
        cursorX = nx; cursorY = ny; cursorStyle = style; cursorVisible = vis; cursorColor = cc;
        cursorBlink = b.getInt(10 * 4) != 0;
        return n > 0 || drawNeeded;
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(defBg);
        int w = getWidth();
        if (txt == null || w <= 0) return;
        // 하드웨어 Canvas 가 아니면(비트맵에 그리기 등) 예전처럼 모든 줄을 바로 그린다
        boolean nodes = c.isHardwareAccelerated();
        if (nodes && layoutStale) { screen.staleAll(); layoutStale = false; }
        for (int r = 0; r < rows; r++) {
            if (txt[r] == null) continue;
            int y = r * lineH;
            if (!nodes) { drawRow(c, r, y); continue; }
            RenderNode node = rowNodes[r];
            if (node == null) node = rowNodes[r] = new RenderNode("pocketop-term-row");
            if (screen.stale[r] || !node.hasDisplayList()) {
                // 줄 그림은 줄 높이를 넘칠 수 있다 (2칸 글자 키움, 밑줄): 자르지 않아 예전과 같게 겹친다
                node.setClipToBounds(false);
                node.setPosition(0, y, w, y + lineH);
                Canvas rc = node.beginRecording(w, lineH);
                try { drawRow(rc, r, 0); } finally { node.endRecording(); }
                screen.stale[r] = false;
            }
            c.drawRenderNode(node);
        }
        drawCursor(c);
    }

    /** 줄 r 의 바탕과 글자. y = 그 줄의 위 (줄 그림에 기록할 때는 0) */
    private void drawRow(Canvas c, int r, float y) {
        drawBackgrounds(c, r, y);
        drawText(c, r, y);
    }

    private int cellFg(int r, int col) {
        int f = flags[r][col];
        int color = (f & GhosttyVt.F_FG_DEFAULT) != 0 ? defFg : fg[r][col];
        if ((f & GhosttyVt.F_INVERSE) != 0) color = (f & GhosttyVt.F_BG_NONE) != 0 ? defBg : bg[r][col];
        if ((f & GhosttyVt.F_FAINT) != 0) color = (color & 0x00FFFFFF) | 0x99000000;
        return color;
    }

    private int cellBg(int r, int col) {
        int f = flags[r][col];
        if ((f & GhosttyVt.F_INVERSE) != 0) return (f & GhosttyVt.F_FG_DEFAULT) != 0 ? defFg : fg[r][col];
        return (f & GhosttyVt.F_BG_NONE) != 0 ? 0 : bg[r][col];
    }

    private void drawBackgrounds(Canvas c, int r, float y) {
        int col = 0;
        while (col < cols) {
            int color = cellBg(r, col);
            int end = col + 1;
            while (end < cols && cellBg(r, end) == color) end++;
            if (color != 0) { fill.setColor(color); c.drawRect(col * cellW, y, end * cellW, y + lineH, fill); }
            col = end;
        }
    }

    private static boolean ascii(char[] t, int s, int l) { return l == 1 && t[s] >= 0x20 && t[s] < 0x7F; }

    private void style(int r, int col, int color) {
        int f = flags[r][col];
        boolean b = (f & GhosttyVt.F_BOLD) != 0, i = (f & GhosttyVt.F_ITALIC) != 0;
        android.graphics.Typeface tf = b && i ? backend.boldItalic : b ? backend.bold : i ? backend.italic : null;
        text.setColor(color);
        if (tf != null) {
            text.setTypeface(tf); text.setFakeBoldText(false); text.setTextSkewX(0f);
        } else {
            text.setTypeface(backend.typeface);
            text.setFakeBoldText(b);
            text.setTextSkewX(i ? -0.2f : 0f);
        }
    }

    private void drawText(Canvas c, int r, float y) {
        char[] t = txt[r];
        float base = y + baseline;
        int col = 0;
        while (col < cols) {
            int f = flags[r][col], s = start[r][col], l = len[r][col];
            if ((f & GhosttyVt.F_SPACER) != 0 || l == 0 || (f & GhosttyVt.F_INVISIBLE) != 0) { col++; continue; }
            int color = cellFg(r, col);
            int styleKey = f & (GhosttyVt.F_BOLD | GhosttyVt.F_ITALIC);
            if (ascii(t, s, l)) {
                // 같은 스타일의 연속 ASCII → 한 번에 (리거처 유지)
                int end = col + 1;
                while (end < cols) {
                    int f2 = flags[r][end];
                    if (!ascii(t, start[r][end], len[r][end]) || start[r][end] != start[r][end - 1] + 1
                            || (f2 & (GhosttyVt.F_BOLD | GhosttyVt.F_ITALIC)) != styleKey
                            || (f2 & GhosttyVt.F_INVISIBLE) != 0 || cellFg(r, end) != color) break;
                    end++;
                }
                style(r, col, color);
                text.setLetterSpacing(backend.cellScale == 1f ? 0f : (cellW - widths.get(EM, 0, 1, styleKey, measure)) / text.getTextSize());
                c.drawText(t, s, end - col, col * cellW, base, text);
                text.setLetterSpacing(0f);
                decorate(c, r, col, end, y, color);
                col = end;
            } else {
                style(r, col, color);
                int span = (f & GhosttyVt.F_WIDE) != 0 ? 2 : 1;
                float w = widths.get(t, s, l, styleKey, measure), room = span * cellW;
                if (w > room * 1.05f) {   // 폭이 넘치면 가로세로 같은 비율로 줄여 칸 가운데에 (원이 타원이 되지 않게)
                    float k = room / w, cx = col * cellW + room / 2f, cy = y + lineH / 2f;
                    c.save();
                    c.scale(k, k, cx, cy);
                    c.drawText(t, s, l, cx - w / 2f, base, text);
                    c.restore();
                } else if (span == 2 && w > 0 && w < room * 0.9f) {
                    // 한글 등 대체 폰트 글자가 2칸보다 좁으면 가로세로 같은 비율로 살짝 키워 간격을 줄임.
                    // 가로로만 늘리면 뚱뚱해 보인다 (#56). D2Coding 한글은 1em, 주 글꼴 2칸은 1.2em 이라
                    // 그대로 맞추면 너무 커져서 대문자 높이 비(Meslo 0.73·OpenMono 0.69 / D2Coding 0.69)를 조금 넘는 1.1배까지만.
                    float k = Math.min(room / w, WIDE_FALLBACK_MAX_SCALE), x = col * cellW + (room - w * k) / 2f;
                    c.save();
                    c.scale(k, k, x, base);
                    c.drawText(t, s, l, x, base, text);
                    c.restore();
                } else {
                    c.drawText(t, s, l, col * cellW + (room - w) / 2f, base, text);
                }
                decorate(c, r, col, col + span, y, color);
                col += span;
            }
        }
    }

    private void decorate(Canvas c, int r, int from, int to, float y, int color) {
        for (int col = from; col < to; col++) {
            int f = flags[r][col];
            if ((f & (GhosttyVt.F_UNDERLINE | GhosttyVt.F_STRIKE)) == 0) continue;
            fill.setColor(color);
            float x0 = col * cellW, x1 = x0 + cellW, th = Math.max(1f, lineH / 16f);
            if ((f & GhosttyVt.F_UNDERLINE) != 0) {
                float uy = y + baseline + th * 2;
                if (ul[r][col] == 3) {   // 물결 밑줄
                    float amp = th * 1.2f, mid = (x0 + x1) / 2;
                    c.drawLine(x0, uy, mid, uy + amp, fill);
                    c.drawLine(mid, uy + amp, x1, uy, fill);
                } else {
                    c.drawRect(x0, uy, x1, uy + th, fill);
                    if (ul[r][col] == 2) c.drawRect(x0, uy + th * 2, x1, uy + th * 3, fill);
                }
            }
            if ((f & GhosttyVt.F_STRIKE) != 0) {
                float sy = y + lineH / 2f;
                c.drawRect(x0, sy, x1, sy + th, fill);
            }
        }
    }

    private void drawCursor(Canvas c) {
        if (!blinkOn || !cursorVisible || cursorX < 0 || cursorY < 0 || cursorY >= rows || cursorX >= cols) return;
        int color = cursorColor != 0 ? cursorColor : defFg;
        boolean wide = (flags[cursorY][cursorX] & GhosttyVt.F_WIDE) != 0;
        float x = cursorX * cellW, y = cursorY * lineH, w = cellW * (wide ? 2 : 1);
        fill.setColor(color);
        switch (cursorStyle) {
            case 0: c.drawRect(x, y, x + Math.max(2, cellW / 8), y + lineH, fill); break;          // bar
            case 2: c.drawRect(x, y + lineH - Math.max(2, lineH / 10f), x + w, y + lineH, fill); break; // underline
            case 3: {                                                                              // hollow
                fill.setStyle(Paint.Style.STROKE); fill.setStrokeWidth(2);
                c.drawRect(x + 1, y + 1, x + w - 1, y + lineH - 1, fill);
                fill.setStyle(Paint.Style.FILL); break;
            }
            default: {                                                                             // block
                c.drawRect(x, y, x + w, y + lineH, fill);
                char[] t = txt[cursorY];
                int s = start[cursorY][cursorX], l = len[cursorY][cursorX];
                if (t != null && l > 0) {
                    style(cursorY, cursorX, defBg);
                    float tw = text.measureText(t, s, l);
                    c.drawText(t, s, l, x + (w - tw) / 2f, y + baseline, text);
                }
            }
        }
    }
}
