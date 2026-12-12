package io.github.gjaku1031.pocketop.notice;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Theme;
import io.github.gjaku1031.pocketop.ui.TileGrid;

/**
 * 모니터 모달 (#19, ADR-0038): 기다리는 요청을 모니터 가운데에 하나씩, 답이 필요 없는 잠깐 알림을 구석에 띄운다.
 * 모니터 화면이 있는 동안만 ({@link #start}·{@link #stop}). 요청의 줄과 답은 폰 모달과 같은 {@link Notices} 다. 메인 스레드.
 * <p>
 * 모니터 창은 포커스도 누름도 받지 않는다. 키와 마우스는 폰 화면이 받아 넘긴다 ({@link #key}·{@link #pointer}): 창이 떠 있는 동안
 * 모니터 앱으로 가던 것이 모두 여기로 온다 ({@link Host#shown}). 무엇이 답이 되는지는 {@link MonitorModalRule} 이 정하고,
 * 이 클래스는 허용({@link Notices#allow})과 비밀값 넣기({@link Notices#enter})를 부르지 않는다.
 * <p>
 * 그릴 것이 없는 동안 {@link #layer} 의 자식은 모두 GONE 이다: 모니터 창의 투명 영역을 막지 않아 창이 합성에서 빠진다 (F-23).
 * 떠 있는 동안은 창과 그 위의 화살표가 한 겹 더 올라간다
 */
public final class MonitorModal {
    private static final String TAG = "DeckNotice";
    /** 버튼의 글 뒤에 붙는 키 이름 */
    private static final String KEY_YES = "⏎", KEY_NO = "Esc";

    /** 모니터 화면 쪽 */
    public interface Host {
        /** 설정 '모니터에서도 알림 받기' 가 켜져 있다 */
        boolean enabled();
        /** 창이 뜨거나 닫혔다 (바뀔 때만): 떠 있는 동안 모니터 앱으로 가던 키와 마우스를 이쪽으로 돌린다 */
        void shown(boolean up);
        /** 앱의 화면이 포커스를 쥐고 있다: 키와 마우스가 {@link #key}·{@link #pointer} 로 올 수 있다. 바뀌면 {@link #focusChanged} */
        boolean focused();
    }

    /** 모니터 화면에 넣을 층: 화면 전체를 덮지만 저는 그리지 않는다. 가운데의 창과 구석 알림이 그 자식이다 */
    public final FrameLayout layer;

    private final Context ctx;
    private final Notices notices;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MonitorModalRule rule = new MonitorModalRule();
    private final Runnable observer = () -> main.post(this::refresh);
    private final TextView corner;
    private final int[] spot = new int[2], origin = new int[2];
    private boolean started;
    /** 모니터 화면에 알린 뜸 */
    private boolean up;
    private LinearLayout card;
    private TextView countView, noView, yesView;
    private LinearLayout buttons;
    /** 지금 창이 떠 있는 동안 받은 키 누름의 수 (닫힐 때 로그로: 그만큼이 모니터 앱으로 가지 않았다) */
    private int keys;
    /** 구석에 보일 잠깐 알림 (설정이 꺼져 있어도 기억한다: 켜면 남은 시간 동안 보인다) */
    private String cornerText;
    private boolean cornerWarn;

    /** @param monitor 모니터 화면의 Context (크기를 그 화면에서 읽는다) */
    public MonitorModal(Context monitor, AndroidNotices n, Host host) {
        this.ctx = monitor;
        this.notices = n.notices;
        this.host = host;
        layer = new FrameLayout(monitor);
        corner = text("", 22, Theme.TEXT, false);
        corner.setMaxLines(2);
        corner.setEllipsize(TextUtils.TruncateAt.END);
        corner.setMaxWidth(px(720));
        corner.setPadding(px(22), px(12), px(22), px(12));
        corner.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        // 데스크탑의 위 막대를 가리지 않게 그 아래에
        lp.setMargins(0, px(64), px(28), 0);
        layer.addView(corner, lp);
    }

    public void start() {
        if (started) return;
        started = true;
        notices.addObserver(observer);
        refresh();
    }

