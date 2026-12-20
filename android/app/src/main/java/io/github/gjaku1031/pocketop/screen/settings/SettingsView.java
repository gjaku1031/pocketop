package io.github.gjaku1031.pocketop.screen.settings;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.screen.phone.PhoneScreenTiles;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Group;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Kind;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Row;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Fonts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.ArrayList;
import java.util.List;

/**
 * 설정 화면의 뷰: 왼쪽에 묶음, 오른쪽에 항목. 무엇을 보이는지는 {@link SettingsPage}, 누른 뒤의 일은 {@link Listener}({@code PhoneScreen}).
 * 글은 줄을 바꿔 모두 보인다: 폰의 글자 크기를 키우면 줄이 높아지고 넘치면 스크롤된다. 높이를 정해 두지 않는다
 */
public final class SettingsView {
    /** 설정 줄의 누름을 듣는 쪽 ({@code PhoneScreen}). 메인 스레드에서 부른다. */
    public interface Listener {
        /**
         * 줄이나 그 단추를 눌렀다.
         *
         * @param r 누른 줄
         */
        public void press(Row r);
        /**
         * － 나 ＋ (dir -1·1)
         *
         * @param r   누른 줄 (밀대)
         * @param dir -1 이면 －, 1 이면 ＋
         */
        void step(Row r, int dir);
    }

    /** 누를 것의 가장 작은 크기 (dp) */
    private static final int TOUCH = 56;
    /** 빠른 타일의 가장 작은 한 변 (dp): 글이 길거나 크면 늘어난다 */
    private static final int TILE = 116;

    public final LinearLayout view;
    private final Context c;
    private final LinearLayout tabs;
    private final Rows rows;
    private final ScrollView listScroll;
    private Group group = Group.LOOK;
    private SettingsPage.Values values = SettingsPage.Values.NONE;

    /**
     * 설정 화면의 뷰를 만든다. 값은 {@link #show} 로 준다.
     *
     * @param c        그릴 화면의 Context
     * @param iconFace 아이콘 글리프의 글꼴
     * @param listener 누름을 들을 쪽
     */
    public SettingsView(Context c, Typeface iconFace, Listener listener) {
        this.c = c;
        view = new LinearLayout(c);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setPadding(dp(10), dp(3), dp(10), dp(8));
        tabs = column();
        rows = new Rows(c, iconFace, listener);
        listScroll = scroll(rows.view);
        view.addView(scroll(tabs), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 3f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 7f);
        lp.setMarginStart(dp(10));
        view.addView(listScroll, lp);
    }

    /**
     * 지금 편 묶음.
     *
     * @return 묶음
     */
    public Group group() { return group; }

    /**
     * 그 묶음을 편다. 줄이 없는 묶음이면 {@link #show} 가 첫 묶음으로 바꾼다
     *
     * @param g 펼 묶음
     */
    public void open(Group g) {
        group = g;
        show(values);
        listScroll.scrollTo(0, 0);
    }

