package io.github.gjaku1031.pocketop;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.moonlight.StreamInput;
import io.github.gjaku1031.pocketop.moonlight.StreamPc;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Theme;

import java.util.ArrayList;
import java.util.List;

/**
 * 폰 덱의 문라이트 페이지 (#229, ADR-0016 "문라이트 페이지는 폰 덱"): 손으로 바로 누를 것만 (#303, ADR-0026) —
 * 페어링한 PC 고르기 · 붙기 · 끊기, 그리고 페어링 중이면 PC 에 넣을 PIN 을 크게.
 * PC 찾기·추가·지우기·다시 페어링·세션 끝내기·화질은 Claude 가 MCP 로 (#302). 페어링은 누가 시작했든
 * ({@link MoonlightStream#pair}) 이 페이지에 PIN 이 뜬다 ({@link MoonlightStream#pairingPin}).
 * 연결 순서는 그대로 {@link MoonlightStream} 이 정한다.
 * <p>
 * 배치는 공식 Moonlight(Android) 를 따른다 (#282, 로고·아이콘·이름은 따르지 않음): 위에 지금 상태와 단추 띠, 그 아래 PC 카드 격자
 * (큰 PC 아이콘·이름·상태). 글씨는 16dp 이상(창 포함), 글·바탕 대비는 4.5:1 이상으로 맞췄다.
 */
final class MoonlightPage {
    /** Nerd Font(Font Awesome) 아이콘: PC */
    static final String I_PC = "\uf108";
    /** 카드 격자의 칸 수 (가로 폰의 왼쪽 절반 ≈ 440dp 에 카드 ≈ 140dp, #464 전엔 2/3 ≈ 590dp) */
    static final int COLUMNS = 3;
    /**
     * 글씨 크기 (dp, 글꼴 배율이 1 보다 크면 sp 대로 더 크게: {@link #size}). 이 페이지와 그 창의 가장 작은 글씨가 {@link #T_SMALL} 이다
     * (#282 완료 조건: 16dp 이상)
     */
    static final float T_SMALL = 16, T_BODY = 18, T_NAME = 20, T_STATE = 22, T_ICON = 52, T_PIN = 64;

    /** 상태 띠의 단추. 보일 것은 {@link #actions} 가 정한다 */
    enum Action { SHOW_ON_MONITOR, CONNECT, DISCONNECT }

    private final DeckActivity act;
    private final Session session;
    final ScrollView view;
    private final LinearLayout list;
    /** 스트림 상태가 바뀔 때 다시 그릴지 가르는 기억 (상태 + 글 + PIN + PC 수 + 고른 PC + 모니터 앱) */
    private String shown;

    MoonlightPage(DeckActivity act, Session session) {
        this.act = act;
        this.session = session;
        list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(28, dp(4), 28, dp(20));   // 가로 28px 은 머리줄(‹ 문라이트)과 줄을 맞춘다
        view = new ScrollView(act);
        view.setFocusable(false);
        view.addView(list);
    }

    private MoonlightStream stream() { return session.moonlight(); }

    void shown() { rebuild(); }

    /** 스트림 상태가 바뀜 (DeckActivity 가 타일을 고칠 때 같이 부른다). 바뀐 것이 있을 때만 다시 그린다 */
    void refresh() { if (!key().equals(shown)) rebuild(); }

    private String key() {
        MoonlightStream s = stream();
        return s.state() + "|" + s.message() + "|" + s.pairingPin() + "|" + s.pcs().size() + "|" + (s.selected() == null ? "" : s.selected().uuid)
                + "|" + session.monitorApp();
    }

    void rebuild() {
        shown = key();
        list.removeAllViews();
        MoonlightStream s = stream();
        StreamPc sel = s.selected();
        list.addView(statusBand(s, sel), wide(0));
        String pin = s.pairingPin();
        if (pin != null) list.addView(pinCard(pin, s.message()), wide(dp(14)));

        // ----- 스트림 PC: 공식 Moonlight 의 PC 목록처럼 큰 카드 격자. 페어링한 PC 만 (찾기·추가는 MCP) -----
        list.addView(section(Texts.get(R.string.page_pcs), null), wide(dp(18)));
        List<View> cards = new ArrayList<>();
        for (StreamPc p : s.pcs()) cards.add(pairedCard(s, p, sel != null && sel.uuid.equals(p.uuid)));
        grid(cards);
        if (s.pcs().isEmpty())
            list.addView(note(noPc()), wide(dp(10)));
    }

    /** 페어링한 PC 가 없을 때 (#303: 페어링은 Claude 가 MCP 로, PIN 은 이 페이지에 뜬다) */
    static String noPc() { return Texts.get(R.string.page_no_pc); }

