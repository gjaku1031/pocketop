package io.github.gjaku1031.pocketop.screen.settings;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.screen.phone.PhoneScreenTiles;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Group;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Kind;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Row;
import io.github.gjaku1031.pocketop.shellinput.ShellInput;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Fonts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.ArrayList;
import java.util.List;

/**
 * 설정 화면의 뷰: 맨 위에 검색 칸, 그 아래 왼쪽에 묶음, 오른쪽에 항목. 검색 칸에 치면 묶음·항목 대신 찾은 줄의 목록({@link SettingsSearch})이 보인다. 무엇을 보이는지는 {@link SettingsPage}, 누른 뒤의 일은 {@link Listener}({@code PhoneScreen}).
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
        /**
         * 검색 칸이 포커스를 얻거나 잃었다: 얻은 동안 바깥 키보드의 키가 그 칸으로 가야 한다 ({@code InputCapture#phoneField}).
         *
         * @param on 칸이 포커스를 얻었으면 참
         */
        void typing(boolean on);
    }

    /** 누를 것의 가장 작은 크기 (dp): 설정 밖의 창(고르기 창 등)이 쓰는 {@link #press} */
    private static final int TOUCH = 56;
    /**
     * 설정 줄과 줄 안 단추의 가장 작은 높이 (dp): 터치 과녁 48dp. 줄은 제목 한 줄 + 짧은 상태 한 줄이 들어가는 만큼만 커진다.
     * 전에는 줄 안의 ⓘ·켬끔·단추도 {@link #TOUCH} 56dp 에 줄의 위아래 여백 8dp 씩이 더해져 72dp 였다
     */
    private static final int ROW = 48;
    /** 줄 글의 위아래 여백, 줄 사이 (dp). 같은 꼴의 줄을 그리는 다른 페이지(게임 스트리밍)도 쓴다 */
    public static final int ROW_PAD = 6, ROW_GAP = 3;
    /**
     * 줄 안 단추의 한 가지 꼴 ({@link #chip}, 주사율 줄의 '변경' 단추가 기준): 보이는 높이 32dp, 글 둘레 좌우 12dp, 모서리 8dp, 글 15sp.
     * 누르는 영역은 그보다 넓게 {@link #ROW} 48dp 이고, 보이는 칸은 그 안에 좌우 {@link #CHIP_INSET_X} 를 띄운다
     */
    private static final int CHIP_H = 32, CHIP_PAD_X = 12, CHIP_INSET_X = 4;
    private static final float CHIP_SP = 15;
    /** 빠른 타일의 가장 작은 한 변 (dp): 글이 길거나 크면 늘어난다 */
    private static final int TILE = 116;
    /** 찾은 줄로 간 뒤 그 줄을 돋보이게 하는 동안 (ms) */
    private static final long FLASH_MS = 1500;

    /** 설정 칸: 묶음·줄 위에 ⓘ 말풍선 층을 겹친다 */
    public final FrameLayout view;
    private final Context c;
    private final InfoBubble bubble;
    private final LinearLayout tabs;
    private final Rows rows;
    private final ScrollView listScroll;
    /** 묶음과 항목 (검색 중에는 숨는다) */
    private final LinearLayout content;
    /** 검색 칸을 두른 띠 (칸에 포커스가 있으면 테두리) */
    private LinearLayout bar;
    /** 검색 칸과 그 지우기 단추 */
    private final EditText search;
    private final TextView clear;
    /** 찾은 줄의 목록 (검색 중에만 보인다) */
    private final LinearLayout results;
    private final ScrollView resultScroll;
    private final Listener listener;
    /** 지금 보이는 찾은 줄 (같으면 다시 그리지 않는다) */
    private List<SettingsSearch.Hit> hits = List.of();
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
        this.listener = listener;
        content = new LinearLayout(c);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setPadding(dp(10), dp(3), dp(10), dp(8));
        tabs = column();
        bubble = new InfoBubble(c);
        rows = new Rows(c, iconFace, listener, bubble);
        listScroll = scroll(rows.view);
        // 굴리면 ⓘ 와 풍선이 어긋난다: 닫는다
        listScroll.setOnScrollChangeListener((v, x, y, ox, oy) -> bubble.close());
        content.addView(scroll(tabs), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 3f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 7f);
        lp.setMarginStart(dp(10));
        content.addView(listScroll, lp);
        search = searchField();
        clear = text("✕", 17, TileGrid.SUB, false);
        clear.setGravity(Gravity.CENTER);
        press(clear, TileGrid.TILE, this::clearSearch);
        slim(c, clear);
        clear.setVisibility(View.GONE);
        bar = new LinearLayout(c);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        outline(false);
        bar.addView(search, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(clear, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        results = column();
        results.setPadding(dp(10), 0, dp(10), dp(8));
        resultScroll = scroll(results);
        resultScroll.setVisibility(View.GONE);

        LinearLayout page = column();
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        barLp.setMargins(dp(10), dp(6), dp(10), 0);
        page.addView(bar, barLp);
        FrameLayout body = new FrameLayout(c);
        body.addView(content, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        body.addView(resultScroll, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        page.addView(body, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        view = new FrameLayout(c);
        view.addView(page, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        view.addView(bubble.layer, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    /**
     * 검색 칸: 폰 터치 키보드와 바깥 키보드 둘 다로 친다. 포커스를 얻고 잃음을 {@link Listener#typing} 으로 알린다 (바깥 키보드의 키를 이 칸으로).
     * Esc 는 검색을 비우고, 키보드의 검색·Enter 는 첫 줄로 간다
     */
    private EditText searchField() {
        EditText e = new EditText(c);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        // 가로 화면에서 키보드가 화면을 덮는 전체 화면 입력으로 바뀌지 않게
        e.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        e.setTextSize(16);
        e.setTextColor(TileGrid.TEXT);
        e.setHintTextColor(TileGrid.SUB);
        Fonts.pocketop(e, false);
        e.setBackground(null);
        e.setPadding(dp(14), dp(ROW_PAD), dp(8), dp(ROW_PAD));
        e.setMinHeight(dp(ROW));
        e.setHint(Texts.get(R.string.settings_search_hint));
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setSaveEnabled(false);
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int at, int n, int after) { }
            @Override public void onTextChanged(CharSequence s, int at, int before, int n) { }
            @Override public void afterTextChanged(Editable s) { refresh(); }
        });
        // 칸에 포커스가 있고 창도 포커스를 쥔 동안(FieldFocus) 키보드를 이 칸에 돌려준다: 셸 길('다른 앱을 열어도 모니터로')과 앱 안의 키 갈래(listener → InputCapture) 둘 다.
        // ShellInput.typing(칸) 은 창 포커스만 봐서 쓰지 않는다: 이 칸은 폰 화면 창에 늘 있어 키보드를 늘 놓게 된다
        FieldFocus focus = new FieldFocus(on -> {
            if (on) ShellInput.of(c).typing(this, true);
            else ShellInput.of(c).typing(this, false);
            listener.typing(on);
        });
        e.setOnFocusChangeListener((v, has) -> {
            focus.view(has, v.hasWindowFocus());
            outline(has);
        });
        ViewTreeObserver.OnWindowFocusChangeListener window = focus::window;
        e.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { v.getViewTreeObserver().addOnWindowFocusChangeListener(window); }
            // 포커스를 쥔 채 화면이 내려가도 돌려준다 (폰 화면을 새로 세울 때)
            @Override public void onViewDetachedFromWindow(View v) {
                v.getViewTreeObserver().removeOnWindowFocusChangeListener(window);
                focus.gone();
            }
        });
        e.setOnKeyListener((v, code, ev) -> {
            if (code != KeyEvent.KEYCODE_ESCAPE) return false;
            if (ev.getAction() == KeyEvent.ACTION_UP) clearSearch();
            return true;   // 누름도 먹는다: 안드로이드가 Esc 를 뒤로로 바꾸지 않게
        });
        e.setOnEditorActionListener((v, action, ev) -> {
            boolean enter = ev == null ? action == EditorInfo.IME_ACTION_SEARCH : ev.getAction() == KeyEvent.ACTION_DOWN;
            if (enter && !hits.isEmpty()) go(hits.get(0));
            return true;
        });
        return e;
    }

    /**
     * 검색 칸에 포커스가 있으면 테두리를 강조색으로 그린다: 데스크톱에 치는 줄 알고 비밀번호를 칸에 치지 않게, 키가 어디로 가는지 보이게.
     *
     * @param focused 칸에 포커스가 있다
     */
    private void outline(boolean focused) {
        android.graphics.drawable.GradientDrawable bg = TileGrid.card(TileGrid.TILE, dp(8));
        if (focused) bg.setStroke(dp(2), TileGrid.ACCENT);
        bar.setBackground(bg);
    }

    /** 검색 칸의 글로 찾은 줄의 목록을 다시 그린다. 비었으면 묶음과 항목으로 돌아간다 */
    private void refresh() {
        String q = search.getText().toString();
        boolean on = !SettingsSearch.fold(q).isEmpty();
        clear.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
        content.setVisibility(on ? View.GONE : View.VISIBLE);
        resultScroll.setVisibility(on ? View.VISIBLE : View.GONE);
        List<SettingsSearch.Hit> found = on ? SettingsSearch.find(q, values) : List.of();
        if (found.equals(hits) && results.getChildCount() > 0) return;
        bubble.close();
        hits = found;
        results.removeAllViews();
        if (!on) return;
        if (found.isEmpty()) {
            TextView none = text(Texts.get(R.string.settings_search_none), 14, TileGrid.SUB, false);
            none.setPadding(dp(14), dp(10), dp(14), dp(10));
            results.addView(none);
            return;
        }
        for (SettingsSearch.Hit h : found) {
            LinearLayout row = column();
            row.addView(text(h.label(), 16, TileGrid.TEXT, true));
            row.addView(text(h.place(), 13, TileGrid.SUB, false));
            press(row, TileGrid.TILE, () -> go(h));
            slim(c, row);
            row.setPadding(dp(14), dp(ROW_PAD), dp(14), dp(ROW_PAD));
            LinearLayout.LayoutParams lp = gap();
            lp.topMargin = dp(ROW_GAP);
            results.addView(row, lp);
        }
        resultScroll.scrollTo(0, 0);
    }

    /** 찾은 줄로 간다: 검색을 비우고 그 묶음을 그 줄부터 펴서 잠깐 돋보이게 한다 */
    private void go(SettingsSearch.Hit h) {
        clearSearch();
        open(h.group(), h.id(), true);
    }

    /**
     * 검색을 비우고 칸의 포커스와 터치 키보드를 거둔다 (뒤로·Esc, 다른 페이지로 갈 때, 찾은 줄을 누를 때).
     *
     * @return 비울 것이 있었다 (글이 있었거나 칸에 포커스가 있었다). 아니면 거짓: 뒤로를 다른 데 쓴다
     */
    public boolean clearSearch() {
        boolean had = search.length() > 0 || search.hasFocus();
        if (search.length() > 0) search.setText("");
        releaseFocus();
        return had;
    }

    /**
     * 검색 칸의 포커스와 터치 키보드만 거둔다: 친 글은 남는다 (잡기 단축키로 데스크톱에 돌아갈 때, {@code InputCapture.Host#leaveField}).
     */
    public void releaseFocus() {
        if (!search.hasFocus()) return;
        InputMethodManager imm = c.getSystemService(InputMethodManager.class);
        if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
    }

    /**
     * 검색 중인가 (칸에 글이 있다).
     *
     * @return 찾은 줄의 목록이 보이면 참
     */
    public boolean searching() { return resultScroll.getVisibility() == View.VISIBLE; }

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
        bubble.close();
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
    public void open(Group g, String id) { open(g, id, false); }

    /**
     * 그 묶음을 그 줄부터 보이게 편다.
     *
     * @param g     펼 묶음
     * @param id    먼저 보일 줄의 id
     * @param flash 그 줄을 잠깐 돋보이게 한다 (검색에서 왔다)
     */
    private void open(Group g, String id, boolean flash) {
        open(g);
        listScroll.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (!listScroll.isShown()) return true;
                listScroll.getViewTreeObserver().removeOnPreDrawListener(this);
                View at = rows.find(id);
                if (at == null) return true;
                listScroll.scrollTo(0, Math.max(0, at.getTop() - dp(ROW_GAP)));
                if (flash) flash(at);
                return true;
            }
        });
    }

    /** 줄 위에 강조색을 옅게 덮었다가 걷는다: 줄의 바탕(누름 색)은 건드리지 않는다 */
    private void flash(View at) {
        at.setForeground(round(c, (TileGrid.ACCENT & 0x00FFFFFF) | 0x50000000));
        at.postDelayed(() -> at.setForeground(null), FLASH_MS);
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
            slim(c, t);
            LinearLayout.LayoutParams lp = gap();
            lp.topMargin = dp(ROW_GAP);
            tabs.addView(t, lp);
        }
        rows.show(SettingsPage.rows(group, v));
        String hint = Texts.get(R.string.settings_search_hint);   // 언어가 바뀌었을 수 있다
        if (!hint.contentEquals(search.getHint())) search.setHint(hint);
        clear.setContentDescription(Texts.get(R.string.settings_search_clear));
        if (searching()) refresh();   // 값이 바뀌면 보이는 줄도 바뀐다 (개발자 옵션 등)
    }

    /** 설정 줄의 목록 */
    static final class Rows {
        public final LinearLayout view;
        private final Context c;
        private final Typeface iconFace;
        private final Listener listener;
        private final InfoBubble bubble;
        private final List<Cell> cells = new ArrayList<>();
        List<Row> shown = List.of();

        Rows(Context c, Typeface iconFace, Listener listener, InfoBubble bubble) {
            this.c = c;
            this.iconFace = iconFace;
            this.listener = listener;
            this.bubble = bubble;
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
                bubble.close();   // 가리키던 ⓘ 가 없어진다
                view.removeAllViews();
                cells.clear();
                for (Row r : rows) {
                    Cell cell = new Cell(c, iconFace, listener, bubble, r);
                    cells.add(cell);
                    LinearLayout.LayoutParams lp = gap(c);
                    lp.topMargin = dp(c, ROW_GAP);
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
     * @return 묶음과 보이는 줄, 검색 중이면 친 글과 찾은 줄
     */
    @NotShown("디버그 인텐트의 답")
    public String describe() { return searching() ? "검색 \"" + search.getText() + "\" " + hits : group + " " + rows.shown; }

    /**
     * 떠 있는 ⓘ 말풍선을 닫는다 (뒤로·Esc, 다른 페이지로 갈 때).
     *
     * @return 떠 있던 것을 닫았다 (아니면 거짓: 뒤로를 다른 데 쓴다)
     */
    public boolean closeInfo() { return bubble.close(); }

    /**
     * 줄 하나: [이름, 값, 짧은 글 | 오른쪽에 단추, － ＋ 나 켬·끔이나 › 나 단추, ⓘ].
     * ⓘ 를 누르면 긴 설명이 ⓘ 를 가리키는 말풍선({@link InfoBubble})으로 뜬다: 줄의 높이는 바뀌지 않는다.
     * 높이는 글이 든 만큼에 위아래 {@link #ROW_PAD} 이고, 가장 작게는 {@link #ROW} (터치 과녁)
     */
    private static final class Cell {
        final LinearLayout root;
        private final Context c;
        private final Listener listener;
        private final InfoBubble bubble;
        private final TextView label, value, sub, side;
        /** ⓘ 단추, 줄 오른쪽의 단추 (없으면 null) */
        private TextView infoButton, extra;
        /** {@link Kind#TILE} 의 아이콘 (다른 줄이면 null) */
        private TextView icon;
        private Row row;

        Cell(Context c, Typeface iconFace, Listener listener, InfoBubble bubble, Row r) {
            // 줄 안 단추(－ 값 ＋, 켬·끔, 다시 페어링 같은 단추, 변경·목록 보기)는 모두 chip() 한 꼴이다
            this.c = c;
            this.listener = listener;
            this.bubble = bubble;
            root = new LinearLayout(c);
            label = text(c, "", 16, TileGrid.TEXT, true);
            value = text(c, "", 14, TileGrid.ACCENT, true);
            sub = text(c, "", 13, TileGrid.SUB, false);
            side = text(c, "", 15, TileGrid.SUB, true);
            root.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout texts = column(c);
            // 글 칸에만 위아래 여백: 오른쪽 단추(48dp)가 줄 높이에 여백을 더하지 않게
            texts.setPadding(0, dp(c, ROW_PAD), 0, dp(c, ROW_PAD));
            if (r.kind() == Kind.TILE) {
                icon = text(c, "", 34, TileGrid.ACCENT, false);
                icon.setTypeface(iconFace);
                texts.setGravity(Gravity.CENTER_HORIZONTAL);
                texts.addView(icon);
                root.setGravity(Gravity.CENTER);
            }
            texts.addView(label);
            if (r.kind() != Kind.STEP) texts.addView(value);   // 밀대의 값은 － ＋ 사이에 둔다
            texts.addView(sub);
            if (icon != null) root.addView(texts);
            else root.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            if (r.kind() == Kind.STEP) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMarginStart(dp(c, 10));
                root.addView(stepper(), lp);
            } else if (icon == null) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMarginStart(dp(c, 10));
                if (r.button() != null) {
                    extra = text(c, r.button().label(), CHIP_SP, TileGrid.TEXT, true);
                    chip(c, extra, () -> listener.press(row.button()));
                    root.addView(extra, lp);
                    lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    lp.setMarginStart(dp(c, 6));
                }
                if (r.kind() == Kind.SWITCH && r.tap() != null) {
                    // 줄의 누름은 다음 할 일이다: 켬·끔은 저만 받는다
                    chip(c, side, () -> listener.press(row.flip()));
                } else if (r.kind() == Kind.CHANGE || r.kind() == Kind.VIEW) {
                    // 모양만 단추다: 누름은 줄 전체가 받는다
                    chip(c, side, null);
                    side.setTextColor(TileGrid.TEXT);
                }
                root.addView(side, lp);
            }
            if (r.info() != null) {
                infoButton = text(c, "ⓘ", 19, TileGrid.SUB, false);
                infoButton.setGravity(Gravity.CENTER);
                // 떠 있을 때 다시 누르면 풍선의 바깥 누름이라 닫힌다: 여기 오는 것은 열 때뿐이다
                press(c, infoButton, TileGrid.TILE, () -> bubble.open(infoButton, row.info()));
                slim(c, infoButton);
                infoButton.setPadding(0, 0, 0, 0);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                root.addView(infoButton, lp);
            }
            if (r.kind() == Kind.NOTE) {
                // 칸을 그리지 않는다: 설정 항목처럼 보이면 누르려 한다
                label.setTextSize(14);
                label.setTextColor(TileGrid.SUB);
                label.setTypeface(Fonts.pocketop(false));
                root.setPadding(dp(c, 14), dp(c, 4), dp(c, 14), dp(c, 4));
            } else {
                if (r.kind() == Kind.STEP || r.kind() == Kind.INFO || r.kind() == Kind.PROBLEM) plain(c, root);
                else press(c, root, TileGrid.TILE, () -> listener.press(row));
                if (icon == null) {
                    slim(c, root);
                    // 위아래 여백은 글 칸이 갖는다. 오른쪽 끝은 단추·ⓘ 가 제 너비로 채운다
                    root.setPadding(dp(c, 14), 0, dp(c, infoButton != null || side.getBackground() != null || extra != null || r.kind() == Kind.STEP ? 4 : 14), 0);
                }
            }
            if (icon != null) { root.setMinimumWidth(dp(c, TILE)); root.setMinimumHeight(dp(c, TILE)); }
            if (r.kind() == Kind.PROBLEM) value.setTextColor(TileGrid.WARN);
            set(r);
        }

        /** [－ 값 ＋] 한 덩어리: 바탕 하나에 －·＋ 는 누를 때만 칸이 보인다 */
        private View stepper() {
            LinearLayout box = new LinearLayout(c);
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setMinimumHeight(dp(c, ROW));
            box.setBackground(chipShape(c, TileGrid.PRESSED));
            box.setPadding(0, 0, 0, 0);   // InsetDrawable 의 띄움이 여백으로 들어오지 않게 (덩어리가 48dp 를 넘는다)
            box.addView(stepKey("－", R.string.settings_less, -1));
            value.setTextSize(CHIP_SP);
            value.setGravity(Gravity.CENTER);
            box.addView(value);
            box.addView(stepKey("＋", R.string.settings_more, 1));
            return box;
        }

        private View stepKey(String sign, int name, int dir) {
            TextView b = text(c, sign, CHIP_SP, TileGrid.TEXT, true);
            chip(c, b, () -> listener.step(row, dir));
            // 바탕은 덩어리가 그린다: 누르는 동안만 칸을 보인다
            StateListDrawable bg = new StateListDrawable();
            bg.addState(new int[]{android.R.attr.state_pressed}, chipShape(c, TileGrid.SUB));
            int pad = b.getPaddingLeft();
            b.setBackground(bg);
            b.setPadding(pad, 0, pad, 0);
            b.setContentDescription(Texts.get(name));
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

        /** ⓘ 의 읽기용 이름 (말풍선 쪽은 "설명 닫기") */
        private void showInfo() {
            if (infoButton == null || row.info() == null) return;
            infoButton.setContentDescription(Texts.get(R.string.settings_info_show) + ": " + row.label());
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

    /**
     * 설정 줄 사이를 {@link #ROW_GAP} dp 띄우는 배치값 ({@link #slim} 줄과 같이 쓴다).
     *
     * @param c 그릴 화면의 Context
     * @return 배치값 (너비는 가득)
     */
    public static LinearLayout.LayoutParams slimGap(Context c) {
        LinearLayout.LayoutParams lp = gap(c);
        lp.topMargin = dp(c, ROW_GAP);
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

    /**
     * 설정 줄·묶음·줄 안 단추의 크기: {@link #press}·{@link #plain} 의 56dp 대신 {@link #ROW} 48dp, 위아래 여백 {@link #ROW_PAD}.
     * 폰 화면의 다른 페이지(소리, 게임 스트리밍의 PC·관리·화질 줄)도 설정과 같은 줄로 보이게 쓴다
     *
     * @param c 그릴 화면의 Context
     * @param v 줄이나 단추 (여백과 가장 작은 크기를 바꾼다)
     */
    public static void slim(Context c, View v) {
        v.setPadding(dp(c, 12), dp(c, ROW_PAD), dp(c, 12), dp(c, ROW_PAD));
        v.setMinimumHeight(dp(c, ROW));
        v.setMinimumWidth(dp(c, ROW));
    }

    /**
     * 설정 줄 안 단추의 한 가지 꼴을 입힌다: 보이는 칸 {@link #CHIP_H} dp·좌우 {@link #CHIP_PAD_X} dp·모서리 8dp·{@link #CHIP_SP} sp,
     * 누르는 영역은 {@link #ROW} 48dp (보이는 칸 둘레의 빈 곳까지). 포커스는 받지 않는다 (잡은 마우스가 풀리지 않게).
     * 폰 화면의 다른 페이지(소리)의 단추도 이 꼴을 쓴다
     *
     * @param c 그릴 화면의 Context
     * @param v 단추가 될 글 뷰
     * @param r 누르면 할 일. null 이면 모양만 단추다 (누름은 줄이 받는다)
     */
    public static void chip(Context c, TextView v, Runnable r) {
        v.setTextSize(CHIP_SP);
        v.setGravity(Gravity.CENTER);
        // 바탕을 먼저 입힌다: InsetDrawable 의 띄움이 여백으로 들어오므로 여백은 뒤에 다시 정한다
        if (r == null) v.setBackground(chipShape(c, TileGrid.PRESSED));
        else {
            StateListDrawable bg = new StateListDrawable();
            bg.addState(new int[]{android.R.attr.state_pressed}, chipShape(c, TileGrid.SUB));
            bg.addState(new int[0], chipShape(c, TileGrid.PRESSED));
            v.setBackground(bg);
            v.setOnClickListener(x -> r.run());
        }
        int side = dp(c, CHIP_INSET_X + CHIP_PAD_X);
        v.setPadding(side, 0, side, 0);
        v.setMinimumHeight(dp(c, ROW));
        v.setMinimumWidth(dp(c, ROW));
        v.setFocusable(false);
    }

    /** 단추의 보이는 칸: 48dp 영역 안에 위아래 (48-32)/2, 좌우 {@link #CHIP_INSET_X} 를 띄운 둥근 칸 */
    private static Drawable chipShape(Context c, int color) {
        int y = dp(c, (ROW - CHIP_H) / 2f), x = dp(c, CHIP_INSET_X);
        return new android.graphics.drawable.InsetDrawable(round(c, color), x, y, x, y);
    }

    private static Drawable round(Context c, int color) { return TileGrid.card(color, dp(c, 8)); }

    private int dp(float v) { return dp(c, v); }

    private static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }
}
