package io.github.gjaku1031.pocketop.screen.moonlight;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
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
import io.github.gjaku1031.pocketop.ui.PocketopColors;
import io.github.gjaku1031.pocketop.ui.Fonts;
import io.github.gjaku1031.pocketop.ui.Theme;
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
 * 배치는 공식 Moonlight(Android) 를 따른다 (로고·아이콘·이름은 따르지 않음): 위에 지금 상태와 단추 띠(마우스·키보드 잡기도 여기), 그 아래 PC 카드 격자
 * (큰 PC 아이콘·이름·상태). 글씨는 16dp 이상(창 포함), 글·바탕 대비는 4.5:1 이상으로 맞췄다.
 */
public final class MoonlightPage {
    /** Nerd Font(Font Awesome) 아이콘: PC */
    static final String I_PC = "\uf108";
    /** 카드 격자의 칸 수 (오른쪽 칸이 절반이던 때 왼쪽 절반 ≈ 440dp 에 카드 ≈ 140dp 로 정했다. 왼쪽이 2/3 이면 ≈ 590dp) */
    static final int COLUMNS = 3;
    /**
     * 글씨 크기 (dp, 글꼴 배율이 1 보다 크면 sp 대로 더 크게: {@link #size}). 이 페이지와 그 창의 가장 작은 글씨가 {@link #T_SMALL} 이다
     * (완료 조건: 16dp 이상)
     */
    static final float T_SMALL = 16, T_BODY = 18, T_NAME = 20, T_STATE = 22, T_ICON = 52, T_PIN = 64;

    /** PC 의 브라우저에서 열 주소: Apollo 의 README 가 권하는 받는 곳 (2026-12-13 확인) */
    static final String APOLLO_URL = "https://github.com/ClassicOldSong/Apollo/releases";

    /** 처음 쓰는 사람의 안내 한 단계. url 은 글로 보이고 복사할 주소, addPc 면 'PC 추가' 단추가 붙는다 */
    record Step(String title, String text, String url, boolean addPc) { }

    /** 상태 띠의 단추. 보일 것은 {@link #actions} 가 정한다 */
    enum Action { SHOW_ON_MONITOR, CONNECT, DISCONNECT }

    private final PocketopActivity act;
    private final Session session;
    public final ScrollView view;
    private final LinearLayout list;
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
        list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(28, dp(4), 28, dp(20));   // 가로 28px 은 머리줄(‹ 문라이트)과 줄을 맞춘다
        view = new ScrollView(act);
        view.setFocusable(false);
        view.addView(list);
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
        list.removeAllViews();
        MoonlightStream s = stream();
        StreamPc sel = s.selected();
        list.addView(statusBand(s, sel), wide(0));
        String pin = s.pairingPin();
        if (pin != null) list.addView(pinCard(pin, s.message()), wide(dp(14)));
        // 'PC 추가' 는 안내의 셋째 단계나 PC 목록 아래라 거기서 누르면 맨 위의 PIN 이 화면 밖이다
        if (pin != null && !pin.equals(shownPin)) view.scrollTo(0, 0);
        shownPin = pin;

        // ----- 스트림 PC: 공식 Moonlight 의 PC 목록처럼 큰 카드 격자. 페어링한 PC 만 -----
        list.addView(section(Texts.get(R.string.page_pcs), null), wide(dp(18)));
        List<View> cards = new ArrayList<>();
        for (StreamPc p : s.pcs()) cards.add(pairedCard(s, p, sel != null && sel.uuid.equals(p.uuid)));
        grid(cards);
        List<Step> guide = guide(!s.pcs().isEmpty());
        for (int i = 0; i < guide.size(); i++) list.addView(stepCard(i + 1, guide.get(i)), wide(dp(10)));
        if (guide.isEmpty()) list.addView(row(Texts.get(R.string.page_add_pc), null, this::addPc), wide(dp(12)));