    public void stop() {
        started = false;
        notices.removeObserver(observer);
        rule.reset();
        closeCard();
        corner.setVisibility(View.GONE);
        tell(false);
    }

    /** 창이 떠 있다 */
    public boolean up() { return up; }

    /** 설정 '모니터에서도 알림 받기' 가 바뀌었다 */
    public void settingChanged() {
        refresh();
        showCorner();
    }

    /** 앱의 화면이 포커스를 얻거나 잃었다 (폰의 비밀값 창이 가져간다) */
    public void focusChanged() {
        if (buttons != null) buttons.setVisibility(rule.buttons(host.focused()) ? View.VISIBLE : View.GONE);
    }

    /** 지금 보이는 것 한 줄 (디버그): 요청의 종류와 차례, 구석 알림이 떠 있으면 corner */
    @NotShown("디버그 인텐트의 답")
    public String state() {
        MonitorModalRule.Card c = rule.card();
        String kind = "-";
        if (c != null) for (Notices.Waiting w : notices.waiting()) if (w.id() == c.id()) kind = w.request().kind() + (c.count().isEmpty() ? "" : " " + c.count());
        return kind + (corner.getVisibility() == View.VISIBLE ? " corner" : "");
    }

    // ================= 키와 마우스 =================
    /**
     * 창이 떠 있는 동안의 키 누름 하나 ({@code KeyRoute.Kind.MONITOR_MODAL}, 뗌은 넘기지 않는다).
     * @param bare  수식키(Ctrl·Alt·Shift·⌘) 없이
     * @param first 반복이 아닌 첫 누름
     * @param at    그 누름의 때 (uptime ms)
     */
    public void key(int code, boolean bare, boolean first, long at) {
        if (first) keys++;
        reply(rule.key(MonitorModalRule.keyOf(code, bare), first, at));
    }

    /** 창이 떠 있는 동안 마우스 왼쪽 버튼의 누름과 뗌. (x, y) = Deck 커서의 자리 ({@link #layer} 좌표 = 모니터 px) */
    public void pointer(float x, float y, boolean down) {
        MonitorModalRule.Side on = sideAt(x, y);
        if (down) rule.press(on, SystemClock.uptimeMillis());
        else reply(rule.release(on));
        paintPressed();
    }

    private void reply(MonitorModalRule.Reply r) {
        MonitorModalRule.Card c = rule.card();
        if (c == null || r == MonitorModalRule.Reply.NONE) return;
        Log.i(TAG, "모니터 모달의 답 " + r + ": " + c.title());
        switch (r) {
            case ACT: notices.act(c.id()); break;
            case DENY: notices.deny(c.id()); break;
            case SEEN: rule.seen(); break;
            default: break;
        }
        // 줄이 바뀐 알림은 뒤에 온다 (observer 가 post 한다): 바로 이어 오는 키가 닫힌 창의 것으로 가지 않게 여기서 맞춘다
        refresh();
    }

    private MonitorModalRule.Side sideAt(float x, float y) {
        if (inside(yesView, x, y)) return MonitorModalRule.Side.YES;
        return inside(noView, x, y) ? MonitorModalRule.Side.NO : null;
    }

    private boolean inside(View v, float x, float y) {
        if (v == null || !v.isLaidOut() || !v.isShown()) return false;
        v.getLocationInWindow(spot);
        layer.getLocationInWindow(origin);
        float left = spot[0] - origin[0], top = spot[1] - origin[1];
        return x >= left && x < left + v.getWidth() && y >= top && y < top + v.getHeight();
    }

    private void paintPressed() {
        if (yesView != null) yesView.setAlpha(rule.armed() == MonitorModalRule.Side.YES ? 0.6f : 1f);
        if (noView != null) noView.setAlpha(rule.armed() == MonitorModalRule.Side.NO ? 0.6f : 1f);
    }

    // ================= 창 =================
    private void refresh() {
        if (!started) return;
        switch (rule.update(notices.waiting(), host.enabled(), SystemClock.uptimeMillis())) {
            case KEEP: break;
            case COUNT: showCount(rule.card().count()); break;
            case SWAP:
                closeCard();
                MonitorModalRule.Card c = rule.card();
                if (c != null) openCard(c);
                tell(c != null);
                break;
        }
    }

