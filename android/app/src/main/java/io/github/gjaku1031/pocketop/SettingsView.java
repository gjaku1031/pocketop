package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.SettingsPage.Group;
import io.github.gjaku1031.pocketop.SettingsPage.Kind;
import io.github.gjaku1031.pocketop.SettingsPage.Row;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.ArrayList;
import java.util.List;

/**
 * 설정 화면의 뷰: 왼쪽에 묶음, 오른쪽에 항목. 무엇을 보이는지는 {@link SettingsPage}, 누른 뒤의 일은 {@link Listener}({@code PhoneDeck}).
 * 글은 줄을 바꿔 모두 보인다: 폰의 글자 크기를 키우면 줄이 높아지고 넘치면 스크롤된다. 높이를 정해 두지 않는다
 */
final class SettingsView {
    interface Listener {
        void press(Row r);
        /** － 나 ＋ (dir -1·1) */
        void step(Row r, int dir);
    }

    /** 누를 것의 가장 작은 크기 (dp) */
    private static final int TOUCH = 56;
    /** 빠른 타일의 가장 작은 한 변 (dp): 글이 길거나 크면 늘어난다 */
    private static final int TILE = 116;

    final LinearLayout view;
    private final Context c;
    private final Typeface iconFace;
    private final Listener listener;
    private final LinearLayout tabs, list;
    private final ScrollView listScroll;
    private Group group = Group.LOOK;
    private SettingsPage.Values values = SettingsPage.Values.NONE;
    private List<Row> shown = List.of();
    private final List<Cell> cells = new ArrayList<>();

    SettingsView(Context c, Typeface iconFace, Listener listener) {
        this.c = c;
        this.iconFace = iconFace;
        this.listener = listener;
        view = new LinearLayout(c);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setPadding(dp(10), dp(3), dp(10), dp(8));
        tabs = column();
        list = column();
        listScroll = scroll(list);
        view.addView(scroll(tabs), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 3f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 7f);
        lp.setMarginStart(dp(10));
        view.addView(listScroll, lp);
    }

    /** 그 묶음을 편다. 줄이 없는 묶음이면 {@link #show} 가 첫 묶음으로 바꾼다 */
    void open(Group g) {
        group = g;
        show(values);
        listScroll.scrollTo(0, 0);
    }

    /** 이 값으로 그린다 */
    void show(SettingsPage.Values v) {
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
        List<Row> rows = SettingsPage.rows(group, v);
        // 같은 줄들이면 글만 고친다: 뷰를 갈아 끼우면 잇달아 누르던 ＋ 의 누름이 사라지고 스크롤이 튄다
        if (same(rows, shown)) for (int i = 0; i < rows.size(); i++) cells.get(i).set(rows.get(i));
        else {
            list.removeAllViews();
            cells.clear();
            for (Row r : rows) {
                Cell cell = new Cell(r);
                cells.add(cell);
                list.addView(cell.root, r.kind() == Kind.TILE ? tile() : gap());
            }
        }
        shown = rows;
    }

    private LinearLayout.LayoutParams tile() {
        LinearLayout.LayoutParams lp = gap();
        lp.width = LinearLayout.LayoutParams.WRAP_CONTENT;
        return lp;
    }