        if (sel != null) {
            list.addView(section(sel.name, null), wide(dp(18)));
            list.addView(row(Texts.get(R.string.page_pc_address), endpoint(sel), () -> addresses(sel)), wide(dp(8)));
            list.addView(row(Texts.get(R.string.page_pc_pair_again), null, () -> commander.run(StreamMenu.pairAgain(sel))), wide(dp(8)));
            list.addView(row(Texts.get(R.string.moon_cmd_quit_title), null, () -> confirm(Texts.get(R.string.moon_cmd_quit_title), Texts.get(R.string.page_quit_ask, sel.name),
                    Texts.get(R.string.page_quit_yes), StreamMenu.quitSession())), wide(dp(8)));
            list.addView(row(Texts.get(R.string.page_pc_remove), null, () -> confirm(Texts.get(R.string.page_pc_remove), Texts.get(R.string.page_remove_ask, sel.name),
                    Texts.get(R.string.page_remove_yes), StreamMenu.remove(sel))), wide(dp(8)));
        }

        list.addView(section(Texts.get(R.string.page_quality), Texts.get(R.string.page_quality_next)), wide(dp(18)));
        for (StreamMenu.Row r : StreamMenu.rows(s::setting)) list.addView(row(r.label(), r.value(), () -> pickQuality(r.key())), wide(dp(8)));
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
        if (step.url() != null) buttons.addView(button(Texts.get(R.string.page_copy_address), Style.NORMAL, () -> {
            act.copy(step.url());
            act.toast(PhoneHeadline.Toast.INFO, Texts.get(R.string.page_address_copied));
        }));
        if (step.addPc()) buttons.addView(button(Texts.get(R.string.page_add_pc), Style.PRIMARY, this::addPc));
        if (buttons.getChildCount() > 0) c.addView(buttons, wide(dp(12)));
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