    private void tell(boolean now) {
        if (now == up) return;
        up = now;
        host.shown(now);
    }

    private void openCard(MonitorModalRule.Card c) {
        card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(px(36), px(28), px(36), px(28));
        // 뒤의 화면을 어둡게 덮지 않는다 (화면 전체를 한 겹 더 섞게 된다). 테두리로 가른다
        card.setBackground(round(TileGrid.TILE, Theme.OVERLAY0));
        countView = text("", 20, Theme.SUBTEXT0, false);
        card.addView(countView);
        showCount(c.count());
        card.addView(text(c.title(), 32, Theme.TEXT, true));
        TextView body = text(c.body(), 22, Theme.SUBTEXT0, false);
        // 모니터에서는 글을 굴릴 수 없다. 넘치면 줄이고, 다 읽을 곳은 폰 모달이다
        body.setMaxLines(8);
        body.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(body);
        if (c.phone() != 0) card.addView(text(Texts.get(c.phone()), 24, Theme.YELLOW, true));
        buttons = new LinearLayout(ctx);
        buttons.setPadding(0, px(18), 0, 0);
        card.addView(buttons, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        noView = button(buttons, label(c.no()) + "   " + KEY_NO, false);
        yesView = button(buttons, label(c.yes()) + "   " + KEY_YES, true);
        focusChanged();
        layer.addView(card, new FrameLayout.LayoutParams(px(760), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        Log.i(TAG, "모니터 모달: " + c.title());
    }

    private static String label(MonitorModalRule.Button b) { return b.text() != null ? b.text() : Texts.get(b.label()); }

    private void showCount(String count) {
        countView.setText(count);
        countView.setVisibility(count.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void closeCard() {
        if (card != null) {
            layer.removeView(card);
            Log.i(TAG, "모니터 모달 닫힘: 그동안 받은 키 " + keys + "개");
        }
        keys = 0;
        card = null;
        countView = noView = yesView = null;
        buttons = null;
    }

    // ================= 구석 알림 =================
    /**
     * 답이 필요 없는 잠깐 알림 (머리줄의 잠깐 알림과 같은 것). 수명은 부르는 쪽이 센다: 끝나면 null 로 부른다.
     * @param warn 실패·경고
     */
    public void corner(String text, boolean warn) {
        cornerText = text;
        cornerWarn = warn;
        showCorner();
    }

    private void showCorner() {
        boolean show = started && cornerText != null && host.enabled();
        if (show) {
            corner.setText(cornerText);
            corner.setTextColor(cornerWarn ? Theme.YELLOW : Theme.TEXT);
            corner.setBackground(round(TileGrid.TILE, cornerWarn ? Theme.YELLOW : Theme.OVERLAY0));
        }
        corner.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    // ================= 그리기 =================
    /** 1440 줄 모니터에서의 px 을 이 모니터의 px 로: 해상도가 달라도 화면에서 같은 크기로 보인다 */
    private int px(float v) {
        DisplayMetrics m = ctx.getResources().getDisplayMetrics();
        return Math.round(v * Math.min(m.widthPixels, m.heightPixels) / 1440f);
    }

    private TextView text(String s, float size, int color, boolean bold) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        t.setTextColor(color);
        t.setTypeface(bold ? Theme.UI_BOLD : Theme.UI);
        t.setPadding(0, px(6), 0, px(6));
        return t;
    }

    private TextView button(LinearLayout row, String label, boolean main) {
        TextView b = text(label, 24, main ? Theme.CRUST : Theme.TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(px(16), px(16), px(16), px(16));
        b.setBackground(round(main ? Theme.BLUE : Theme.SURFACE1, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(px(6), 0, px(6), 0);
        row.addView(b, lp);
        return b;
    }

    /** @param stroke 테두리 색. 0 이면 없다 */
    private GradientDrawable round(int color, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(20));
        if (stroke != 0) d.setStroke(Math.max(1, px(2)), stroke);
        return d;
    }
}
