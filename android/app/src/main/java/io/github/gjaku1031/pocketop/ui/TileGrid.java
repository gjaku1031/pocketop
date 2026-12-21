package io.github.gjaku1031.pocketop.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import io.github.gjaku1031.pocketop.settings.HomeSlots;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** 스트림덱 같은 정사각형 아이콘 타일 격자. 타일 크기는 화면에 맞춰 가장 크게. */
public class TileGrid extends View {
    /**
     * 폰 화면의 지금 색 ({@link PocketopColors}). 테마가 바꾸므로 다른 static final 에 베껴 두지 않는다. 바뀌면 폰 화면을 새로 세운다.
     * 폰 화면 밖의 화면(허용 확인창, 모달, 모니터)은 {@link Palette} 를 쓴다. BAR 와 BORDER 는 0 이면 칠하지 않는다
     */
    public static int BG, BAR, BORDER, TILE, PRESSED, BUTTON, TEXT, SUB, NOTE, ON,
            /** 사용자가 할 일이 있음 (주황): 폰 머리줄의 알릴 것 */
            WARN, CAUTION, BAD, SPECIAL,
            /** 타일 아이콘 기본 색 */
            ACCENT,
            /** 떠 있는 창(ⓘ 말풍선)의 면과 얇은 테두리: 카드보다 한 단계 밝고 글 대비 4.5 이상 ({@link PocketopColors#popup}) */
            POPUP, POPUP_EDGE;

    /** 테두리의 가장 가는 굵기 (px) */
    private static final int LINE = 3;

    static { wear(PocketopColors.of(Map.of(), Palette.CRUST)); }

    /**
     * 이 색으로 그린다. 메인 스레드에서, 폰 화면을 세우기 전에
     *
     * @param c 화면 색 벌
     */
    public static void wear(PocketopColors c) {
        BG = c.get(PocketopColors.Shade.BACKGROUND);
        BAR = c.get(PocketopColors.Shade.BAR);
        BORDER = c.get(PocketopColors.Shade.BORDER);
        TILE = c.get(PocketopColors.Shade.CARD);
        PRESSED = c.get(PocketopColors.Shade.SELECTED);
        BUTTON = c.get(PocketopColors.Shade.BUTTON);
        TEXT = c.get(PocketopColors.Shade.TEXT);
        SUB = c.get(PocketopColors.Shade.SUBTEXT);
        NOTE = c.get(PocketopColors.Shade.NOTE);
        ON = c.get(PocketopColors.Shade.OK);
        WARN = c.get(PocketopColors.Shade.WARN);
        CAUTION = c.get(PocketopColors.Shade.CAUTION);
        BAD = c.get(PocketopColors.Shade.BAD);
        SPECIAL = c.get(PocketopColors.Shade.SPECIAL);
        ACCENT = c.get(PocketopColors.Shade.ACCENT);
        POPUP = PocketopColors.popup(TILE, TEXT);
        POPUP_EDGE = PocketopColors.popupEdge(POPUP, TEXT);
    }

    /**
     * 폰 화면의 카드 바탕. 테마에 테두리 색이 있으면 타일처럼 두른다
     *
     * @param color  바탕색 0xAARRGGBB
     * @param radius 모서리 반지름 (px)
     * @return 바탕
     */
    public static GradientDrawable card(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        if (BORDER != 0) d.setStroke(LINE, BORDER);
        return d;
    }