    /**
     * 그 묶음을 그 줄부터 보이게 편다. 화면에 놓인 뒤라야 줄의 자리를 안다
     *
     * @param g  펼 묶음
     * @param id 먼저 보일 줄의 id
     */
    public void open(Group g, String id) {
        open(g);
        listScroll.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (!listScroll.isShown()) return true;
                listScroll.getViewTreeObserver().removeOnPreDrawListener(this);
                View at = rows.find(id);
                if (at != null) listScroll.scrollTo(0, at.getTop());
                return true;
            }
        });
    }

    /**
     * 이 값으로 그린다
     *
     * @param v 설정 화면의 값
     */
    public void show(SettingsPage.Values v) {
        values = v;
        List<Group> groups = SettingsPage.groups(v);
        if (!groups.contains(group)) group = groups.get(0);
        tabs.removeAllViews();
        for (Group g : groups) {
            TextView t = text(g.title(), 16, g == group ? TileGrid.ON : TileGrid.TEXT, true);
            t.setGravity(Gravity.CENTER_VERTICAL);
            press(t, g == group ? TileGrid.PRESSED : TileGrid.TILE, () -> { if (g != group) open(g); });
            tabs.addView(t, gap());
        }
        rows.show(SettingsPage.rows(group, v));
    }

    /** 설정 줄의 목록 */
    static final class Rows {
        public final LinearLayout view;
        private final Context c;
        private final Typeface iconFace;
        private final Listener listener;
        private final List<Cell> cells = new ArrayList<>();
        List<Row> shown = List.of();

        Rows(Context c, Typeface iconFace, Listener listener) {
            this.c = c;
            this.iconFace = iconFace;
            this.listener = listener;
            view = column(c);
        }

        /**
         * 줄들을 그린다. 같은 줄들이면 글만 고친다. 메인 스레드.
         *
         * @param rows 보일 줄들 (위에서 아래로)
         */
        public void show(List<Row> rows) {
            // 같은 줄들이면 글만 고친다: 뷰를 갈아 끼우면 잇달아 누르던 ＋ 의 누름이 사라지고 스크롤이 튄다
            if (same(rows, shown)) for (int i = 0; i < rows.size(); i++) cells.get(i).set(rows.get(i));
            else {
                view.removeAllViews();
                cells.clear();
                for (Row r : rows) {
                    Cell cell = new Cell(c, iconFace, listener, r);
                    cells.add(cell);
                    LinearLayout.LayoutParams lp = gap(c);
                    if (r.kind() == Kind.TILE) lp.width = LinearLayout.LayoutParams.WRAP_CONTENT;
                    view.addView(cell.root, lp);
                }
            }
            shown = rows;
        }

        /** 그 줄의 뷰. 없으면 null */
        View find(String id) {
            for (int i = 0; i < shown.size(); i++) if (shown.get(i).id().equals(id)) return cells.get(i).root;
            return null;
        }

        private static boolean same(List<Row> a, List<Row> b) {
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) {
                Row x = a.get(i), y = b.get(i);
                // 이름이 다르면 언어가 바뀐 것이다: 버튼의 읽기용 이름도 새로 적게 다시 만든다
                if (!x.id().equals(y.id()) || x.kind() != y.kind() || !x.label().equals(y.label())) return false;
                // ⓘ·단추·따로 눌리는 스위치는 줄을 만들 때 붙인다: 생기거나 없어지면 다시 만든다
                if ((x.info() == null) != (y.info() == null) || (x.tap() == null) != (y.tap() == null)) return false;
                if (x.button() == null ? y.button() != null : y.button() == null || !x.button().label().equals(y.button().label())) return false;
            }
            return true;
        }
    }

    /**
     * 지금 보이는 것 (디버그 {@code debug page settings})
     *
     * @return 묶음과 보이는 줄
     */
    public String describe() { return group + " " + rows.shown; }

    /**
     * 줄 하나: [이름, 값, 짧은 글 (펼친 설명) | 오른쪽에 단추, － ＋ 나 켬·끔이나 › 나 단추, ⓘ].
     * ⓘ 를 누르면 그 줄 아래에 긴 설명이 펴지고 다시 누르면 접힌다 (줄을 다시 만들 때까지 기억한다)
     */
    private static final class Cell {
        final LinearLayout root;
        private final Context c;
        private final Listener listener;
        private final TextView label, value, sub, side, info;
        /** ⓘ 단추, 줄 오른쪽의 단추 (없으면 null) */
        private TextView infoButton, extra;
        /** 설명이 펴져 있다 */
        private boolean infoOpen;
        /** {@link Kind#TILE} 의 아이콘 (다른 줄이면 null) */
        private TextView icon;
        private Row row;

        Cell(Context c, Typeface iconFace, Listener listener, Row r) {
            this.c = c;
            this.listener = listener;
            root = new LinearLayout(c);
            label = text(c, "", 17, TileGrid.TEXT, true);
            value = text(c, "", 15, TileGrid.ACCENT, true);
            sub = text(c, "", 13, TileGrid.SUB, false);
            side = text(c, "", 16, TileGrid.SUB, true);
            info = text(c, "", 13, TileGrid.SUB, false);
            info.setVisibility(View.GONE);
            root.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout texts = column(c);
            if (r.kind() == Kind.TILE) {
                icon = text(c, "", 34, TileGrid.ACCENT, false);
                icon.setTypeface(iconFace);
                texts.setGravity(Gravity.CENTER_HORIZONTAL);
                texts.addView(icon);
                root.setGravity(Gravity.CENTER);
            }
            texts.addView(label);
            texts.addView(value);
            texts.addView(sub);
            texts.addView(info);
            if (icon != null) root.addView(texts);
            else root.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            if (r.kind() == Kind.STEP) {
                root.addView(stepper("－", R.string.settings_less, -1));
                root.addView(stepper("＋", R.string.settings_more, 1));
            } else if (icon == null) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMarginStart(dp(c, 10));
                if (r.button() != null) {
                    extra = text(c, r.button().label(), 15, TileGrid.TEXT, true);
                    extra.setGravity(Gravity.CENTER);
                    press(c, extra, TileGrid.PRESSED, () -> listener.press(row.button()));
                    root.addView(extra, lp);
                    lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    lp.setMarginStart(dp(c, 10));
                }
                if (r.kind() == Kind.SWITCH && r.tap() != null) {
                    // 줄의 누름은 다음 할 일이다: 켬·끔은 저만 받는다
                    side.setGravity(Gravity.CENTER);
                    press(c, side, TileGrid.PRESSED, () -> listener.press(row.flip()));
                } else if (r.kind() == Kind.CHANGE || r.kind() == Kind.VIEW) {
                    // 모양만 단추다: 누름은 줄 전체가 받는다
                    side.setBackground(round(c, TileGrid.PRESSED));
                    side.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
                    side.setTextColor(TileGrid.TEXT);
                }
                root.addView(side, lp);
            }
            if (r.info() != null) {
                infoButton = text(c, "ⓘ", 20, TileGrid.SUB, false);
                infoButton.setGravity(Gravity.CENTER);
                press(c, infoButton, TileGrid.TILE, () -> { infoOpen = !infoOpen; showInfo(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMarginStart(dp(c, 4));
                root.addView(infoButton, lp);
            }
            if (r.kind() == Kind.NOTE) {
                // 칸을 그리지 않는다: 설정 항목처럼 보이면 누르려 한다
                label.setTextSize(14);
                label.setTextColor(TileGrid.SUB);
                label.setTypeface(Fonts.pocketop(false));
                root.setPadding(dp(c, 14), dp(c, 4), dp(c, 14), dp(c, 4));
            } else if (r.kind() == Kind.STEP || r.kind() == Kind.INFO || r.kind() == Kind.PROBLEM) plain(c, root);
            else press(c, root, TileGrid.TILE, () -> listener.press(row));
            if (icon != null) { root.setMinimumWidth(dp(c, TILE)); root.setMinimumHeight(dp(c, TILE)); }
            if (r.kind() == Kind.PROBLEM) value.setTextColor(TileGrid.WARN);
            set(r);
        }

        private View stepper(String sign, int name, int dir) {
            TextView b = text(c, sign, 24, TileGrid.TEXT, true);
            b.setGravity(Gravity.CENTER);
            b.setContentDescription(Texts.get(name));
            press(c, b, TileGrid.PRESSED, () -> listener.step(row, dir));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(dp(c, 8));
            b.setLayoutParams(lp);
            return b;
        }

        void set(Row r) {
            row = r;
            put(label, r.label());
            put(value, r.value());
            put(sub, r.sub());
            if (extra != null && r.button() != null) put(extra, r.button().label());
            showInfo();
            if (icon != null) {
                icon.setText(r.on() ? PhoneScreenTiles.I_WIRELESS : PhoneScreenTiles.I_WIRELESS_OFF);   // 타일은 아직 무선 디버깅 하나다
                icon.setTextColor(r.on() ? TileGrid.ON : TileGrid.SUB);
            }
            if (r.kind() == Kind.SWITCH) {
                side.setText(Texts.get(r.on() ? R.string.settings_on : R.string.settings_off));
                side.setTextColor(r.on() ? TileGrid.ON : TileGrid.SUB);
            } else if (r.kind() == Kind.CHANGE || r.kind() == Kind.VIEW) side.setText(Texts.get(r.kind() == Kind.CHANGE ? R.string.settings_change : R.string.settings_view_list));
            else side.setText(r.kind() == Kind.PICK || r.kind() == Kind.OPEN ? "›" : "");
        }

        /** ⓘ 의 설명을 펴거나 접고, 읽기용 이름을 그에 맞춘다 */
        private void showInfo() {
            if (infoButton == null || row.info() == null) return;
            put(info, infoOpen ? row.info() : null);
            infoButton.setContentDescription(Texts.get(infoOpen ? R.string.settings_info_hide : R.string.settings_info_show) + ": " + row.label());
        }

        private void put(TextView t, String s) {
            t.setVisibility(s == null ? View.GONE : View.VISIBLE);
            if (s != null && !s.contentEquals(t.getText())) t.setText(s);
        }
    }

    // ================= 설정 화면과 그 안의 페이지(라이선스)가 같이 쓰는 모양 =================
    private LinearLayout column() { return column(c); }

    /**
     * 세로로 쌓는 칸을 만든다.
     *
     * @param c 그릴 화면의 Context
     * @return 칸
     */
    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static ScrollView scroll(View v) {
        ScrollView s = new ScrollView(v.getContext());
        s.setFocusable(false);
        s.addView(v);
        return s;
    }

    private LinearLayout.LayoutParams gap() { return gap(c); }

    /**
     * 줄 사이를 4dp 띄우는 배치값.
     *
     * @param c 그릴 화면의 Context (dp 를 잰다)
     * @return 배치값 (너비는 가득)
     */
    public static LinearLayout.LayoutParams gap(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(c, 4), 0, 0);
        return lp;
    }

    private TextView text(String s, float sp, int color, boolean bold) { return text(c, s, sp, color, bold); }

    /**
     * 줄을 바꾸는 글 ({@link PhoneScreen#label} 은 한 줄로 자른다)
     *
     * @param c     그릴 화면의 Context
     * @param s     글
     * @param sp    글자 크기 (sp)
     * @param color 글자색 0xAARRGGBB
     * @param bold  굵게
     * @return 글 뷰
     */
    public static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        io.github.gjaku1031.pocketop.ui.Fonts.pocketop(t, bold);
        return t;
    }

    private void press(View v, int color, Runnable r) { press(c, v, color, r); }

    /**
     * 누르면 타일처럼 색이 바뀌는 칸
     *
     * @param c     그릴 화면의 Context
     * @param v     칸 (포커스를 받지 않게 바꾼다)
     * @param color 바탕색 0xAARRGGBB
     * @param r     누르면 할 일
     */
    public static void press(Context c, View v, int color, Runnable r) {
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed}, round(c, color == TileGrid.PRESSED ? TileGrid.SUB : TileGrid.PRESSED));
        bg.addState(new int[0], round(c, color));
        v.setBackground(bg);
        size(c, v);
        v.setOnClickListener(x -> r.run());
        v.setFocusable(false);   // 포커스를 가져가면 잡은 마우스가 풀린다
    }

    private static void plain(Context c, View v) {
        v.setBackground(round(c, TileGrid.TILE));
        size(c, v);
    }

    private static void size(Context c, View v) {
        v.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        v.setMinimumHeight(dp(c, TOUCH));
        v.setMinimumWidth(dp(c, TOUCH));
    }

    private static Drawable round(Context c, int color) { return TileGrid.card(color, dp(c, 8)); }

    private int dp(float v) { return dp(c, v); }

    private static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }
}
