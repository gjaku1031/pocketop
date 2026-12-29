package io.github.gjaku1031.pocketop.screen.moonlight;

import android.app.AlertDialog;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.text.InputType;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.ReplacementSpan;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.screen.phone.PhoneScreen;
import io.github.gjaku1031.pocketop.screen.phone.PhoneScreenTiles;
import io.github.gjaku1031.pocketop.screen.settings.SettingsView;
import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.input.InputCapture;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.moonlight.StreamInput;
import io.github.gjaku1031.pocketop.moonlight.StreamMenu;
import io.github.gjaku1031.pocketop.moonlight.StreamPc;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Fonts;
import io.github.gjaku1031.pocketop.ui.Theme;
import io.github.gjaku1031.pocketop.ui.Columns;
import io.github.gjaku1031.pocketop.ui.TileGrid;
import io.github.gjaku1031.pocketop.ui.WrapRow;

import java.util.ArrayList;
import java.util.List;

/**
 * 폰 화면의 문라이트 페이지 (ADR-0016 "문라이트 페이지는 폰 화면"): 페어링한 PC 고르기 · 붙기 · 끊기, 페어링 중이면 PC 에 넣을 PIN 을 크게,
 * 그 아래 PC 추가와 고른 PC 의 관리·화질. 페어링한 PC 가 없으면 PC 에 Apollo 를 까는 것부터의 안내 ({@link #guide}). 관리와 화질은 명령줄과 같은 명령을 부르고 ({@link Commander}, ADR-0035) 무엇을 보이는지는
 * {@link StreamMenu} 가 정한다. 페어링은 누가 시작했든 ({@link MoonlightStream#pair}) 이 페이지에 PIN 이 뜬다 ({@link MoonlightStream#pairingPin}).
 * 연결 순서는 그대로 {@link MoonlightStream} 이 정한다.
 * <p>
 * 배치 (가로 폰 기준, {@link Columns}): 왼쪽 쪽에 지금 상태와 작은 단추 띠(붙기·끊기·마우스·키보드 잡기), PIN, PC 줄 목록
 * (이름 / 상태 · 주소 | '선택'·'연결'), PC 추가. 오른쪽 쪽에 화질 (짧은 값 하나씩이라 두 칸, 넓으면 셋), 그 아래 고른 PC 의 관리 (드물게 쓴다).
 * 두 쪽일 때는 페이지 전체가 굴러가지 않는다: 왼쪽의 상태 띠·PIN 은 서 있고 PC 목록만 넘치면 굴러가며, 오른쪽은 화면 높이에 맞춰
 * 서 있다 (줄을 한 줄 꼴로 줄여 맞추고, 그래도 넘치는 큰 글자에서만 오른쪽이 굴러간다, {@link #arrange}).
 * 좁은 화면(세로·작은 창)에서는 한 쪽으로 접혀 왼쪽 것이 먼저 오고 페이지 전체가 굴러간다. 줄과 단추는 설정 화면과 같은 꼴이다
 * ({@link SettingsView#slim}·{@link SettingsView#chip}: 48dp, 글 16·14·13sp): 공식 Moonlight 의 큰 정사각 PC 카드와 한 줄을 통째로 쓰던 화질 줄은
 * 가로 폰에서 너무 크고 하나뿐일 때 휑해 걷었다 (사용자 12-20). 안내·PIN·창의 글씨는 16dp 이상, 글·바탕 대비는 4.5:1 이상으로 맞췄다.
 */
public final class MoonlightPage {
    /**
     * 페이지의 두 쪽 (왼쪽 상태·PC, 오른쪽 화질·고른 PC 관리) 한 쪽의 가장 작은 너비와 두 쪽 사이 (dp). 가로 폰의 왼쪽 칸(≈ 570dp)이면 두 쪽,
     * 세로·작은 창이면 한 쪽으로 접혀 위에서 아래로 (왼쪽 것이 먼저)
     */
    static final int PANE_MIN = 260, PANE_GAP = 16;
    /** 화질·관리 칸 하나의 가장 작은 너비 (dp): 쪽 하나(≈ 280dp)에 두 칸, 넓으면 셋 */
    static final int CELL_MIN = 130, CELL_MAX_COLUMNS = 3;
    /**
     * 안내·PIN·창의 글씨 크기 (dp, 글꼴 배율이 1 보다 크면 sp 대로 더 크게: {@link #size}). 그 가운데 가장 작은 글씨가 {@link #T_SMALL} 이다
     * (16dp 이상). 줄의 글씨는 설정 줄과 같다 ({@link #row})
     */
    static final float T_SMALL = 16, T_BODY = 18, T_NAME = 20, T_PIN = 64;

    /** PC 의 브라우저에서 열 주소: Apollo 의 README 가 권하는 받는 곳 (2026-12-13 확인) */
    static final String APOLLO_URL = "https://github.com/ClassicOldSong/Apollo/releases";

    /** 처음 쓰는 사람의 안내 한 단계. url 은 글로 보이고 복사할 주소, addPc 면 'PC 추가' 단추가 붙는다 */
    record Step(String title, String text, String url, boolean addPc) { }

    /** 상태 띠의 단추. 보일 것은 {@link #actions} 가 정한다 */
    enum Action { SHOW_ON_MONITOR, CONNECT, DISCONNECT }

    private final PocketopActivity act;
    private final Session session;
    /** 페이지 (두 쪽·한 쪽 배치는 {@link #arrange} 가 그 너비로 갈아 끼운다) */
    public final FrameLayout view;
    /** 왼쪽 위의 서 있는 것 (상태 띠·PIN·'PC' 제목), 왼쪽의 PC 목록과 안내, 오른쪽 (화질·고른 PC 관리) */
    private final LinearLayout top, list, right;
    /** 페이지 전체를 굴리는 칸 (한 쪽일 때) */
    private final ScrollView whole;
    private final Panes panes;
    /** 지금 두 쪽 배치인가 (null 이면 아직 놓지 않음) */
    private Boolean twoPanes;
    /** 스트림 상태가 바뀔 때 다시 그릴지 가르는 기억 (상태 + 글 + PIN + PC 수 + 고른 PC + 모니터 앱 + 화질 + 잡기) */
    private String shown;
    /** 마지막으로 그린 PIN. 새로 뜨면 맨 위로 올린다 */
    private String shownPin;