    /** 페어링 중: PC 에 넣을 PIN 을 크게, 그 아래 어디에 넣는지 (스트림의 글) */
    private View pinCard(String pin, String where) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPadding(dp(18), dp(14), dp(18), dp(16));
        c.setBackground(round(Theme.BASE, Theme.YELLOW));
        c.addView(text(Texts.get(R.string.page_pin), T_NAME, Theme.TEXT, true));
        TextView big = text(pin, T_PIN, Theme.GREEN, true);
        big.setGravity(Gravity.CENTER);
        big.setLetterSpacing(0.2f);
        c.addView(big, wide(dp(6)));
        if (!where.isEmpty()) {
            TextView w = para(where, T_SMALL, Theme.SUBTEXT0);
            w.setGravity(Gravity.CENTER);
            c.addView(w, wide(dp(4)));
        }
        return c;
    }

    // ================= 상태 띠 =================
    /** 지금 상태 한 줄 (크게) + 글 + 단추. 단추는 공식 앱에 없는 Deck 의 동작이라 늘 보이는 자리에 둔다 */
    private View statusBand(MoonlightStream s, StreamPc sel) {
        LinearLayout band = new LinearLayout(act);
        band.setOrientation(LinearLayout.VERTICAL);
        band.setPadding(dp(18), dp(14), dp(18), dp(16));
        band.setBackground(round(Theme.BASE, 0));
        MoonlightStream.State st = s.state();
        String pcName = st == MoonlightStream.State.STREAMING ? s.label() : sel == null ? null : sel.name;
        band.addView(text("● " + stateTitle(st, sel != null) + (pcName == null ? "" : " · " + pcName), T_STATE, stateColor(st), true));
        // 페어링 중의 글(어디에 PIN 을 넣는지)은 아래 PIN 칸에 있다
        String msg = s.pairingPin() != null ? null : s.message().isEmpty() ? idleHint(st, sel != null, session.monitorApp()) : s.message();
        if (msg != null) {
            TextView m = para(msg, T_SMALL, Theme.TEXT);
            m.setPadding(0, dp(4), 0, 0);
            band.addView(m);
        }
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (Action a : actions(st, session.monitorApp(), sel != null)) {
            switch (a) {
                case SHOW_ON_MONITOR: row.addView(button(Texts.get(R.string.page_show), Style.PRIMARY, this::showOnMonitor)); break;
                case CONNECT: row.addView(button(Texts.get(R.string.page_connect), Style.PRIMARY, this::showOnMonitor)); break;
                case DISCONNECT: row.addView(button(Texts.get(R.string.page_disconnect), Style.NORMAL, s::disconnect)); break;
            }
        }
        if (row.getChildCount() > 0) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(12), 0, 0);
            band.addView(row, lp);
        }
        return band;
    }

    /** 상태 이름 (영문 enum 대신, #282) */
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
            case STREAMING: return Theme.GREEN;
            case PAIRING: case CONNECTING: return Theme.YELLOW;
            default: return Theme.TEXT;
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
     * 모니터가 이미 문라이트이고 연결 중·영상 오는 중이면 누를 일이 없어 숨긴다. 'PC 세션 끝내기' 는 MCP 로 (#303)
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
        if (on && st == MoonlightStream.State.STREAMING) { hint = Texts.get(R.string.page_connected); hintColor = Theme.GREEN; badge = "●"; }
        else if (on && st == MoonlightStream.State.CONNECTING) { hint = Texts.get(R.string.page_card_connecting); hintColor = Theme.YELLOW; }
        else if (on) { hint = st == MoonlightStream.State.IDLE ? Texts.get(R.string.page_card_connect) : Texts.get(R.string.page_card_selected); hintColor = Theme.GREEN; }
        else { hint = Texts.get(R.string.page_card_select); hintColor = Theme.SUBTEXT0; }
        // 고른 PC 를 누르면 연결 (공식 앱의 PC 누르기 = 시작). 이미 붙었거나 붙는 중이면 아무 일 없음 (끊기는 위 단추)
        Runnable tap = !on ? () -> s.select(p) : st == MoonlightStream.State.IDLE ? this::showOnMonitor : () -> { };
        return card(I_PC, on ? Theme.GREEN : Theme.BLUE, badge, p.name, hint, hintColor, endpoint(p), on, tap);
    }

    /** 카드에 보일 주소: 다른 주소를 더해 두었으면(#285, `moon "address add …"`) 붙을 때 두드리는 차례로 모두 */
    private static String endpoint(StreamPc p) {
        StringBuilder b = new StringBuilder();
        for (StreamPc.Endpoint e : p.routes()) b.append(b.length() == 0 ? "" : " · ").append(e.spec());
        return b.toString();
    }

    /** 카드 하나: 큰 아이콘(+ 오른쪽 아래 작은 표시) · 이름 · 상태 · 주소. on 이면 초록 테두리 (타일의 켜짐과 같다) */
    private View card(String icon, int iconColor, String badge, String name, String hint, int hintColor, String detail,
                      boolean on, Runnable tap) {
        FrameLayout card = new FrameLayout(act);
        card.setBackground(ripple(round(Theme.BASE, on ? Theme.GREEN : 0)));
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
            TextView b = text(badge, T_SMALL, Theme.GREEN, false);
            b.setTypeface(act.iconTypeface());
            b.setGravity(Gravity.CENTER);
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(Theme.CRUST);
            b.setBackground(dot);
            art.addView(b, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.BOTTOM | Gravity.END));
        }
        col.addView(art, new LinearLayout.LayoutParams(dp(84), dp(72)));
        TextView n = text(name, T_NAME, Theme.TEXT, true);
        n.setGravity(Gravity.CENTER);
        col.addView(n, wide(dp(6)));
        TextView h = text(hint, T_SMALL, hintColor, true);
        h.setGravity(Gravity.CENTER);
        col.addView(h, wide(dp(2)));
        TextView d = text(detail, T_SMALL, Theme.SUBTEXT0, false);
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
     * 바탕은 카드(BASE)보다 한 단 밝은 SURFACE0: 그 위 TEXT 의 대비가 4.5:1 을 넉넉히 넘는다 (SURFACE1 은 4.3 남짓)
     */
    private TextView button(String label, Style style, Runnable r) {
        int fg = style == Style.PRIMARY ? Theme.CRUST : Theme.TEXT;
        TextView b = text(label, T_BODY, fg, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(52));
        b.setPadding(dp(20), 0, dp(20), 0);
        b.setBackground(ripple(style == Style.PRIMARY ? round(Theme.GREEN, 0) : round(Theme.SURFACE0, 0)));
        b.setFocusable(false);
        b.setOnClickListener(v -> { r.run(); act.recapture(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(12), 0);
        b.setLayoutParams(lp);
        return b;
    }

    /** 구역 이름 (18sp) + 오른쪽 작은 글 */
    private View section(String title, String aside) {
        LinearLayout r = new LinearLayout(act);
        r.setGravity(Gravity.BOTTOM);
        r.addView(text(title, T_BODY, Theme.TEXT, true));
        if (aside != null) {
            TextView a = text(aside, T_SMALL, Theme.SUBTEXT0, false);
            a.setGravity(Gravity.END);
            r.addView(a, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        return r;
    }

    private TextView note(String s) { return para(s, T_SMALL, Theme.SUBTEXT0); }

    private TextView text(String s, float v, int color, boolean bold) {
        TextView t = PhoneDeck.label(act, s, v, color, bold);
        size(t, v);
        return t;
    }

    private TextView para(String s, float v, int color) {
        TextView t = PhoneDeck.label(act, s, v, color, false);   // 여러 줄 글
        t.setSingleLine(false);
        t.setEllipsize(null);
        size(t, v);
        return t;
    }

    /**
     * 글씨 크기: v dp 와 v sp 중 큰 것 (#282). 이 폰은 글꼴 배율이 0.9 라 sp 만 쓰면 16sp 가 14.4dp 로 작아진다.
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

    /** 창을 띄우고 아래 단추 글씨를 키운다. 닫히면 폰 화면이 다시 마우스·키보드를 잡는다 ({@link DeckActivity#recapture}) */
    private AlertDialog show(AlertDialog.Builder b) {
        AlertDialog d = b.setOnDismissListener(x -> act.recapture()).create();
        d.show();
        for (int w : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
            Button x = d.getButton(w);
            if (x != null) size(x, T_BODY);
        }
        return d;
    }

    private void say(String title, String msg) { show(box(title).setView(body(msg)).setPositiveButton(Texts.get(R.string.page_ok), null)); }

    private static LinearLayout.LayoutParams wide(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, top, 0, 0);
        return lp;
    }

    /** 둥근 바탕. stroke 가 0 이 아니면 그 색 3dp 테두리 */
    private GradientDrawable round(int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(16));
        if (stroke != 0) d.setStroke(dp(3), stroke);
        return d;
    }

    private static ColorStateList press() { return ColorStateList.valueOf(Color.argb(60, 255, 255, 255)); }

    /** 누르는 동안 밝아지는 물결 (타일의 눌림처럼 손끝에 답한다). content 가 불투명한 바탕일 때 */
    private static Drawable ripple(Drawable content) { return new RippleDrawable(press(), content, null); }

    private int dp(float v) { return Math.round(v * act.getResources().getDisplayMetrics().density); }
}
