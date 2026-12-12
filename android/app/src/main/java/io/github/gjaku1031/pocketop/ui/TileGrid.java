package io.github.gjaku1031.pocketop.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;

/** 스트림덱 같은 정사각형 아이콘 타일 격자. 타일 크기는 화면에 맞춰 가장 크게. */
public class TileGrid extends View {
    public static final int BG = Color.rgb(17, 17, 27), TILE = Color.rgb(30, 30, 46), PRESSED = Color.rgb(69, 71, 90),
            TEXT = Color.rgb(205, 214, 244), SUB = Color.rgb(127, 132, 156), ON = Color.rgb(166, 227, 161),
            /** 사용자가 할 일이 있음 (주황): 폰 머리줄의 알릴 것 */
            WARN = Color.rgb(250, 179, 135),
            /** 타일 아이콘 기본 색 */
            ACCENT = Color.rgb(137, 180, 250);

    public static class Tile {
        public final String id, icon, label;
        public boolean on;           // 켜짐 표시 (초록 테두리·아이콘)
        public boolean dim;          // 눌러도 아무 일 없음 (우분투 없음, 고른 장치가 빠짐)
        public String sub;           // 라벨 아래 작은 글씨
        /** 글자 아이콘 대신 그릴 그림 (흰 선 그림, 타일 색으로 칠한다 — 문라이트 로고 #318). 그림은 가운데 절반쯤에 그려져 있다고 본다 */
        public android.graphics.Bitmap image;
        /** 아이콘 색 (0 = 기본 {@link #ACCENT}·켜짐·흐림 색). 종료 타일의 빨간 전원 (#496) */
        public int color;
        public Tile(String id, String icon, String label) { this.id = id; this.icon = icon; this.label = label; }
    }

    public interface Listener { void onTile(Tile t); }