    /** 명령 코어를 부른다. 실패는 머리줄에 뜬다 */
    public interface Commander {
        /**
         * 명령을 부른다 (메인 스레드에서 불린다).
         *
         * @param call 부를 명령과 인자
         */
        void run(StreamMenu.Call call);
    }

    private final Commander commander;

    /**
     * 폰 화면의 문라이트 페이지를 만든다. 줄은 {@link #shown} 에서 채운다.
     *
     * @param act       폰 화면의 Activity
     * @param session   지금 세션 (문라이트 스트림)
     * @param commander 명령을 부르는 것
     */
    public MoonlightPage(PocketopActivity act, Session session, Commander commander) {
        this.act = act;
        this.session = session;
        this.commander = commander;
        top = SettingsView.column(act);
        list = SettingsView.column(act);
        right = SettingsView.column(act);
        whole = scroller();
        view = new FrameLayout(act);
        LinearLayout row = new LinearLayout(act), col = SettingsView.column(act);
        row.setPadding(SIDE_PX, dp(4), SIDE_PX, dp(8));
        col.setPadding(SIDE_PX, dp(4), SIDE_PX, dp(20));
        panes = new Panes(view, row, SettingsView.column(act), scroller(), scroller(), whole, col, dp(PANE_GAP));
        // 너비가 두 쪽·한 쪽의 경계를 넘으면 배치를 갈아 끼운다 (잴 때 하면 안 되므로 다음 차례에)
        view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol) v.post(() -> arrange(v.getWidth()));
        });
        arrange(0);
    }

    /**
     * 굴리는 칸. 막대는 내용 바깥(오른쪽 여백)에 그리고 내용이 정말 넘칠 때만 켠다: 안 넘치는데 늘 보이던 막대가
     * 줄 끝의 › 와 '다음 연결부터' 를 가렸다 (rc5)
     */
    private ScrollView scroller() {
        ScrollView sv = new ScrollView(act);
        sv.setFocusable(false);
        sv.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        sv.setScrollbarFadingEnabled(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setPaddingRelative(0, 0, dp(6), 0);   // 막대의 자리: 내용과 겹치지 않게
        sv.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            View child = sv.getChildCount() == 0 ? null : sv.getChildAt(0);
            boolean over = child != null && child.getHeight() > sv.getHeight() - sv.getPaddingTop() - sv.getPaddingBottom();
            if (over != sv.isVerticalScrollBarEnabled()) sv.setVerticalScrollBarEnabled(over);
        });
        return sv;
    }

    /** 오른쪽 쪽의 줄 하나 (dp): 설정 줄과 같은 48dp ({@link SettingsView#slim}), 칸 사이·줄 사이 {@link SettingsView#ROW_GAP} */
    static final float ROW_DP = 48;
    /** 두 쪽일 때 묶음 사이 (dp) */
    static final int SECTION_GAP_TWO = 8;

    /**
     * 두 쪽 배치에서 오른쪽 쪽의 높이 (dp): [화질 제목, 화질 칸들, (고른 PC: 이름·주소 한 줄, 관리 단추 칸들)].
     * 줄 높이는 모두 48dp 이고 칸은 두 줄로 놓인다 ({@link #cells}). 안드로이드 클래스를 쓰지 않는다: 단위 시험이 S24U 가로 높이에 드는지 본다
     *
     * @param titleDp  묶음 제목 한 줄의 높이 (dp, 글자 크기를 따른다)
     * @param quality  화질 칸 수
     * @param manage   관리 단추 칸 수 (고른 PC 가 없으면 0: 이름·주소 줄도 없다)
     * @param columns  한 줄의 칸 수
     * @return 높이 (dp)
     */
    static float rightHeight(float titleDp, int quality, int manage, int columns) {
        float gap = SettingsView.ROW_GAP;
        float h = titleDp + 6 + lines(quality, columns) * (ROW_DP + gap) - gap;
        if (manage > 0) h += SECTION_GAP_TWO + ROW_DP + gap + lines(manage, columns) * (ROW_DP + gap) - gap;
        return h;
    }

    private static int lines(int cells, int columns) { return (cells + columns - 1) / columns; }

    /**
     * 두 쪽으로 놓을 너비인가: 쪽 하나가 {@link #PANE_MIN} 보다 좁아지지 않으면 (안드로이드 클래스를 쓰지 않는다: 단위 시험)
     *
     * @param widthPx 페이지 너비 (px, 0 이면 아직 모름: 한 쪽)
     * @param density 화면 밀도 (dp → px)
     * @return 두 쪽
     */
    static boolean twoPanes(int widthPx, float density) {
        int min = Math.round(PANE_MIN * density), gap = Math.round(PANE_GAP * density);
        return widthPx > 0 && widthPx - 2 * SIDE_PX >= 2 * min + gap;
    }

    /** 페이지 가로 여백 (px): 머리줄(‹ 문라이트)과 줄을 맞춘다 */
    private static final int SIDE_PX = 28;

    /** 그 너비에 맞는 배치로 세 부분(위·목록·오른쪽)을 옮겨 단다. 배치가 같으면 아무것도 안 한다 */
    private void arrange(int width) {
        boolean two = twoPanes(width, act.getResources().getDisplayMetrics().density);
        if (twoPanes != null && twoPanes == two) return;
        twoPanes = two;
        if (two) panes.two(top, list, right); else panes.one(top, list, right, wide(dp(12)));
        if (shown != null) rebuild();   // 줄의 꼴(두 쪽은 한 줄 꼴)이 배치를 따른다
    }

    /**
     * 두 배치의 칸. 칸은 한 번만 만들어 서로 붙여 두고, 배치가 바뀌면 내용(위·목록·오른쪽)만 옮긴다. 배치마다 바깥 칸을 새로 만들면
     * 다시 쓰는 굴리는 칸이 버린 칸에 붙은 채 남아, 두 쪽으로 돌아올 때 "already has a parent" 로 앱이 죽었다
     */
    static final class Panes {
        private final FrameLayout view;
        private final LinearLayout row, left, col;
        private final ScrollView listScroll, rightScroll, whole;

        /**
         * 칸들을 서로 붙인다. 페이지에는 아직 아무것도 놓지 않는다.
         *
         * @param view        페이지
         * @param row         두 쪽을 나란히 놓는 칸
         * @param left        왼쪽 쪽 (위는 서 있고 아래의 목록만 굴러간다)
         * @param listScroll  왼쪽의 목록을 굴리는 칸
         * @param rightScroll 오른쪽을 굴리는 칸 (넘칠 때만 굴러간다)
         * @param whole       한 쪽일 때 페이지 전체를 굴리는 칸
         * @param col         한 쪽일 때 셋을 위에서 아래로 놓는 칸
         * @param gap         두 쪽 사이 (px)
         */
        Panes(FrameLayout view, LinearLayout row, LinearLayout left, ScrollView listScroll, ScrollView rightScroll, ScrollView whole, LinearLayout col, int gap) {
            this.view = view;
            this.row = row;
            this.left = left;
            this.listScroll = listScroll;
            this.rightScroll = rightScroll;
            this.whole = whole;
            this.col = col;
            left.addView(listScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            row.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            rp.setMarginStart(gap);
            row.addView(rightScroll, rp);
            whole.addView(col);
        }

        /** 두 쪽: 왼쪽에 위와 목록, 오른쪽에 나머지 */
        void two(View top, View list, View right) {
            empty(top);
            left.addView(top, 0);
            listScroll.addView(list);
            rightScroll.addView(right);
            show(row);
        }

        /** 한 쪽: 위에서 아래로. rightAt 은 맨 아래 것의 자리 */
        void one(View top, View list, View right, LinearLayout.LayoutParams rightAt) {
            empty(top);
            col.addView(top);
            col.addView(list);
            col.addView(right, rightAt);
            show(whole);
        }

        /** 내용만 뗀다. 칸끼리는 붙은 채로 둔다 */
        private void empty(View top) {
            left.removeView(top);
            listScroll.removeAllViews();
            rightScroll.removeAllViews();
            col.removeAllViews();
        }

        private void show(View layout) {
            view.removeAllViews();
            view.addView(layout, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
    }

    private MoonlightStream stream() { return session.moonlight(); }

    /** 페이지가 보였다: 줄을 지금 값으로 다시 만든다. */
    public void shown() { rebuild(); }

    /** 스트림 상태나 잡기가 바뀜 (폰 화면이 다시 그릴 때 부른다). 바뀐 것이 있을 때만 다시 그린다 */
    public void refresh() { if (!key().equals(shown)) rebuild(); }

    private String key() {
        MoonlightStream s = stream();
        return s.state() + "|" + s.message() + "|" + s.pairingPin() + "|" + s.pcs().size() + "|" + (s.selected() == null ? "" : s.selected().uuid)
                + "|" + session.monitorApp() + "|" + (s.selected() == null ? "" : endpoint(s.selected())) + "|" + StreamMenu.rows(s::setting) + "|" + describe();
    }

    /**
     * 잡기 단추가 보이는 값: 다시 그릴지 가르고, 디버그 {@code gui page} 의 답이다
     *
     * @return 한 줄
     */
    public String describe() { return "mouse=" + act.capture.mouse() + " keyboard=" + act.capture.keyboard(); }

    void rebuild() {
        shown = key();
        top.removeAllViews();
        list.removeAllViews();
        right.removeAllViews();
        // 두 쪽: 오른쪽이 화면 높이에 들어가게 사이를 좁히고, 화질 줄은 글을 한 단계 작게 해 48dp 에 들게, 주소는 한 줄 꼴(이름 … 값)로
        boolean two = Boolean.TRUE.equals(twoPanes);
        int sectionGap = dp(two ? SECTION_GAP_TWO : 14);
        MoonlightStream s = stream();
        StreamPc sel = s.selected();

        // ----- 왼쪽: 지금 상태와 붙기·끊기, PIN, PC 고르기 (자주 쓰는 것) -----
        top.addView(statusBand(s, sel), wide(0));
        String pin = s.pairingPin();
        if (pin != null) top.addView(pinCard(pin, s.message()), wide(dp(10)));
        // 'PC 추가' 는 안내의 셋째 단계나 PC 목록 아래라 거기서 누르면 맨 위의 PIN 이 화면 밖이다 (두 쪽이면 PIN 은 늘 서 있다)
        if (pin != null && !pin.equals(shownPin)) whole.scrollTo(0, 0);
        shownPin = pin;
        top.addView(section(Texts.get(R.string.page_pcs), null), wide(sectionGap));
        List<View> pcs = new ArrayList<>();
        for (StreamPc p : s.pcs()) pcs.add(pcRow(s, p, sel != null && sel.uuid.equals(p.uuid)));
        List<Step> guide = guide(!s.pcs().isEmpty());
        if (guide.isEmpty()) pcs.add(row(Texts.get(R.string.page_add_pc), null, false, this::addPc));
        for (int i = 0; i < pcs.size(); i++) list.addView(pcs.get(i), wide(dp(i == 0 ? 6 : SettingsView.ROW_GAP)));
        for (int i = 0; i < guide.size(); i++) list.addView(stepCard(i + 1, guide.get(i)), wide(dp(10)));

        // ----- 오른쪽: 화질 (짧은 값 하나씩이라 두 칸), 고른 PC 의 관리 (드물게 쓴다: 맨 뒤) -----
        right.addView(section(Texts.get(R.string.page_quality), Texts.get(R.string.page_quality_next)), wide(0));
        Columns quality = cells();
        for (StreamMenu.Row r : StreamMenu.rows(s::setting)) quality.addView(two ? compact(row(r.label(), r.value(), true, () -> pickQuality(r.key()))) : row(r.label(), r.value(), true, () -> pickQuality(r.key())));
        right.addView(quality, wide(dp(6)));
        if (sel != null) {
            Columns manage = cells();
            // 두 쪽: 제목 줄 대신 이름·주소 한 줄 [PC 이름 … 주소 ›] 로 (오른쪽이 굴리지 않고 들게, rightHeight). 한 쪽은 제목 + 주소 줄
            if (two) manage.addWide(inline(sel.name, endpoint(sel), () -> addresses(sel)));
            else {
                right.addView(section(sel.name, null), wide(sectionGap));
                manage.addWide(row(Texts.get(R.string.page_pc_address), endpoint(sel), true, () -> addresses(sel)));   // 주소는 길다
            }
            manage.addView(row(Texts.get(R.string.page_pc_pair_again), null, false, () -> commander.run(StreamMenu.pairAgain(sel))));
            manage.addView(row(Texts.get(R.string.moon_cmd_quit_title), null, false, () -> confirm(Texts.get(R.string.moon_cmd_quit_title), Texts.get(R.string.page_quit_ask, sel.name),
                    Texts.get(R.string.page_quit_yes), StreamMenu.quitSession())));
            View remove = row(Texts.get(R.string.page_pc_remove), null, false, () -> confirm(Texts.get(R.string.page_pc_remove), Texts.get(R.string.page_remove_ask, sel.name),
                    Texts.get(R.string.page_remove_yes), StreamMenu.remove(sel)));
            // 지우기는 위험하다: 홀로 마지막 줄에, 이름은 빨강으로 (누르면 묻는 창도 그대로)
            ((TextView) ((LinearLayout) ((LinearLayout) remove).getChildAt(0)).getChildAt(0)).setTextColor(TileGrid.BAD);
            manage.addView(remove);
            right.addView(manage, wide(two ? sectionGap : dp(6)));
        }
    }

    /** 짧은 줄들을 {@link #CELL_MIN} 칸으로 가르는 판: 설정 줄 사이와 같은 틈 */
    private Columns cells() {
        int gap = dp(SettingsView.ROW_GAP);
        return new Columns(act).setMinColumn(dp(CELL_MIN)).setMaxColumns(CELL_MAX_COLUMNS).setGap(gap * 2, gap);
    }

    // ================= 처음 쓰는 사람의 안내 =================
    /** 페어링한 PC 가 없을 때 차례대로 보일 것. 하나라도 있으면 비어 있다. 앱은 안내만 하고 PC 에 무엇을 깔지 않는다 */
    static List<Step> guide(boolean hasPc) {
        if (hasPc) return List.of();
        return List.of(
                new Step(Texts.get(R.string.page_guide_install), Texts.get(R.string.page_guide_install_text), APOLLO_URL, false),
                new Step(Texts.get(R.string.page_guide_setup), Texts.get(R.string.page_guide_setup_text), null, false),
                new Step(Texts.get(R.string.page_guide_add), Texts.get(R.string.page_guide_add_text), null, true),
                new Step(Texts.get(R.string.page_guide_trouble), Texts.get(R.string.page_guide_trouble_text), null, false));
    }

    private View stepCard(int number, Step step) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(14), dp(18), dp(16));
        c.setBackground(round(TileGrid.TILE, 0));
        TextView title = para(number + ". " + step.title(), T_BODY, TileGrid.TEXT);
        Fonts.pocketop(title, true);
        c.addView(title);
        c.addView(para(step.text(), T_SMALL, TileGrid.NOTE), wide(dp(6)));
        if (step.url() != null) c.addView(para(step.url(), T_SMALL, TileGrid.ON), wide(dp(8)));
        WrapRow buttons = new WrapRow(act);
        buttons.setGap(dp(6));
        if (step.url() != null) buttons.addView(button(Texts.get(R.string.page_copy_address), false, () -> {
            act.copy(step.url());
            act.toast(PhoneHeadline.Toast.INFO, Texts.get(R.string.page_address_copied));
        }));
        if (step.addPc()) buttons.addView(button(Texts.get(R.string.page_add_pc), true, this::addPc));
        if (buttons.getChildCount() > 0) c.addView(buttons, wide(dp(4)));
        return c;
    }

    // ================= PC 추가·관리, 화질 =================
    private void addPc() {
        type(Texts.get(R.string.page_add_pc), Texts.get(R.string.page_add_pc_text), Texts.get(R.string.page_address_hint), Texts.get(R.string.page_pair),
                StreamMenu::address, v -> commander.run(StreamMenu.pair(v)));
    }

    private void addresses(StreamPc pc) {
        java.util.Map<String, Runnable> what = new java.util.LinkedHashMap<>();
        what.put(Texts.get(R.string.page_address_add), () -> type(Texts.get(R.string.page_address_add), Texts.get(R.string.page_address_add_text), Texts.get(R.string.page_address_hint),
                Texts.get(R.string.page_ok), StreamMenu::address, v -> commander.run(StreamMenu.address(true, v))));
        for (String a : pc.alt) what.put(Texts.get(R.string.page_address_remove, a), () -> commander.run(StreamMenu.address(false, a)));
        choose(Texts.get(R.string.page_pc_address), what);
    }

    private void pickQuality(String key) {
        String stored = stream().setting(key);
        java.util.Map<String, Runnable> what = new java.util.LinkedHashMap<>();
        for (StreamMenu.Option o : StreamMenu.options(key, stored)) what.put((o.on() ? "● " : "○ ") + o.label(), () -> commander.run(StreamMenu.set(key, o.value())));
        String hint = StreamMenu.hint(key);
        if (hint != null) what.put(Texts.get(R.string.page_type), () -> type(StreamMenu.title(key), null, hint, Texts.get(R.string.page_ok), t -> StreamMenu.typed(key, t), v -> commander.run(StreamMenu.set(key, v))));
        choose(StreamMenu.title(key), what);
    }

    /**
     * 누르면 무엇을 하거나 창을 여는 줄: 설정 줄과 같은 꼴 ({@link SettingsView#slim}: 48dp, 이름 16sp, 값 14sp).
     *
     * @param label 이름
     * @param value 이름 아래의 지금 값 (없으면 null)
     * @param opens 누르면 고르는 창이 뜬다: 오른쪽에 › (설정의 고르기 줄과 같다)
     * @param r     누르면 할 일
     */
    private View row(String label, String value, boolean opens, Runnable r) {
        LinearLayout l = new LinearLayout(act);
        l.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = SettingsView.column(act);
        texts.setPadding(0, dp(SettingsView.ROW_PAD), 0, dp(SettingsView.ROW_PAD));
        texts.addView(SettingsView.text(act, label, 16, TileGrid.TEXT, true));
        if (value != null) texts.addView(SettingsView.text(act, value, 14, TileGrid.ACCENT, true));
        l.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (opens) l.addView(SettingsView.text(act, "›", 15, TileGrid.SUB, true));
        SettingsView.press(act, l, TileGrid.TILE, () -> { r.run(); act.recapture(); });
        SettingsView.slim(act, l);
        l.setPadding(dp(14), 0, dp(14), 0);   // 위아래 여백은 글 칸이 갖는다 (설정 줄과 같다)
        return l;
    }

    /**
     * 두 줄 꼴 {@link #row} 를 48dp 터치 과녁 안에 들게 한다: 이름 15sp·값 13sp, 글 칸 위아래 4dp (두 쪽 배치의 화질 줄, 52 → 48dp)
     */
    private View compact(View row) {
        LinearLayout texts = (LinearLayout) ((LinearLayout) row).getChildAt(0);
        texts.setPadding(0, dp(4), 0, dp(4));
        ((TextView) texts.getChildAt(0)).setTextSize(15);
        if (texts.getChildCount() > 1) ((TextView) texts.getChildAt(1)).setTextSize(13);
        return row;
    }

    /**
     * 한 줄 꼴의 고르기 줄 [이름 … 값 ›]: 두 쪽 배치에서 오른쪽이 화면 높이에 들어가게 (두 줄 꼴 {@link #row} 보다 낮다, 48dp).
     * 값이 길면 뒤를 줄임표로 자른다
     */
    private View inline(String label, String value, Runnable r) {
        LinearLayout l = new LinearLayout(act);
        l.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = SettingsView.text(act, label, 16, TileGrid.TEXT, true);
        name.setSingleLine(true);
        l.addView(name);
        TextView v = SettingsView.text(act, value, 14, TileGrid.ACCENT, true);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setGravity(Gravity.END);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        vp.setMarginStart(dp(8));
        l.addView(v, vp);
        TextView more = SettingsView.text(act, "›", 15, TileGrid.SUB, true);
        more.setPadding(dp(6), 0, 0, 0);
        l.addView(more);
        SettingsView.press(act, l, TileGrid.TILE, () -> { r.run(); act.recapture(); });
        SettingsView.slim(act, l);
        l.setPadding(dp(14), 0, dp(10), 0);
        return l;
    }

    /** 페어링 중: PC 에 넣을 PIN 을 크게, 그 아래 어디에 넣는지 (스트림의 글) */
    private View pinCard(String pin, String where) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPadding(dp(18), dp(14), dp(18), dp(16));
        c.setBackground(round(TileGrid.TILE, TileGrid.CAUTION));
        c.addView(text(Texts.get(R.string.page_pin), T_NAME, TileGrid.TEXT, true));
        TextView big = text(pin, T_PIN, TileGrid.ON, true);
        big.setGravity(Gravity.CENTER);
        big.setLetterSpacing(0.2f);
        c.addView(big, wide(dp(6)));
        if (!where.isEmpty()) {
            TextView w = para(where, T_SMALL, TileGrid.NOTE);
            w.setGravity(Gravity.CENTER);
            c.addView(w, wide(dp(4)));
        }
        return c;
    }

    // ================= 상태 띠 =================
    /**
     * 지금 상태 한 줄 + 글 + 작은 단추 (설정 줄 안 단추와 같은 꼴: {@link SettingsView#chip}). 단추는 공식 앱에 없는 Pocketop 의 동작이라
     * 늘 보이는 자리(왼쪽 맨 위)에 둔다
     */
    private View statusBand(MoonlightStream s, StreamPc sel) {
        LinearLayout band = new LinearLayout(act);
        band.setOrientation(LinearLayout.VERTICAL);
        band.setPadding(dp(14), dp(SettingsView.ROW_PAD + 2), dp(10), dp(2));
        band.setBackground(round(TileGrid.TILE, 0));
        MoonlightStream.State st = s.state();
        String pcName = st == MoonlightStream.State.STREAMING ? s.label() : sel == null ? null : sel.name;
        band.addView(SettingsView.text(act, "● " + stateTitle(st, sel != null) + (pcName == null ? "" : " · " + pcName), 16, stateColor(st), true));
        // 페어링 중의 글(어디에 PIN 을 넣는지)은 아래 PIN 칸에 있다
        String msg = s.pairingPin() != null ? null : s.message().isEmpty() ? idleHint(st, sel != null, session.monitorApp()) : s.message();
        if (msg != null) band.addView(SettingsView.text(act, msg, 13, TileGrid.SUB, false));
        WrapRow row = new WrapRow(act);
        for (Action a : actions(st, session.monitorApp(), sel != null)) {
            switch (a) {
                case SHOW_ON_MONITOR: row.addView(button(Texts.get(R.string.page_show), true, this::showOnMonitor)); break;
                case CONNECT: row.addView(button(Texts.get(R.string.page_connect), true, this::showOnMonitor)); break;
                case DISCONNECT: row.addView(button(Texts.get(R.string.page_disconnect), false, s::disconnect)); break;
            }
        }
        // 잡기가 꺼지면 되돌릴 길이 단축키뿐이라 이 페이지에도 둔다
        row.addView(toggle(PhoneScreenTiles.I_MOUSE, Texts.get(R.string.pocketop_mouse), act.capture.mouse(), () -> act.capture.toggleMouse(InputCapture.Cause.TILE)));
        row.addView(toggle(PhoneScreenTiles.I_KEYBOARD, Texts.get(R.string.pocketop_keyboard), act.capture.keyboard(), () -> act.capture.toggleKeyboard(InputCapture.Cause.TILE)));
        // 단추의 보이는 칸은 48dp 과녁 안에 좌우 4dp 를 띄운다: 단추 사이를 따로 띄우지 않는다
        LinearLayout.LayoutParams lp = wide(dp(2));
        lp.setMarginStart(-dp(4));
        band.addView(row, lp);
        return band;
    }

    /** 상태 이름 (영문 enum 대신) */
    static String stateTitle(MoonlightStream.State st, boolean hasPc) {
        switch (st) {
            case PAIRING: return Texts.get(R.string.page_pairing);
            case CONNECTING: return Texts.get(R.string.page_connecting);
            case STREAMING: return Texts.get(R.string.page_connected);
            default: return hasPc ? Texts.get(R.string.page_not_connected) : Texts.get(R.string.page_none);
        }
    }

    private static int stateColor(MoonlightStream.State st) {
        switch (st) {
            case STREAMING: return TileGrid.ON;
            case PAIRING: case CONNECTING: return TileGrid.CAUTION;
            default: return TileGrid.TEXT;
        }
    }

    /** 스트림이 아무 글도 없을 때 무엇을 누르면 되는지 (없으면 null) */
    static String idleHint(MoonlightStream.State st, boolean hasPc, MonitorApp app) {
        if (st != MoonlightStream.State.IDLE) return null;
        if (!hasPc) return Texts.get(R.string.page_hint_pair);
        return app == MonitorApp.MOONLIGHT ? Texts.get(R.string.page_hint_connect) : Texts.get(R.string.page_hint_show);
    }

    /**
     * 상태 띠에 보일 단추 (순서대로). '연결' 과 '모니터에 띄우기' 는 같은 동작이다 (모니터 앱을 문라이트로: 아니면 바꾸고, 이미면 다시 붙는다).
     * 모니터가 이미 문라이트이고 연결 중·영상 오는 중이면 누를 일이 없어 숨긴다. 'PC 세션 끝내기' 는 아래 고른 PC 의 줄에 있다
     */
    static List<Action> actions(MoonlightStream.State st, MonitorApp app, boolean hasPc) {
        List<Action> a = new ArrayList<>();
        if (app != MonitorApp.MOONLIGHT) a.add(Action.SHOW_ON_MONITOR);
        else if (st == MoonlightStream.State.IDLE && hasPc) a.add(Action.CONNECT);
        if (st != MoonlightStream.State.IDLE) a.add(Action.DISCONNECT);
        return a;
    }

    private void showOnMonitor() { act.openApp(MonitorApp.MOONLIGHT); }

    // ================= PC 줄 =================
    /** PC 줄의 상태 글의 색 (뷰 밖에서 시험하려고 색 대신 이름) */
    enum Tone { ON, CAUTION }

    /**
     * PC 줄 하나가 보일 것: 이름 아래의 상태 글과 오른쪽 단추의 글. 누르면 하는 일은 단추 글과 같다 ({@link #pcRow}).
     *
     * @param state  이름 아래의 상태 (없으면 null: 고르지 않은 PC 는 주소만)
     * @param tone   상태 글의 색
     * @param action 오른쪽 단추의 글 (없으면 null: 이미 붙었거나 붙는 중이라 누를 일이 없다)
     */
    record PcLook(String state, Tone tone, String action) { }

    /**
     * PC 줄이 보일 것. 고르지 않은 PC 는 '고르기', 고른 PC 는 연결이 없을 때 '연결' (공식 앱의 PC 누르기 = 시작).
     * 끊기는 위 상태 띠의 단추다
     *
     * @param st 스트림 상태
     * @param on 고른 PC 인지
     * @return 상태 글과 단추 글
     */
    static PcLook pcLook(MoonlightStream.State st, boolean on) {
        if (!on) return new PcLook(null, Tone.ON, Texts.get(R.string.page_pc_select));
        switch (st) {
            case STREAMING: return new PcLook(Texts.get(R.string.page_connected), Tone.ON, null);
            case CONNECTING: return new PcLook(Texts.get(R.string.page_pc_connecting), Tone.CAUTION, null);
            case IDLE: return new PcLook(Texts.get(R.string.page_pc_selected), Tone.ON, Texts.get(R.string.page_connect));
            default: return new PcLook(Texts.get(R.string.page_pc_selected), Tone.ON, null);
        }
    }

    /**
     * PC 줄: [이름 / 상태 · 주소 | 단추]. 설정 줄과 같은 꼴이고, 고른 PC 는 설정의 고른 묶음처럼 한 단 밝은 바탕에 초록 이름이다.
     * 단추는 모양만이고 누름은 줄 전체가 받는다 (설정의 '변경' 줄과 같다)
     */
    private View pcRow(MoonlightStream s, StreamPc p, boolean on) {
        MoonlightStream.State st = s.state();
        PcLook look = pcLook(st, on);
        LinearLayout l = new LinearLayout(act);
        l.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = SettingsView.column(act);
        texts.setPadding(0, dp(SettingsView.ROW_PAD), 0, dp(SettingsView.ROW_PAD));
        texts.addView(SettingsView.text(act, p.name, 16, on ? TileGrid.ON : TileGrid.TEXT, true));
        String where = endpoint(p);
        SpannableStringBuilder sub = new SpannableStringBuilder();
        if (look.state() != null) {
            sub.append(look.state(), new ForegroundColorSpan(look.tone() == Tone.CAUTION ? TileGrid.CAUTION : TileGrid.ON), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (!where.isEmpty()) sub.append(" · ");
        }
        sub.append(where);
        if (sub.length() > 0) {
            TextView t = SettingsView.text(act, "", 13, TileGrid.SUB, false);
            t.setText(sub);
            texts.addView(t);
        }
        l.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (look.action() != null) {
            TextView side = SettingsView.text(act, look.action(), 15, on ? TileGrid.ON : TileGrid.TEXT, true);
            SettingsView.chip(act, side, null);   // 모양만 단추: 누름은 줄이 받는다
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(dp(6));
            l.addView(side, lp);
        }
        // 고른 PC 를 누르면 연결. 이미 붙었거나 붙는 중이면 아무 일 없음 (끊기는 위 단추)
        Runnable tap = !on ? () -> s.select(p) : st == MoonlightStream.State.IDLE ? this::showOnMonitor : () -> { };
        SettingsView.press(act, l, on ? TileGrid.PRESSED : TileGrid.TILE, () -> { tap.run(); act.recapture(); });
        SettingsView.slim(act, l);
        l.setPadding(dp(14), 0, dp(look.action() != null ? 0 : 14), 0);   // 위아래 여백은 글 칸이, 오른쪽 끝은 단추의 과녁이 갖는다
        return l;
    }

    /** 줄에 보일 주소: 다른 주소를 더해 두었으면(`debug moon address add …`) 붙을 때 두드리는 차례로 모두 */
    private static String endpoint(StreamPc p) {
        StringBuilder b = new StringBuilder();
        for (StreamPc.Endpoint e : p.routes()) b.append(b.length() == 0 ? "" : " · ").append(e.spec());
        return b.toString();
    }

    // ================= 부품 (이 페이지만) =================
    /**
     * 작은 단추: 설정 줄 안 단추와 같은 꼴 ({@link SettingsView#chip}: 보이는 칸 32dp·15sp, 과녁 48dp).
     *
     * @param label   글
     * @param primary 이 페이지의 주된 동작 (붙기·PC 추가): 글을 초록으로
     * @param r       누르면 할 일 (그 뒤 폰 화면이 다시 마우스·키보드를 잡는다)
     */
    private TextView button(String label, boolean primary, Runnable r) {
        TextView b = SettingsView.text(act, label, 15, primary ? TileGrid.ON : TileGrid.TEXT, true);
        SettingsView.chip(act, b, () -> { r.run(); act.recapture(); });
        return b;
    }

    /** 켬/끔 단추: 아이콘과 이름. 켜짐은 타일처럼 초록 아이콘이다 */
    private TextView toggle(String icon, String name, boolean on, Runnable r) {
        TextView b = button(name, false, r);
        SpannableString s = new SpannableString(icon + "  " + name);
        s.setSpan(new IconSpan(act.iconTypeface(), on ? TileGrid.ON : TileGrid.NOTE), 0, icon.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setText(s);
        b.setContentDescription(name + ", " + PhoneScreenTiles.captured(on));
        return b;
    }

    /** 구역 이름 (설정 묶음 이름과 같은 16sp) + 오른쪽 작은 글 */
    private View section(String title, String aside) {
        LinearLayout r = new LinearLayout(act);
        r.setGravity(Gravity.BOTTOM);
        r.setPadding(dp(4), 0, dp(4), 0);
        r.addView(SettingsView.text(act, title, 16, TileGrid.TEXT, true));
        if (aside != null) {
            TextView a = SettingsView.text(act, aside, 13, TileGrid.SUB, false);
            a.setGravity(Gravity.END);
            r.addView(a, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        return r;
    }

    /**
     * 글 안의 아이콘 하나. 줄의 높이는 건드리지 않는다: TypefaceSpan 으로 넣으면 아이콘 글꼴의 위아래 폭이 줄에 더해져
     * 글이 옆 단추의 글보다 위로 올라간다
     */
    private static final class IconSpan extends ReplacementSpan {
        private final Typeface face;
        private final int color;

        IconSpan(Typeface face, int color) { this.face = face; this.color = color; }

        private Paint with(Paint p) {
            Paint icon = new Paint(p);
            icon.setTypeface(face);
            icon.setColor(color);
            return icon;
        }

        @Override public int getSize(Paint p, CharSequence s, int start, int end, Paint.FontMetricsInt fm) { return Math.round(with(p).measureText(s, start, end)); }
        @Override public void draw(Canvas c, CharSequence s, int start, int end, float x, int top, int y, int bottom, Paint p) { c.drawText(s, start, end, x, y, with(p)); }
    }

    private TextView text(String s, float v, int color, boolean bold) {
        TextView t = PhoneScreen.label(act, s, v, color, bold);
        size(t, v);
        return t;
    }

    private TextView para(String s, float v, int color) {
        TextView t = PhoneScreen.label(act, s, v, color, false);   // 여러 줄 글
        t.setSingleLine(false);
        t.setEllipsize(null);
        size(t, v);
        return t;
    }

    /**
     * 글씨 크기: v dp 와 v sp 중 큰 것. 이 폰은 글꼴 배율이 0.9 라 sp 만 쓰면 16sp 가 14.4dp 로 작아진다.
     * 배율을 키운 사람에게는 sp 대로 커진다
     */
    private void size(TextView t, float v) {
        DisplayMetrics m = act.getResources().getDisplayMetrics();
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.max(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, m),
                TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, m)));
    }

    // ----- 창: 제목·글·목록·단추를 이 페이지 글씨 크기로 (시스템 창 글씨는 글꼴 배율 0.9 에서 16dp 아래로 내려간다) -----
    private AlertDialog.Builder box(String title) {
        TextView t = para(title, T_NAME, Theme.TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(24), dp(20), dp(24), dp(6));
        return new AlertDialog.Builder(act).setCustomTitle(t);
    }

    /** 창의 본문 글 */
    private View body(String msg) {
        TextView m = para(msg, T_BODY, Theme.TEXT);
        m.setPadding(dp(24), dp(6), dp(24), dp(6));
        return m;
    }

    /** 창을 띄우고 아래 단추 글씨를 키운다. 닫히면 폰 화면이 다시 마우스·키보드를 잡는다 ({@link PocketopActivity#recapture}) */
    private AlertDialog show(AlertDialog.Builder b) {
        AlertDialog d = b.setOnDismissListener(x -> act.recapture()).create();
        d.show();
        for (int w : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
            Button x = d.getButton(w);
            if (x != null) size(x, T_BODY);
        }
        return d;
    }

    /** 되돌리기 번거로운 일 앞에서 한 번 묻는다 */
    private void confirm(String title, String msg, String yes, StreamMenu.Call call) {
        show(box(title).setView(body(msg)).setNegativeButton(Texts.get(R.string.page_cancel), null).setPositiveButton(yes, (d, w) -> commander.run(call)));
    }

    /** 이름 → 할 일 가운데 하나를 고르는 창 */
    private void choose(String title, java.util.Map<String, Runnable> what) {
        LinearLayout rows = new LinearLayout(act);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(24), dp(6), dp(24), dp(6));
        AlertDialog[] d = new AlertDialog[1];
        what.forEach((name, r) -> rows.addView(row(name, null, false, () -> { d[0].dismiss(); r.run(); }), wide(dp(6))));
        ScrollView scroll = new ScrollView(act);
        scroll.addView(rows);
        d[0] = show(box(title).setView(scroll).setNegativeButton(Texts.get(R.string.page_cancel), null));
    }

    /**
     * 글 한 줄을 받는 창. 쓸 수 없는 글이면 창을 닫지 않고 칸에 알린다.
     *
     * @param title 창 제목
     * @param text  설명 (없으면 null)
     * @param hint  빈 칸의 안내
     * @param yes   확인 단추의 글
     * @param read  넣은 글을 쓸 값으로, 쓸 수 없으면 null
     * @param done  쓸 값을 받을 곳
     */
    public void type(String title, String text, String hint, String yes, java.util.function.UnaryOperator<String> read, java.util.function.Consumer<String> done) {
        type(title, text, hint, yes, read, done, e -> { });
    }

    /**
     * 글 한 줄을 받는 창 (글 칸을 더 맞추는 꼴).
     *
     * @param title 창 제목
     * @param text  설명 (없으면 null)
     * @param hint  빈 칸의 안내
     * @param yes   확인 단추의 글
     * @param read  넣은 글을 쓸 값으로, 쓸 수 없으면 null
     * @param done  쓸 값을 받을 곳
     * @param setup 글 칸을 더 맞춘다 (처음 글, 자판의 종류, 길이)
     */
    public void type(String title, String text, String hint, String yes, java.util.function.UnaryOperator<String> read, java.util.function.Consumer<String> done, java.util.function.Consumer<EditText> setup) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(6), dp(24), dp(6));
        if (text != null) box.addView(para(text, T_SMALL, Theme.SUBTEXT0));
        EditText e = new EditText(act);
        e.setHint(hint);
        e.setTextColor(Theme.TEXT);
        e.setHintTextColor(Theme.OVERLAY0);
        e.setSingleLine(true);
        // 주소와 숫자다: 자동 고침과 첫 글자 대문자가 끼어들지 않게
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        // 가로로 쥔 폰에서 키보드가 화면을 다 덮는 입력 화면으로 바뀌면 설명이 안 보인다
        e.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        size(e, T_BODY);
        setup.accept(e);
        box.addView(e);
        ScrollView scroll = new ScrollView(act);
        scroll.addView(box);
        io.github.gjaku1031.pocketop.shellinput.ShellInput.of(act).typing(e);
        AlertDialog d = show(box(title).setView(scroll).setNegativeButton(Texts.get(R.string.page_cancel), null).setPositiveButton(yes, null));
        Runnable enter = () -> {
            String v = read.apply(e.getText().toString());
            if (v == null) { e.setError(Texts.get(R.string.page_unreadable, hint)); return; }
            d.dismiss();
            done.accept(v);
        };
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> enter.run());
        e.setOnEditorActionListener((v, action, ev) -> { if (ev == null || ev.getAction() == android.view.KeyEvent.ACTION_DOWN) enter.run(); return true; });
        e.requestFocus();
    }

    private static LinearLayout.LayoutParams wide(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, top, 0, 0);
        return lp;
    }

    /** 카드 바탕. stroke 가 0 이 아니면 그 색 3dp 테두리 */
    private GradientDrawable round(int fill, int stroke) {
        GradientDrawable d = TileGrid.card(fill, dp(16));
        if (stroke != 0) d.setStroke(dp(3), stroke);
        return d;
    }

    private int dp(float v) { return Math.round(v * act.getResources().getDisplayMetrics().density); }
}
