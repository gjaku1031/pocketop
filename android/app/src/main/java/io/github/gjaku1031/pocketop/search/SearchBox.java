package io.github.gjaku1031.pocketop.search;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.input.HangulInput;
import io.github.gjaku1031.pocketop.input.KeyStroke;
import io.github.gjaku1031.pocketop.input.KeyboardLayout;
import io.github.gjaku1031.pocketop.shellinput.EvdevKeys;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.MonitorDraw;
import io.github.gjaku1031.pocketop.ui.Theme;

import java.util.List;

/**
 * 모니터의 검색창 (#160, ADR-0061): 데스크탑과 스트리밍 위에 같은 모양으로 뜬다. 모니터 모달과 같은 층 방식이다: 모니터 창은 포커스도
 * 누름도 받지 않고, 폰 화면이 받은 키와 마우스가 {@link #key}·{@link #pointer} 로 온다. 무엇을 보일지는 {@link SearchModel}.
 * <p>
 * 닫혀 있으면 {@link #layer} 의 자식이 없다: 모니터 창의 투명 영역을 막지 않는다 (F-23).
 * 친 글, 클립보드의 글, 창의 제목은 로그에 적지 않는다. 메인 스레드.
 */
public final class SearchBox {
    private static final String TAG = "PocketopSearch";
    /** 보이지 않는 곳까지 그리느라 느려지지 않게 자른 한 줄 */
    private static final int MAX_LINE = 160;

    /** 모니터 화면 쪽 */
    public interface Host {
        /** 열리거나 닫혔다 (바뀔 때만): 열려 있는 동안 모니터 앱으로 가던 키와 마우스를 이쪽으로 돌린다 */
        void shown(boolean up);
        /** 이 키보드의 배열 */
        KeyboardLayout layout();
        /** 다 찾지 못하는 까닭 (우분투가 꺼져 있다). 없으면 null */
        String note();
    }

    private static final class Row {
        LinearLayout view;
        TextView icon, title, sub;
    }

    public final FrameLayout layer;
    private final Context ctx;
    private final MonitorDraw draw;
    private final Typeface icons;
    private final SearchModel model;
    private final HangulInput.Composition text;
    private final Host host;
    private boolean up;
    private LinearLayout card;
    private TextView typed, foot;
    private Row[] rows;
    /** 누르고 있는 줄. 그 줄에서 떼야 고른 것이다 */
    private int armed = -1;
    private boolean armedOutside;
    private final int[] spot = new int[2], origin = new int[2];

    /**
     * @param monitor 모니터 화면의 Context
     * @param icons   앱의 아이콘 글꼴
     * @param text    이 검색창으로 내보내는 한글 조합 ({@link #commit}·{@link #preedit} 로 온다)
     */
    public SearchBox(Context monitor, Typeface icons, SearchModel model, HangulInput.Composition text, Host host) {
        this.ctx = monitor;
        this.icons = icons;
        this.model = model;
        this.text = text;
        this.host = host;
        draw = new MonitorDraw(monitor);
        layer = new FrameLayout(monitor);
    }

    public boolean up() { return up; }

    public void toggle() { if (up) close(); else open(); }

    private void open() {
        text.discard();
        model.open();
        build();
        paint();
        up = true;
        host.shown(true);
        Log.i(TAG, "검색창 열림");
    }

    public void close() {
        if (!up) return;
        text.discard();
        layer.removeView(card);
        card = null;
        rows = null;
        armed = -1;
        armedOutside = false;
        up = false;
        host.shown(false);
        Log.i(TAG, "검색창 닫힘");
    }

    /** 찾을 것이 달라졌다 (앱이나 창의 목록이 왔다) */
    public void refresh() {
        if (!up) return;
        model.refresh();
        paint();
    }

    @NotShown("디버그 인텐트의 답")
    public String state() { return up ? model.rows().size() + "줄" + (model.inClips() ? " 클립보드" : "") : "-"; }

    // ================= 키와 마우스 =================
    /** 확정된 글자 ({@code HangulInput.Output}) */
    public void commit(String s) { if (up) model.type(s); }

    /** 조합 중인 글자 */
    public void preedit(String s) { if (up) model.compose(s); }