    /** 타일 하나: 격자가 그리고 누름을 알리는 단위. 홈과 페이지의 타일을 짓는 쪽이 만든다. */
    public static class Tile {
        public final String id, icon, label;
        public boolean on;           // 켜짐 표시 (초록 테두리·아이콘)
        public boolean dim;          // 눌러도 아무 일 없음 (우분투 없음, 고른 장치가 빠짐)
        public String sub;           // 라벨 아래 작은 글씨
        /** 아이콘 색 (0 = 기본 {@link #ACCENT}·켜짐·흐림 색). 종료 타일의 빨간 전원 */
        public int color;
        /** 사용자가 답할 것이 있음: 테두리·아이콘·배지가 {@link #WARN} */
        public boolean alert;
        /** 오른쪽 위 배지의 글 (null = 없음) */
        public String badge;
        /** 글자 아이콘 대신 제 색대로 그릴 그림의 이름 ({@link Pictures}). 그림이 없으면 {@link #icon} 을 그린다 */
        public String picture;
        /** 사람이 고른 아이콘 이미지의 이름 ({@link Images}, 사용자 12-15). 있으면 {@link #picture}·{@link #icon} 대신 그린다. 라벨은 그대로다 */
        public String image;
        /** 타일을 지은 쪽이 누름을 가를 때 다시 볼 것 (null = id 로 가른다) */
        public Object source;
        /**
         * 타일을 만든다. 그림·부제 같은 나머지는 필드로 채운다.
         *
         * @param id    누름을 가르는 열쇠 (빈 글이면 빈칸)
         * @param icon  아이콘 글리프
         * @param label 이름
         */
        public Tile(String id, String icon, String label) { this.id = id; this.icon = icon; this.label = label; }

        /**
         * 빈칸: 자리만 있고 그리지도 눌리지도 않는다. 끄는 동안 놓을 자리로 보인다
         *
         * @return 빈칸 타일
         */
        public static Tile blank() { return new Tile("", "", ""); }

        /**
         * 빈칸인지.
         *
         * @return id 가 빈 글이면 참
         */
        public boolean isBlank() { return id.isEmpty(); }
    }

    /** 타일을 짧게 누름을 듣는 쪽 (메인 스레드). */
    public interface Listener {
        /**
         * 타일을 짧게 눌렀다.
         *
         * @param t 누른 타일 (빈칸은 오지 않는다)
         */
        void onTile(Tile t);
    }

    /** 꾹 눌러 끈 타일을 그 칸에 놓음 (빈칸도 센 번호). 새 자리를 저장하고 {@link #set} 으로 다시 그리는 것은 듣는 쪽이다 */
    public interface Mover {
        /**
         * 든 타일을 다른 칸에 놓았다.
         *
         * @param t  옮긴 타일
         * @param to 놓은 칸 번호 (빈칸도 센다)
         */
        void onMove(Tile t, int to);
        /**
         * 꾹 눌러 들었다. 아직 놓지 않았다
         *
         * @param t 든 타일
         */
        default void onLift(Tile t) { }
        /**
         * 꾹 눌러 들었다가 제자리에 놓았다
         *
         * @param t 든 타일
         */
        default void onStay(Tile t) { }
    }

    /** 빈칸을 짧게 누름 (즐겨찾기 타일 만들기) */
    public interface Adder {
        /**
         * 빈칸을 짧게 눌렀다.
         *
         * @param cell 칸 번호 (0부터, 빈칸도 센 번호)
         */
        void onAdd(int cell);
    }

    /** {@link Tile#picture} 의 그림. 그릴 때마다 부르므로 바로 답한다 */
    public interface Pictures {
        /**
         * 그림을 찾는다.
         *
         * @param name {@link Tile#picture} 의 이름
         * @return 그림, 없거나 아직 읽지 못했으면 null
         */
        android.graphics.Bitmap get(String name);
    }

    /**
     * {@link Tile#image} 의 그림. 그릴 때마다 부르므로 바로 답한다. 없거나 아직 읽지 못했으면 null.
     * 움직이는 그림은 {@link Animatable} 인 Drawable 이다: 언제 움직일지는 이 격자가 정한다 (보일 때만)
     */
    public interface Images {
        /**
         * 그 이름의 그림을 바로 돌려준다 (그릴 때마다 부른다).
         *
         * @param name 고른 이미지의 이름
         * @param px   그릴 칸의 한 변: 읽는 쪽은 이 크기로 줄여 읽어 메모리를 아낀다
         * @return 그림, 없거나 아직 읽지 못했으면 null
         */
        Drawable get(String name, int px);
    }