    public final List<Tile> tiles = new ArrayList<>();
    private Listener listener;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), icon = new Paint(Paint.ANTI_ALIAS_FLAG),
            label = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG),
            tint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF imgDst = new RectF();
    private int tintColor;

    private static android.graphics.ColorFilter tintFilter(int color) {
        return new android.graphics.PorterDuffColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
    }
    private final List<RectF> rects = new ArrayList<>();
    private int pressed = -1;

    public TileGrid(Context c, Typeface iconFace) {
        super(c);
        setBackgroundColor(BG);
        icon.setTypeface(iconFace);
        icon.setTextAlign(Paint.Align.CENTER);
        label.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        label.setTextAlign(Paint.Align.CENTER);
        stroke.setStyle(Paint.Style.STROKE);
    }

    /** 세로로 꼭 들어가야 하는 줄 수 (타일 크기를 정한다). 보통 페이지는 3, 문라이트 페이지 위 띠는 1 (#391) */
    private int fitRows = 3;
    /** 한 줄의 타일 수 (0 = 가로로 들어가는 만큼). 폰 덱 페이지는 3 (#464, 사용자 12-08 '한 줄에 셋') */
    private int columns;

    public void setListener(Listener l) { listener = l; }
    public void setFitRows(int rows) { fitRows = Math.max(1, rows); rects.clear(); requestLayout(); invalidate(); }
    /** 열을 고정한다 ({@link TileLayout#place}): 줄이 fitRows 보다 많아지면 타일을 줄여 다 들어가게 */
    public void setColumns(int cols) { columns = Math.max(0, cols); rects.clear(); requestLayout(); invalidate(); }
    /** 새 타일. 크기를 알면 자리도 바로 다시 잡는다: 다시 그리기 직후의 누름이 옛 자리(또는 빈 자리)에 맞지 않게 */
    public void set(List<Tile> t) { tiles.clear(); tiles.addAll(t); layoutTiles(); requestLayout(); invalidate(); }

    /** 지금 그린 타일을 글로 (디버그 {@code gui page} 의 답: 실기에서 페이지마다 떠 견준다, #482). 캔버스에 그려서 uiautomator 로는 안 보인다 */
    public String describe() { return describe(tiles); }

    /** 타일마다 'id|아이콘 코드포인트(U+XXXX)|이름|부제|켜짐·흐림' 을 ' ; ' 로 잇는다. 없는 칸은 '-'. 아이콘은 글리프가 빠지면 글로 잡히게 코드포인트로 */
    @NotShown("디버그 인텐트의 답")
    static String describe(List<Tile> ts) {
        if (ts.isEmpty()) return "(타일 없음)";
        StringBuilder b = new StringBuilder();
        for (Tile t : ts) {
            String state = t.on && t.dim ? "켜짐·흐림" : t.on ? "켜짐" : t.dim ? "흐림" : "-";
            if (b.length() > 0) b.append(" ; ");
            String icon = t.icon == null || t.icon.isEmpty() ? "-" : String.format("U+%04X", t.icon.codePointAt(0));
            b.append(t.id).append('|').append(icon).append('|').append(t.label).append('|').append(t.sub == null ? "-" : t.sub).append('|').append(state);
        }
        return b.toString();
    }

    private void layoutTiles() {
        rects.clear();
        for (float[] r : TileLayout.place(tiles.size(), getWidth(), getHeight(), columns, fitRows))
            rects.add(new RectF(r[0], r[1], r[0] + r[2], r[1] + r[2]));
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { layoutTiles(); }

    /** 타일 안쪽 여백 (타일 한 변에 대한 비율): 라벨·작은 글씨가 이 안에만 그려진다 (#448) */
    private static final float TEXT_INSET = 0.08f;
    /** 흐르는 글의 속도: 초당 글자 크기의 몇 배만큼 (읽을 수 있게 천천히, #448) */
    private static final float FLOW_EM_PER_SEC = 2.5f;

    /**
     * 라벨 한 줄을 그린다. 타일 안쪽 너비에 들어가면 가운데에, 넘치면 안쪽으로 잘라 옆으로 흐르게 (#448).
     * @return 다음에 다시 그릴 때까지 남은 ms: 흐르는 중이면 0, 멈춤 중이면 멈춤이 끝날 때까지, 흐르지 않으면 -1
     */
    private long drawLine(Canvas c, String text, RectF r, float y, long now) {
        float inset = r.width() * TEXT_INSET, left = r.left + inset, boxW = r.width() - 2 * inset;
        float textW = label.measureText(text);
        if (!TileMarquee.flows(textW, boxW)) {
            c.drawText(text, r.centerX(), y, label);
            return -1;
        }
        float pxPerSec = label.getTextSize() * FLOW_EM_PER_SEC;
        float shift = TileMarquee.shift(textW, boxW, pxPerSec, now);
        c.save();
        c.clipRect(left, r.top, left + boxW, r.bottom);
        // 공유 Paint 의 정렬(CENTER)은 그대로: 글 왼쪽 끝이 left - shift 에 오도록 가운데 x 를 준다
        c.drawText(text, left - shift + textW / 2f, y, label);
        c.restore();
        return TileMarquee.waitMs(textW, boxW, pxPerSec, now);
    }

    /** 다시 그릴 때까지 남은 ms 둘 중 이른 것 (-1 = 없음) */
    private static long sooner(long a, long b) { return a < 0 ? b : b < 0 ? a : Math.min(a, b); }

    @Override protected void onDraw(Canvas c) {
        if (rects.size() != tiles.size()) layoutTiles();
        long now = android.os.SystemClock.uptimeMillis();
        long redraw = -1;   // 흐르는 글 중 가장 이른 다시 그릴 때까지 남은 ms (-1 = 없음)
        for (int i = 0; i < tiles.size() && i < rects.size(); i++) {
            Tile t = tiles.get(i);
            RectF r = rects.get(i);
            float s = r.width(), rad = s * 0.16f;
            fill.setColor(i == pressed ? PRESSED : TILE);
            c.drawRoundRect(r, rad, rad, fill);
            if (t.on) {
                stroke.setColor(ON);
                stroke.setStrokeWidth(Math.max(3, s * 0.025f));
                c.drawRoundRect(r.left + 2, r.top + 2, r.right - 2, r.bottom - 2, rad, rad, stroke);
            }
            int fg = t.dim ? SUB : t.on ? ON : t.color != 0 ? t.color : ACCENT;
            icon.setColor(fg);
            icon.setTextSize(s * 0.36f);
            float cy = r.top + s * 0.50f;
            if (t.image != null) {
                // 로고 그림은 둘레에 여백이 있어(가운데 약 절반) 글자 아이콘과 같은 크기로 보이게 키워 그린다
                float half = s * 0.30f;
                if (tintColor != fg || tint.getColorFilter() == null) {   // 색이 바뀔 때만 새로 (그리기 중 할당 줄임, lint DrawAllocation)
                    tintColor = fg;
                    tint.setColorFilter(tintFilter(fg));
                }
                imgDst.set(r.centerX() - half, r.top + s * 0.37f - half, r.centerX() + half, r.top + s * 0.37f + half);
                c.drawBitmap(t.image, null, imgDst, tint);
            } else {
                c.drawText(t.icon, r.centerX(), cy, icon);
            }
            label.setColor(t.dim ? SUB : TEXT);
            label.setTextSize(s * 0.105f);
            redraw = sooner(redraw, drawLine(c, t.label, r, r.top + s * 0.74f, now));
            if (t.sub != null) {
                label.setColor(SUB);
                label.setTextSize(s * 0.075f);
                redraw = sooner(redraw, drawLine(c, t.sub, r, r.top + s * 0.87f, now));
            }
        }
        // 흐르는 글이 있을 때만 다시 그린다: 흐르는 중이면 다음 프레임, 처음·끝 멈춤 중이면 멈춤이 끝날 때 한 번.
        // 흐르는 글이 없으면 다시 그리기 0번 (#448)
        if (redraw == 0) postInvalidateOnAnimation();
        else if (redraw > 0) postInvalidateDelayed(redraw);
    }

    private int hit(float x, float y) {
        for (int i = 0; i < rects.size() && i < tiles.size(); i++) if (rects.get(i).contains(x, y)) return i;
        return -1;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: pressed = hit(e.getX(), e.getY()); invalidate(); return true;
            case MotionEvent.ACTION_MOVE: if (pressed >= 0 && hit(e.getX(), e.getY()) != pressed) { pressed = -1; invalidate(); } return true;
            case MotionEvent.ACTION_UP: {
                int i = hit(e.getX(), e.getY());
                boolean fire = i >= 0 && i == pressed;
                pressed = -1;
                invalidate();
                if (fire && listener != null) { performClick(); listener.onTile(tiles.get(i)); }
                return true;
            }
            case MotionEvent.ACTION_CANCEL: pressed = -1; invalidate(); return true;
        }
        return super.onTouchEvent(e);
    }

    @Override public boolean performClick() { return super.performClick(); }
}