    /** 열려 있는 동안의 키 하나 (뗌도 온다: 한글 조합기가 본다) */
    public void key(KeyStroke s, HangulInput.Key hangul) {
        if (!up) return;
        boolean chord = s.ctrl() || s.alt() || s.meta(), first = s.repeat() == 0;
        char c = s.down() && !chord && !hangul.isToggle() ? glyph(s) : 0;
        boolean composing = text.isComposing();
        if (c != 0) model.pressed(c);
        if (text.key(hangul)) {
            if (composing && s.down() && s.code() == KeyEvent.KEYCODE_DEL) model.unpressed();
            paint();
            return;
        }
        if (!s.down()) return;
        SearchModel.Key k = named(s, chord);
        if (k != null) after(model.key(k, first));
        else if (c != 0) {
            model.type(String.valueOf(c));
            paint();
        }
    }

    private static SearchModel.Key named(KeyStroke s, boolean chord) {
        switch (s.code()) {
            case KeyEvent.KEYCODE_ESCAPE: case KeyEvent.KEYCODE_BACK: return SearchModel.Key.ESC;
            case KeyEvent.KEYCODE_DEL: return chord ? SearchModel.Key.BACKSPACE_WORD : SearchModel.Key.BACKSPACE;
            default: break;
        }
        if (chord) return null;
        switch (s.code()) {
            case KeyEvent.KEYCODE_DPAD_UP: return SearchModel.Key.UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return SearchModel.Key.DOWN;
            case KeyEvent.KEYCODE_TAB: return s.shift() ? SearchModel.Key.UP : SearchModel.Key.DOWN;
            case KeyEvent.KEYCODE_PAGE_UP: return SearchModel.Key.PAGE_UP;
            case KeyEvent.KEYCODE_PAGE_DOWN: return SearchModel.Key.PAGE_DOWN;
            case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER: return SearchModel.Key.ENTER;
            default: return null;
        }
    }

    /** 그 키가 찍는 글자. 글자 키가 아니면 0 */
    private char glyph(KeyStroke s) {
        int k = s.code();
        if (k == KeyEvent.KEYCODE_SPACE) return ' ';
        if (k >= KeyEvent.KEYCODE_NUMPAD_0 && k <= KeyEvent.KEYCODE_NUMPAD_9) return (char) ('0' + k - KeyEvent.KEYCODE_NUMPAD_0);
        switch (k) {
            case KeyEvent.KEYCODE_NUMPAD_DIVIDE: return '/';
            case KeyEvent.KEYCODE_NUMPAD_MULTIPLY: return '*';
            case KeyEvent.KEYCODE_NUMPAD_SUBTRACT: return '-';
            case KeyEvent.KEYCODE_NUMPAD_ADD: return '+';
            case KeyEvent.KEYCODE_NUMPAD_DOT: return '.';
            default: break;
        }
        // 화면 키보드와 adb 가 만든 키에는 자리가 없고 키 값은 미국 배열의 것이다
        return s.scan() > 0 ? host.layout().glyph(s.scan(), s.shift()) : KeyboardLayout.US.glyph(EvdevKeys.scan(k), s.shift());
    }

    /** 마우스 왼쪽 버튼의 누름과 뗌. (x, y) = Pocketop 커서의 자리 ({@link #layer} 좌표 = 모니터 px) */
    public void pointer(float x, float y, boolean down) {
        if (!up) return;
        int row = rowAt(x, y);
        boolean outside = !inside(card, x, y);
        if (down) {
            armed = row;
            armedOutside = outside;
            return;
        }
        int was = armed;
        boolean wasOutside = armedOutside;
        armed = -1;
        armedOutside = false;
        if (outside && wasOutside) close();
        else if (row >= 0 && row == was) after(model.choose(row));
    }

    private int rowAt(float x, float y) {
        for (int i = 0; i < rows.length; i++) if (inside(rows[i].view, x, y)) return model.first() + i;
        return -1;
    }

    private boolean inside(View v, float x, float y) {
        if (!v.isLaidOut() || !v.isShown()) return false;
        v.getLocationInWindow(spot);
        layer.getLocationInWindow(origin);
        float left = spot[0] - origin[0], top = spot[1] - origin[1];
        return x >= left && x < left + v.getWidth() && y >= top && y < top + v.getHeight();
    }