    public final List<Tile> tiles = new ArrayList<>();
    private Listener listener;
    /** null 이면 타일을 옮길 수 없는 격자 */
    private Mover mover;
    /** null 이면 빈칸은 눌리지 않고 아무것도 그리지 않는다 */
    private Adder adder;
    /** 폰 화면의 오른쪽 칸을 껐다 */
    private boolean wide;
    private Pictures pictures = name -> null;
    private Images images = (name, px) -> null;
    /** 지난번에 그린 움직이는 그림과 이번에 그리는 것. 그리지 않게 된 것은 멈춘다 */
    private HashSet<Drawable> moving = new HashSet<>(), drawing = new HashSet<>();
    /** 움직이는 그림을 움직여도 된다: 붙어 있고, 창과 이 격자가 보이고, 화면이 켜져 있다 */
    private boolean running;
    private boolean screenOn = true;
    private final Path imageClip = new Path();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), icon = new Paint(Paint.ANTI_ALIAS_FLAG),
            label = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 제 색대로 그리는 그림 */
    private final Paint plain = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF imgDst = new RectF();
    private final List<RectF> rects = new ArrayList<>();
    private float[][] cells = new float[0][];
    private final TileTouch touch = new TileTouch();
    private final Runnable lift = this::lift;
    /** 손가락 자리와, 들었을 때 타일 가운데에서 손가락까지 */
    private float fingerX, fingerY, gripX, gripY;
    /** 든 타일을 그리는 자리 */
    private final RectF carried = new RectF();

    /**
     * 타일 격자를 만든다. 타일은 {@link #set} 으로 준다.
     *
     * @param c        그릴 화면의 Context
     * @param iconFace 아이콘 글리프의 글꼴
     */
    public TileGrid(Context c, Typeface iconFace) {
        super(c);
        icon.setTypeface(iconFace);
        icon.setTextAlign(Paint.Align.CENTER);
        label.setTypeface(Fonts.pocketop(true));
        label.setTextAlign(Paint.Align.CENTER);
        stroke.setStyle(Paint.Style.STROKE);
    }


    /**
     * 짧은 누름을 들을 쪽을 단다.
     *
     * @param l 들을 쪽, 없으면 null
     */
    public void setListener(Listener l) { listener = l; }
    /**
     * 꾹 눌러 옮기기를 들을 쪽을 단다. 없으면 옮기지 못한다.
     *
     * @param m 들을 쪽, 없으면 null
     */
    public void setMover(Mover m) { mover = m; }
    /**
     * 빈칸 누름을 들을 쪽을 단다.
     *
     * @param a 들을 쪽, 없으면 null
     */
    public void setAdder(Adder a) { adder = a; }
    /**
     * 폰 화면의 오른쪽 칸을 껐으면 참: 타일의 크기는 그대로 두고 한 줄에 더 놓는다
     *
     * @param w 오른쪽 칸을 껐으면 참
     */
    public void setWide(boolean w) {
        if (wide == w) return;
        wide = w;
        layoutTiles();
        invalidate();
    }
    /**
     * 타일 그림({@link Tile#picture})을 꺼낼 곳을 준다.
     *
     * @param p 꺼낼 곳, 없으면 null
     */
    public void setPictures(Pictures p) { pictures = p; }
    /**
     * 고른 아이콘 이미지({@link Tile#image})를 꺼낼 곳을 주고 다시 그린다.
     *
     * @param i 꺼낼 곳, 없으면 null
     */
    public void setImages(Images i) { images = i; invalidate(); }
    /**
     * 지금 타일 한 변 (px). 아직 자리를 잡지 않았으면 0
     *
     * @return 한 변 (px), 아직 모르면 0
     */
    public int tileSize() { return rects.isEmpty() ? 0 : Math.round(rects.get(0).width()); }
    /**
     * 새 타일. 크기를 알면 자리도 바로 다시 잡는다: 다시 그리기 직후의 누름이 옛 자리(또는 빈 자리)에 맞지 않게
     *
     * @param t 그릴 타일들 (칸 차례, 빈칸 포함)
     */
    public void set(List<Tile> t) { tiles.clear(); tiles.addAll(t); layoutTiles(); touch.tiles(ids()); requestLayout(); invalidate(); }

    /**
     * 지금 그린 타일을 글로 (디버그 {@code gui page} 의 답: 실기에서 페이지마다 떠 견준다). 캔버스에 그려서 uiautomator 로는 안 보인다
     *
     * @return 타일마다 한 줄
     */
    public String describe() { return describe(tiles); }

    private List<String> ids() {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < tiles.size(); i++) out.add(touched(i));
        return out;
    }

    /** 눌리는 빈칸의 이름 머리. 뒤에 칸 번호가 붙는다. 타일의 id 에 없는 글자다 */
    private static final String SPOT = "+";

    /** 그 칸이 눌렸을 때 {@link TileTouch} 에 줄 이름. 눌리지 않는 빈칸이면 null */
    private String touched(int i) {
        Tile t = tiles.get(i);
        return !t.isBlank() ? t.id : adder != null ? SPOT + i : null;
    }

    /** 타일마다 'id|아이콘 코드포인트(U+XXXX)|이름|부제|켜짐·흐림·강조·배지·이미지' 를 ' ; ' 로 잇는다. 없는 값은 '-', 빈칸은 '(빈칸)'. 아이콘은 글리프가 빠지면 글로 잡히게 코드포인트로 */
    @NotShown("디버그 인텐트의 답")
    static String describe(List<Tile> ts) {
        if (ts.isEmpty()) return "(타일 없음)";
        StringBuilder b = new StringBuilder();
        for (Tile t : ts) {
            if (b.length() > 0) b.append(" ; ");
            if (t.isBlank()) { b.append("(빈칸)"); continue; }
            List<String> state = new ArrayList<>();
            if (t.on) state.add("켜짐");
            if (t.dim) state.add("흐림");
            if (t.alert) state.add("강조");
            if (t.badge != null) state.add("배지 " + t.badge);
            if (t.image != null) state.add("이미지");
            String icon = t.icon == null || t.icon.isEmpty() ? "-" : String.format("U+%04X", t.icon.codePointAt(0));
            b.append(t.id).append('|').append(icon).append('|').append(t.label).append('|').append(t.sub == null ? "-" : t.sub).append('|').append(state.isEmpty() ? "-" : String.join("·", state));
        }
        return b.toString();
    }

    private void layoutTiles() {
        rects.clear();
        int w = getWidth(), h = getHeight();
        if (mover != null) {
            int last = tiles.size();
            while (last > 0 && tiles.get(last - 1).isBlank()) last--;
            tiles.subList(last, tiles.size()).clear();
            for (int n = TileLayout.cells(last, TileLayout.columns(w, h, HomeSlots.COLUMNS, HomeSlots.ROWS, wide), HomeSlots.ROWS); last < n; last++) tiles.add(Tile.blank());
        }
        cells = TileLayout.place(tiles.size(), w, h, HomeSlots.COLUMNS, HomeSlots.ROWS, wide);
        for (float[] r : cells)
            rects.add(new RectF(r[0], r[1], r[0] + r[2], r[1] + r[2]));
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { layoutTiles(); }

    /** 타일 안쪽 여백 (타일 한 변에 대한 비율): 라벨·작은 글씨가 이 안에만 그려진다 */
    private static final float TEXT_INSET = 0.08f;
    /** 그림 아이콘의 정사각형 칸: 한 변과 가운데 높이 (타일 한 변에 대한 비율). 글자 아이콘(글자 크기 0.36)만 하게 */
    private static final float ICON_BOX = 0.36f, ICON_MIDDLE = 0.37f;
    /** 고른 아이콘 이미지의 모서리 반지름 (그림 칸 한 변에 대한 비율) */
    private static final float IMAGE_CORNER = 0.22f;
    /** 든 타일은 이만큼 크게 그린다: 손가락 둘레로 보이게 */
    private static final float LIFT_SCALE = 1.12f;
    /** 흐르는 글의 속도: 초당 글자 크기의 몇 배만큼 (읽을 수 있게 천천히) */
    private static final float FLOW_EM_PER_SEC = 2.5f;

    /**
     * 라벨 한 줄을 그린다. 타일 안쪽 너비에 들어가면 가운데에, 조금 넘치면 글자를 줄여서, 그래도 넘치면 안쪽으로 잘라 옆으로 흐르게.
     * @return 다음에 다시 그릴 때까지 남은 ms: 흐르는 중이면 0, 멈춤 중이면 멈춤이 끝날 때까지, 흐르지 않으면 -1
     */
    private long drawLine(Canvas c, String text, RectF r, float y, long now) {
        float inset = r.width() * TEXT_INSET, left = r.left + inset, boxW = r.width() - 2 * inset;
        float textW = label.measureText(text), scale = TileMarquee.scale(textW, boxW);
        if (scale < 1f) {
            label.setTextSize(label.getTextSize() * scale);
            c.drawText(text, r.centerX(), y, label);
            return -1;
        }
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

    /** 타일 하나. 돌려주는 값은 {@link #drawLine} 과 같다 */
    private long drawTile(Canvas c, Tile t, RectF r, int back, long now) {
        float s = r.width(), rad = s * 0.16f;
        fill.setColor(back);
        c.drawRoundRect(r, rad, rad, fill);
        if (t.on || t.alert || BORDER != 0) {
            stroke.setColor(t.alert ? WARN : t.on ? ON : BORDER);
            stroke.setStrokeWidth(Math.max(LINE, s * 0.025f));
            c.drawRoundRect(r.left + 2, r.top + 2, r.right - 2, r.bottom - 2, rad, rad, stroke);
        }
        int fg = t.dim ? SUB : t.alert ? WARN : t.on ? ON : t.color != 0 ? t.color : ACCENT;
        icon.setColor(fg);
        icon.setTextSize(s * 0.36f);
        float cy = r.top + s * 0.50f;
        float side = s * ICON_BOX, mid = r.top + s * ICON_MIDDLE;
        imgDst.set(r.centerX() - side / 2f, mid - side / 2f, r.centerX() + side / 2f, mid + side / 2f);
        Drawable image = t.image == null ? null : images.get(t.image, Math.round(side));
        android.graphics.Bitmap picture = image != null || t.picture == null ? null : pictures.get(t.picture);
        if (image != null) {
            drawImage(c, image, imgDst, t.dim);
        } else if (picture != null) {
            // 가로세로 비율을 지켜 글자 아이콘만 한 정사각형 안에 넣는다
            float scale = side / Math.max(picture.getWidth(), picture.getHeight()), w = picture.getWidth() * scale / 2f, h = picture.getHeight() * scale / 2f;
            imgDst.set(r.centerX() - w, mid - h, r.centerX() + w, mid + h);
            plain.setAlpha(t.dim ? 90 : 255);
            c.drawBitmap(picture, null, imgDst, plain);
        } else {
            c.drawText(t.icon, r.centerX(), cy, icon);
        }
        label.setColor(t.dim ? SUB : TEXT);
        label.setTextSize(s * 0.105f);
        long redraw = drawLine(c, t.label, r, r.top + s * 0.74f, now);
        if (t.sub != null) {
            label.setColor(SUB);
            label.setTextSize(s * 0.075f);
            redraw = sooner(redraw, drawLine(c, t.sub, r, r.top + s * 0.87f, now));
        }
        if (t.badge != null) drawBadge(c, t, r);
        return redraw;
    }

    /** 고른 그림을 칸에 꽉 차게(가운데를 잘라) 둥근 모서리로. 움직이는 것은 보일 때만 움직인다 */
    private void drawImage(Canvas c, Drawable d, RectF box, boolean dim) {
        int iw = d.getIntrinsicWidth(), ih = d.getIntrinsicHeight();
        float side = box.width(), k = iw > 0 && ih > 0 ? side / Math.min(iw, ih) : 1f;
        float w = iw > 0 ? iw * k : side, h = ih > 0 ? ih * k : side;
        d.setBounds(Math.round(box.centerX() - w / 2f), Math.round(box.centerY() - h / 2f), Math.round(box.centerX() + w / 2f), Math.round(box.centerY() + h / 2f));
        d.setAlpha(dim ? 90 : 255);
        if (d instanceof Animatable a) {
            // 그 그림의 새 장은 Drawable.Callback 으로 이 격자에 온다 (invalidateDrawable → 그 칸)
            if (drawing.add(d) && !moving.contains(d)) d.setCallback(this);
            if (running && !a.isRunning()) a.start();
        }
        float rad = side * IMAGE_CORNER;
        imageClip.rewind();
        imageClip.addRoundRect(box, rad, rad, Path.Direction.CW);
        c.save();
        c.clipPath(imageClip);
        d.draw(c);
        c.restore();
    }

    @Override protected boolean verifyDrawable(Drawable who) { return moving.contains(who) || drawing.contains(who) || super.verifyDrawable(who); }

    /** 이번에 그리지 않은 움직이는 그림을 멈추고 놓는다 (타일이 빠졌거나 그림이 바뀌었다) */
    private void settleMoving() {
        for (Drawable d : moving) {
            if (drawing.contains(d)) continue;
            ((Animatable) d).stop();
            d.setCallback(null);
        }
        HashSet<Drawable> was = moving;
        moving = drawing;
        drawing = was;
        drawing.clear();
    }

    /** 움직여도 되는지 다시 본다: 화면이 꺼지거나 홈이 안 보이면 멈추고(전력), 다시 보이면 움직인다 */
    private void awake() {
        if (moving == null) return;   // 부모 생성자가 부를 때
        boolean run = isAttachedToWindow() && getWindowVisibility() == VISIBLE && isShown() && screenOn;
        if (run == running) return;
        running = run;
        for (Drawable d : moving) {
            if (run) ((Animatable) d).start();
            else ((Animatable) d).stop();
        }
        if (run) invalidate();
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); awake(); }
    @Override protected void onDetachedFromWindow() { super.onDetachedFromWindow(); awake(); }
    @Override protected void onWindowVisibilityChanged(int visibility) { super.onWindowVisibilityChanged(visibility); awake(); }
    @Override public void onScreenStateChanged(int state) {
        super.onScreenStateChanged(state);
        screenOn = state == SCREEN_STATE_ON;
        awake();
    }

    private void drawBadge(Canvas c, Tile t, RectF r) {
        float s = r.width(), half = s * 0.095f;
        label.setTextSize(s * 0.11f);
        float w = Math.max(half, label.measureText(t.badge) / 2f + half * 0.5f), x = r.right - s * 0.07f - w, y = r.top + s * 0.07f + half;
        fill.setColor(t.alert ? WARN : ACCENT);
        c.drawRoundRect(x - w, y - half, x + w, y + half, half, half, fill);
        label.setColor(PocketopColors.ink(t.alert ? WARN : ACCENT));
        c.drawText(t.badge, x, y - (label.ascent() + label.descent()) / 2f, label);
    }

    /** 끄는 동안의 칸 테두리: 놓을 수 있는 빈칸, 들고 나온 자리, 지금 놓일 칸 */
    private void drawSlot(Canvas c, RectF r, int color) {
        float s = r.width(), rad = s * 0.16f;
        stroke.setColor(color);
        stroke.setStrokeWidth(Math.max(LINE, s * 0.025f));
        c.drawRoundRect(r.left + 2, r.top + 2, r.right - 2, r.bottom - 2, rad, rad, stroke);
    }

    /** 눌리는 빈칸: 타일보다 옅은 + 하나. 타일이 아니라 자리로 보이게 바탕은 누르는 동안에만 */
    private void drawSpot(Canvas c, RectF r, boolean pressed) {
        float s = r.width(), arm = s * 0.07f;
        if (pressed) {
            fill.setColor(PRESSED);
            c.drawRoundRect(r, s * 0.16f, s * 0.16f, fill);
        }
        stroke.setColor(SUB);
        stroke.setAlpha(pressed ? 255 : 110);
        stroke.setStrokeWidth(Math.max(LINE, s * 0.018f));
        c.drawLine(r.centerX() - arm, r.centerY(), r.centerX() + arm, r.centerY(), stroke);
        c.drawLine(r.centerX(), r.centerY() - arm, r.centerX(), r.centerY() + arm, stroke);
        stroke.setAlpha(255);
    }

    /** 든 타일이 놓일 칸 (격자 밖이면 -1: 제자리로) */
    private int target() { return TileLayout.nearest(cells, fingerX - gripX, fingerY - gripY); }

    @Override protected void onDraw(Canvas c) {
        if (rects.size() != tiles.size()) layoutTiles();
        long now = android.os.SystemClock.uptimeMillis();
        long redraw = -1;   // 흐르는 글 중 가장 이른 다시 그릴 때까지 남은 ms (-1 = 없음)
        String up = touch.lifted();
        Tile lifted = null;
        for (int i = 0; i < tiles.size() && i < rects.size(); i++) {
            Tile t = tiles.get(i);
            RectF r = rects.get(i);
            if (up != null && t.id.equals(up)) {
                lifted = t;
                drawSlot(c, r, SUB);
            } else if (t.isBlank()) {
                if (up != null) drawSlot(c, r, PRESSED);
                else if (adder != null) drawSpot(c, r, touched(i).equals(touch.pressed()));
            } else {
                redraw = sooner(redraw, drawTile(c, t, r, t.id.equals(touch.pressed()) ? PRESSED : TILE, now));
            }
        }
        if (lifted != null) {
            int to = target();
            if (to >= 0) drawSlot(c, rects.get(to), ACCENT);
            float half = rects.get(0).width() * LIFT_SCALE / 2f, x = fingerX - gripX, y = fingerY - gripY;
            carried.set(x - half, y - half, x + half, y + half);
            redraw = sooner(redraw, drawTile(c, lifted, carried, PRESSED, now));
        }
        settleMoving();
        // 흐르는 글이 있을 때만 다시 그린다: 흐르는 중이면 다음 프레임, 처음·끝 멈춤 중이면 멈춤이 끝날 때 한 번.
        // 흐르는 글이 없으면 다시 그리기 0번
        if (redraw == 0) postInvalidateOnAnimation();
        else if (redraw > 0) postInvalidateDelayed(redraw);
    }

    private int hit(float x, float y) {
        for (int i = 0; i < rects.size() && i < tiles.size(); i++) if (rects.get(i).contains(x, y) && !tiles.get(i).isBlank()) return i;
        return -1;
    }

    private String idAt(float x, float y) {
        for (int i = 0; i < rects.size() && i < tiles.size(); i++) if (rects.get(i).contains(x, y)) return touched(i);
        return null;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                fingerX = e.getX();
                fingerY = e.getY();
                touch.down(e.getPointerId(0), idAt(fingerX, fingerY));
                removeCallbacks(lift);
                if (mover != null && hit(fingerX, fingerY) >= 0) postDelayed(lift, ViewConfiguration.getLongPressTimeout());
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE: {
                int at = e.findPointerIndex(touch.finger());
                if (at < 0) return true;
                fingerX = e.getX(at);
                fingerY = e.getY(at);
                if (touch.lifted() != null || touch.over(idAt(fingerX, fingerY))) invalidate();
                return true;
            }
            case MotionEvent.ACTION_POINTER_UP:
                // 누르던 손가락이 먼저 떨어졌다: 남은 손가락을 따라 타일이 튀지 않게 그만둔다
                if (e.getPointerId(e.getActionIndex()) == touch.finger()) release();
                return true;
            case MotionEvent.ACTION_UP: {
                int to = touch.lifted() == null ? -1 : target();
                TileTouch.End end = touch.up(idAt(e.getX(), e.getY()));
                release();
                if (end.press() != null && end.press().startsWith(SPOT)) { performClick(); adder.onAdd(Integer.parseInt(end.press().substring(SPOT.length()))); }
                else if (end.press() != null && listener != null) { performClick(); listener.onTile(tile(end.press())); }
                else if (end.drop() != null && to >= 0 && !tiles.get(to).id.equals(end.drop())) mover.onMove(tile(end.drop()), to);
                else if (end.drop() != null && to >= 0) mover.onStay(tile(end.drop()));
                return true;
            }
            case MotionEvent.ACTION_CANCEL: release(); return true;
        }
        return super.onTouchEvent(e);
    }

    private Tile tile(String id) {
        for (Tile t : tiles) if (t.id.equals(id)) return t;
        throw new IllegalStateException(id);   // 사라진 타일은 set 이 놓게 했다
    }

    /** 꾹 눌렀다: 그 타일을 든다 */
    private void lift() {
        int i = hit(fingerX, fingerY);
        if (i < 0 || !touch.lift()) return;
        gripX = fingerX - rects.get(i).centerX();
        gripY = fingerY - rects.get(i).centerY();
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        mover.onLift(tiles.get(i));
        invalidate();
    }

    /** 누르거나 들고 있던 것을 놓는다 */
    private void release() {
        removeCallbacks(lift);
        touch.cancel();
        invalidate();
    }

    /** 끄는 사이에 다른 페이지로 바뀌면 손가락 이벤트가 더 와도 놓지 않게 */
    @Override protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (touch != null && visibility != VISIBLE) release();   // 부모 생성자가 부를 때는 아직 null
        awake();
    }

    @Override public boolean performClick() { return super.performClick(); }
}