    private static boolean same(List<Row> a, List<Row> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Row x = a.get(i), y = b.get(i);
            // 이름이 다르면 언어가 바뀐 것이다: 버튼의 읽기용 이름도 새로 적게 다시 만든다
            if (!x.id().equals(y.id()) || x.kind() != y.kind() || !x.label().equals(y.label())) return false;
        }
        return true;
    }

    /** 지금 보이는 것 (디버그 {@code gui "page settings"}) */
    String describe() { return group + " " + shown; }

    /** 줄 하나: [이름, 값, 설명 | 오른쪽에 － ＋ 나 켬·끔이나 › 나 단추] */
    private final class Cell {
        final LinearLayout root = new LinearLayout(c);
        private final TextView label = text("", 17, TileGrid.TEXT, true), value = text("", 15, TileGrid.ACCENT, true), sub = text("", 13, TileGrid.SUB, false);
        private final TextView side = text("", 16, TileGrid.SUB, true);
        /** {@link Kind#TILE} 의 아이콘 (다른 줄이면 null) */
        private TextView icon;
        private Row row;

        Cell(Row r) {
            root.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout texts = column();
            if (r.kind() == Kind.TILE) {
                icon = text("", 34, TileGrid.ACCENT, false);
                icon.setTypeface(iconFace);
                texts.setGravity(Gravity.CENTER_HORIZONTAL);
                texts.addView(icon);
                root.setGravity(Gravity.CENTER);
            }
            texts.addView(label);
            texts.addView(value);
            texts.addView(sub);
            if (icon != null) root.addView(texts);
            else root.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            if (r.kind() == Kind.STEP) {
                root.addView(stepper("－", R.string.settings_less, -1));
                root.addView(stepper("＋", R.string.settings_more, 1));
            } else if (icon == null) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMarginStart(dp(10));
                if (r.kind() == Kind.CHANGE || r.kind() == Kind.VIEW) {
                    // 모양만 단추다: 누름은 줄 전체가 받는다
                    side.setBackground(round(c, TileGrid.PRESSED));
                    side.setPadding(dp(12), dp(8), dp(12), dp(8));
                    side.setTextColor(TileGrid.TEXT);
                }
                root.addView(side, lp);
            }
            if (r.kind() == Kind.NOTE) {
                // 칸을 그리지 않는다: 설정 항목처럼 보이면 누르려 한다
                label.setTextSize(14);
                label.setTextColor(TileGrid.SUB);
                label.setTypeface(Typeface.DEFAULT);
                root.setPadding(dp(14), dp(4), dp(14), dp(4));
            } else if (r.kind() == Kind.STEP || r.kind() == Kind.INFO || r.kind() == Kind.PROBLEM) plain(root);
            else press(root, TileGrid.TILE, () -> listener.press(row));
            if (icon != null) { root.setMinimumWidth(dp(TILE)); root.setMinimumHeight(dp(TILE)); }
            if (r.kind() == Kind.PROBLEM) value.setTextColor(TileGrid.WARN);
            set(r);
        }

        private View stepper(String sign, int name, int dir) {
            TextView b = text(sign, 24, TileGrid.TEXT, true);
            b.setGravity(Gravity.CENTER);
            b.setContentDescription(Texts.get(name));
            press(b, TileGrid.PRESSED, () -> listener.step(row, dir));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(dp(8));
            b.setLayoutParams(lp);
            return b;
        }

        void set(Row r) {
            row = r;
            put(label, r.label());
            put(value, r.value());
            put(sub, r.sub());
            if (icon != null) {
                icon.setText(r.on() ? PhoneDeckTiles.I_WIRELESS : PhoneDeckTiles.I_WIRELESS_OFF);   // 타일은 아직 무선 디버깅 하나다
                icon.setTextColor(r.on() ? TileGrid.ON : TileGrid.SUB);
            }
            if (r.kind() == Kind.SWITCH) {
                side.setText(Texts.get(r.on() ? R.string.settings_on : R.string.settings_off));
                side.setTextColor(r.on() ? TileGrid.ON : TileGrid.SUB);
            } else if (r.kind() == Kind.CHANGE || r.kind() == Kind.VIEW) side.setText(Texts.get(r.kind() == Kind.CHANGE ? R.string.settings_change : R.string.settings_view_list));
            else side.setText(r.kind() == Kind.PICK || r.kind() == Kind.OPEN ? "›" : "");
        }

        private void put(TextView t, String s) {
            t.setVisibility(s == null ? View.GONE : View.VISIBLE);
            if (s != null && !s.contentEquals(t.getText())) t.setText(s);
        }
    }

    // ================= 설정 화면과 그 안의 페이지(라이선스)가 같이 쓰는 모양 =================
    private LinearLayout column() { return column(c); }

    static LinearLayout column(Context c) {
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

    static LinearLayout.LayoutParams gap(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(c, 4), 0, 0);
        return lp;
    }

    private TextView text(String s, float sp, int color, boolean bold) { return text(c, s, sp, color, bold); }

    /** 줄을 바꾸는 글 ({@link PhoneDeck#label} 은 한 줄로 자른다) */
    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private void press(View v, int color, Runnable r) { press(c, v, color, r); }

    /** 누르면 타일처럼 색이 바뀌는 칸 */
    static void press(Context c, View v, int color, Runnable r) {
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed}, round(c, color == TileGrid.PRESSED ? TileGrid.SUB : TileGrid.PRESSED));
        bg.addState(new int[0], round(c, color));
        v.setBackground(bg);
        size(c, v);
        v.setOnClickListener(x -> r.run());
        v.setFocusable(false);   // 포커스를 가져가면 잡은 마우스가 풀린다
    }

    private void plain(View v) {
        v.setBackground(round(c, TileGrid.TILE));
        size(c, v);
    }

    private static void size(Context c, View v) {
        v.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        v.setMinimumHeight(dp(c, TOUCH));
        v.setMinimumWidth(dp(c, TOUCH));
    }

    private static GradientDrawable round(Context c, int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, 8));
        return d;
    }

    private int dp(float v) { return dp(c, v); }

    private static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }
}