    private void after(SearchModel.Reply r) {
        if (r == SearchModel.Reply.CLOSE) close();
        else if (r == SearchModel.Reply.CHANGED) {
            text.discard();   // 클립보드 기록으로 들어갔거나 지웠다: 앞에서 조합하던 글자를 잇지 않는다
            paint();
        }
    }

    // ================= 그리기 =================
    private void build() {
        card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(draw.px(20), draw.px(16), draw.px(20), draw.px(14));
        card.setBackground(draw.round(Theme.BASE, Theme.OVERLAY0));
        LinearLayout head = line();
        TextView glass = icon(Theme.I_SEARCH, Theme.SUBTEXT0);
        head.addView(glass, new LinearLayout.LayoutParams(draw.px(56), LinearLayout.LayoutParams.WRAP_CONTENT));
        typed = draw.text("", 32, Theme.TEXT, false);
        typed.setSingleLine(true);
        typed.setEllipsize(TextUtils.TruncateAt.START);   // 치고 있는 끝이 늘 보이게
        head.addView(typed, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(head);
        rows = new Row[SearchModel.ROWS];
        for (int i = 0; i < rows.length; i++) card.addView((rows[i] = row()).view);
        foot = draw.text("", 18, Theme.SUBTEXT0, false);
        foot.setPadding(draw.px(16), draw.px(10), draw.px(16), 0);
        card.addView(foot);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(draw.px(900), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = draw.px(260);   // 줄 수가 달라져도 치는 자리는 그대로
        layer.addView(card, lp);
    }

    private LinearLayout line() {
        LinearLayout l = new LinearLayout(ctx);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(draw.px(16), draw.px(6), draw.px(16), draw.px(6));
        return l;
    }

    private TextView icon(String glyph, int color) {
        TextView t = draw.text(glyph, 26, color, false);
        t.setTypeface(icons);
        return t;
    }

    private Row row() {
        Row r = new Row();
        r.view = line();
        r.icon = icon("", Theme.LAVENDER);
        r.view.addView(r.icon, new LinearLayout.LayoutParams(draw.px(56), LinearLayout.LayoutParams.WRAP_CONTENT));
        r.title = draw.text("", 24, Theme.TEXT, false);
        r.title.setSingleLine(true);
        r.title.setEllipsize(TextUtils.TruncateAt.END);
        r.view.addView(r.title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        r.sub = draw.text("", 18, Theme.SUBTEXT0, false);
        r.sub.setSingleLine(true);
        r.sub.setPadding(draw.px(16), 0, 0, 0);
        r.view.addView(r.sub);
        return r;
    }

    private void paint() {
        if (card == null) return;
        String now = model.text();
        typed.setText(now.isEmpty() ? Texts.get(model.inClips() ? R.string.search_hint_clips : R.string.search_hint) : now + "▏");
        typed.setTextColor(now.isEmpty() ? Theme.SUBTEXT0 : Theme.TEXT);
        List<SearchItem> all = model.rows();
        for (int i = 0, from = model.first(); i < rows.length; i++) {
            Row r = rows[i];
            int n = from + i;
            r.view.setVisibility(n < all.size() ? View.VISIBLE : View.GONE);
            if (n >= all.size()) continue;
            SearchItem it = all.get(n);
            r.icon.setText(glyph(it.kind()));
            r.title.setText(it.title().length() > MAX_LINE ? it.title().substring(0, MAX_LINE) : it.title());
            r.sub.setText(it.sub());
            r.view.setBackground(n == model.at() ? draw.round(Theme.SURFACE1, 0) : null);
        }
        String note = host.note(), none = all.isEmpty() ? Texts.get(model.inClips() ? R.string.search_no_clips : R.string.search_none) : null;
        foot.setText(none != null && note != null ? none + " " + note : none != null ? none : note != null ? note : Texts.get(R.string.search_keys));
    }

    private static String glyph(SearchItem.Kind k) {
        switch (k) {
            case CALC: return "\uf1ec";
            case APP: return Theme.I_TAB;
            case WINDOW: return "\uf2d2";
            case CLIP: return Theme.I_PASTE;
            default: return "\uf0e7";
        }
    }
}