    /** 누르면 무엇을 하거나 창을 여는 줄: 이름, 아래에 지금 값 */
    private View row(String label, String value, Runnable r) {
        LinearLayout l = new LinearLayout(act);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setMinimumHeight(dp(56));
        l.setPadding(dp(18), dp(10), dp(18), dp(10));
        l.setBackground(ripple(round(TileGrid.TILE, 0)));
        l.setFocusable(false);
        l.addView(para(label, T_BODY, TileGrid.TEXT));
        if (value != null) l.addView(para(value, T_SMALL, TileGrid.ON));
        l.setOnClickListener(v -> { r.run(); act.recapture(); });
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
    /** 지금 상태 한 줄 (크게) + 글 + 단추. 단추는 공식 앱에 없는 Pocketop 의 동작이라 늘 보이는 자리에 둔다 */
    private View statusBand(MoonlightStream s, StreamPc sel) {
        LinearLayout band = new LinearLayout(act);
        band.setOrientation(LinearLayout.VERTICAL);
        band.setPadding(dp(18), dp(14), dp(18), dp(16));
        band.setBackground(round(TileGrid.TILE, 0));
        MoonlightStream.State st = s.state();
        String pcName = st == MoonlightStream.State.STREAMING ? s.label() : sel == null ? null : sel.name;
        band.addView(text("● " + stateTitle(st, sel != null) + (pcName == null ? "" : " · " + pcName), T_STATE, stateColor(st), true));
        // 페어링 중의 글(어디에 PIN 을 넣는지)은 아래 PIN 칸에 있다
        String msg = s.pairingPin() != null ? null : s.message().isEmpty() ? idleHint(st, sel != null, session.monitorApp()) : s.message();
        if (msg != null) {
            TextView m = para(msg, T_SMALL, TileGrid.TEXT);
            m.setPadding(0, dp(4), 0, 0);
            band.addView(m);
        }
        WrapRow row = new WrapRow(act);
        row.setGap(dp(12));
        for (Action a : actions(st, session.monitorApp(), sel != null)) {
            switch (a) {
                case SHOW_ON_MONITOR: row.addView(button(Texts.get(R.string.page_show), Style.PRIMARY, this::showOnMonitor)); break;
                case CONNECT: row.addView(button(Texts.get(R.string.page_connect), Style.PRIMARY, this::showOnMonitor)); break;
                case DISCONNECT: row.addView(button(Texts.get(R.string.page_disconnect), Style.NORMAL, s::disconnect)); break;
            }
        }
        // 잡기가 꺼지면 되돌릴 길이 단축키뿐이라 이 페이지에도 둔다
        row.addView(toggle(PhoneScreenTiles.I_MOUSE, Texts.get(R.string.pocketop_mouse), act.capture.mouse(), () -> act.capture.toggleMouse(InputCapture.Cause.TILE)));
        row.addView(toggle(PhoneScreenTiles.I_KEYBOARD, Texts.get(R.string.pocketop_keyboard), act.capture.keyboard(), () -> act.capture.toggleKeyboard(InputCapture.Cause.TILE)));
        band.addView(row, wide(dp(12)));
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

    // ================= PC 카드 =================
    private View pairedCard(MoonlightStream s, StreamPc p, boolean on) {
        MoonlightStream.State st = s.state();
        String hint;
        int hintColor;
        String badge = null;
        if (on && st == MoonlightStream.State.STREAMING) { hint = Texts.get(R.string.page_connected); hintColor = TileGrid.ON; badge = "●"; }
        else if (on && st == MoonlightStream.State.CONNECTING) { hint = Texts.get(R.string.page_card_connecting); hintColor = TileGrid.CAUTION; }
        else if (on) { hint = st == MoonlightStream.State.IDLE ? Texts.get(R.string.page_card_connect) : Texts.get(R.string.page_card_selected); hintColor = TileGrid.ON; }
        else { hint = Texts.get(R.string.page_card_select); hintColor = TileGrid.NOTE; }
        // 고른 PC 를 누르면 연결 (공식 앱의 PC 누르기 = 시작). 이미 붙었거나 붙는 중이면 아무 일 없음 (끊기는 위 단추)
        Runnable tap = !on ? () -> s.select(p) : st == MoonlightStream.State.IDLE ? this::showOnMonitor : () -> { };
        return card(I_PC, on ? TileGrid.ON : TileGrid.ACCENT, badge, p.name, hint, hintColor, endpoint(p), on, tap);
    }

    /** 카드에 보일 주소: 다른 주소를 더해 두었으면(`debug moon address add …`) 붙을 때 두드리는 차례로 모두 */
    private static String endpoint(StreamPc p) {
        StringBuilder b = new StringBuilder();
        for (StreamPc.Endpoint e : p.routes()) b.append(b.length() == 0 ? "" : " · ").append(e.spec());
        return b.toString();
    }

    /** 카드 하나: 큰 아이콘(+ 오른쪽 아래 작은 표시) · 이름 · 상태 · 주소. on 이면 초록 테두리 (타일의 켜짐과 같다) */
    private View card(String icon, int iconColor, String badge, String name, String hint, int hintColor, String detail,
                      boolean on, Runnable tap) {
        FrameLayout card = new FrameLayout(act);
        card.setBackground(ripple(round(TileGrid.TILE, on ? TileGrid.ON : 0)));
        card.setFocusable(false);
        card.setOnClickListener(v -> { tap.run(); act.recapture(); });

        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(10), dp(12), dp(10), dp(14));
        FrameLayout art = new FrameLayout(act);
        TextView ic = text(icon, T_ICON, iconColor, false);
        ic.setTypeface(act.iconTypeface());
        ic.setGravity(Gravity.CENTER);
        art.addView(ic, new FrameLayout.LayoutParams(dp(84), dp(68), Gravity.CENTER));
        if (badge != null) {
            TextView b = text(badge, T_SMALL, TileGrid.ON, false);
            b.setTypeface(act.iconTypeface());
            b.setGravity(Gravity.CENTER);
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(PocketopColors.ink(TileGrid.ON));
            b.setBackground(dot);
            art.addView(b, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.BOTTOM | Gravity.END));
        }
        col.addView(art, new LinearLayout.LayoutParams(dp(84), dp(72)));
        TextView n = text(name, T_NAME, TileGrid.TEXT, true);
        n.setGravity(Gravity.CENTER);
        col.addView(n, wide(dp(6)));
        TextView h = text(hint, T_SMALL, hintColor, true);
        h.setGravity(Gravity.CENTER);
        col.addView(h, wide(dp(2)));
        TextView d = text(detail, T_SMALL, TileGrid.NOTE, false);
        d.setGravity(Gravity.CENTER);
        col.addView(d, wide(dp(2)));
        card.addView(col, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        return card;
    }

    /** 카드를 {@link #COLUMNS} 칸씩 줄로. 마지막 줄의 빈칸은 비워 둔다 (카드 너비가 줄마다 같게) */
    private void grid(List<View> cards) {
        for (int i = 0; i < cards.size(); i += COLUMNS) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < COLUMNS; c++) {
                View v = i + c < cards.size() ? cards.get(i + c) : new View(act);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                lp.setMargins(c == 0 ? 0 : dp(6), 0, c == COLUMNS - 1 ? 0 : dp(6), 0);
                row.addView(v, lp);
            }
            list.addView(row, wide(i == 0 ? dp(8) : dp(12)));
        }
    }

    // ================= 부품 (이 페이지만) =================
    private enum Style { PRIMARY, NORMAL }

    /**
     * 큰 단추 (높이 52dp, 18sp). PRIMARY = 초록 바탕에 어두운 글씨, NORMAL = 밝은 글씨.
     * 바탕은 카드보다 한 단 밝은 색 (처음 색은 SURFACE0: 그 위 글의 대비가 4.5:1 을 넉넉히 넘는다. SURFACE1 은 4.3 남짓)
     */
    private TextView button(String label, Style style, Runnable r) {
        int fg = style == Style.PRIMARY ? PocketopColors.ink(TileGrid.ON) : TileGrid.TEXT;
        TextView b = para(label, T_BODY, fg);   // 글자를 크게 쓰는 폰에서 줄보다 넓으면 자르지 않고 두 줄로
        Fonts.pocketop(b, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(52));
        b.setPadding(dp(20), 0, dp(20), 0);
        b.setBackground(ripple(style == Style.PRIMARY ? round(TileGrid.ON, 0) : round(TileGrid.BUTTON, 0)));
        b.setFocusable(false);
        b.setOnClickListener(v -> { r.run(); act.recapture(); });
        return b;
    }

    /** 켬/끔 단추: 아이콘과 이름. 켜짐은 타일처럼 초록 테두리와 초록 아이콘이다 */
    private TextView toggle(String icon, String name, boolean on, Runnable r) {
        TextView b = button(name, Style.NORMAL, r);
        SpannableString s = new SpannableString(icon + "  " + name);
        s.setSpan(new IconSpan(act.iconTypeface(), on ? TileGrid.ON : TileGrid.NOTE), 0, icon.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setText(s);
        b.setContentDescription(name + ", " + PhoneScreenTiles.captured(on));
        b.setBackground(ripple(round(TileGrid.BUTTON, on ? TileGrid.ON : 0)));
        return b;
    }

    /** 구역 이름 (18sp) + 오른쪽 작은 글 */
    private View section(String title, String aside) {
        LinearLayout r = new LinearLayout(act);
        r.setGravity(Gravity.BOTTOM);
        r.addView(text(title, T_BODY, TileGrid.TEXT, true));
        if (aside != null) {
            TextView a = text(aside, T_SMALL, TileGrid.NOTE, false);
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
        what.forEach((name, r) -> rows.addView(row(name, null, () -> { d[0].dismiss(); r.run(); }), wide(dp(6))));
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

    /** 카드의 글과 같은 쪽의 색: 밝은 카드에서는 어두워진다 */
    private static ColorStateList press() { return ColorStateList.valueOf(PocketopColors.ink(TileGrid.TILE) & 0xFFFFFF | 60 << 24); }

    /** 누르는 동안 밝아지는 물결 (타일의 눌림처럼 손끝에 답한다). content 가 불투명한 바탕일 때 */
    private static Drawable ripple(Drawable content) { return new RippleDrawable(press(), content, null); }

    private int dp(float v) { return Math.round(v * act.getResources().getDisplayMetrics().density); }
}
