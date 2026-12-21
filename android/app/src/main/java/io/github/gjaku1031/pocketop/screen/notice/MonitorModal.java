package io.github.gjaku1031.pocketop.screen.notice;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.notice.MonitorModalFlow;
import io.github.gjaku1031.pocketop.notice.MonitorModalRule;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.MonitorDraw;
import io.github.gjaku1031.pocketop.ui.Theme;

/**
 * 모니터 모달 (ADR-0038): 기다리는 요청을 모니터 가운데에 하나씩, 답이 필요 없는 잠깐 알림을 구석에 띄운다.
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
    private static final String TAG = "PocketopNotice";
    /** 버튼의 글 뒤에 붙는 키 이름 */
    private static final String KEY_YES = "⏎", KEY_NO = "Esc";

    /** 모니터 화면 쪽 */
    public interface Host {
        /**
         * 창이 뜨거나 닫혔다 (바뀔 때만): 떠 있는 동안 모니터 앱으로 가던 키와 마우스를 이쪽으로 돌린다
         *
         * @param up 뜨면 참
         */
        void shown(boolean up);
        /**
         * 앱의 화면이 포커스를 쥐고 있다: 키와 마우스가 {@link #key}·{@link #pointer} 로 올 수 있다. 바뀌면 {@link #focusChanged}
         *
         * @return 쥐고 있으면 참
         */
        boolean focused();
        /**
         * 폰 터미널이 열려 있어 키와 마우스가 모두 그쪽 것이다. 바뀌면 {@link #focusChanged}
         *
         * @return 열려 있으면 참
         */
        boolean phoneTerminal();
    }

    /** 모니터 화면에 넣을 층: 화면 전체를 덮지만 저는 그리지 않는다. 가운데의 창과 구석 알림이 그 자식이다 */
    public final FrameLayout layer;

    private final Context ctx;
    private final MonitorDraw draw;
    private final Notices notices;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MonitorModalFlow flow;
    private final MonitorModalRule rule;
    private final Runnable observer = () -> main.post(this::refresh);
    private final TextView corner;
    private final int[] spot = new int[2], origin = new int[2];
    private boolean started;
    private LinearLayout card;
    private TextView countView, noView, yesView;
    private LinearLayout buttons;
    /** 지금 창이 떠 있는 동안 받은 키 누름의 수 (닫힐 때 로그로: 그만큼이 모니터 앱으로 가지 않았다) */
    private int keys;
    /** 구석에 보일 잠깐 알림 (설정이 꺼져 있어도 기억한다: 켜면 남은 시간 동안 보인다) */
    private String cornerText;
    private boolean cornerWarn;

    /**
     * 모니터 모달을 만든다. 띄우기는 {@link #start} 부터다.
     *
     * @param monitor 모니터 화면의 Context (크기를 그 화면에서 읽는다)
     * @param n       프로세스의 알림 묶음
     * @param host    모니터 화면 쪽
     */
    public MonitorModal(Context monitor, AndroidNotices n, Host host) {
        this.ctx = monitor;
        this.draw = new MonitorDraw(monitor);
        this.notices = n.notices;
        this.host = host;
        flow = new MonitorModalFlow(notices, new MonitorModalFlow.Screen() {
            @Override public boolean enabled() { return true; }   // 모니터에도 늘 띄운다: 끄는 설정은 0.5.5 에 뺐다
            @Override public void open(MonitorModalRule.Card c) { openCard(c); }
            @Override public void count(String count) { showCount(count); }
            @Override public void close() { closeCard(); }
            @Override public void hold(boolean on) { host.shown(on); }
        });
        rule = flow.rule;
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

    /** 요청의 줄을 듣기 시작하고 기다리는 것을 띄운다 (모니터 화면이 뜰 때). 거듭 불러도 한 번이다. */
    public void start() {
        if (started) return;
        started = true;
        notices.addObserver(observer);
        flow.start(SystemClock.uptimeMillis());
    }

    /** 듣기를 그만두고 창과 구석 알림을 내린다 (모니터 화면이 내려갈 때). */
    public void stop() {
        started = false;
        notices.removeObserver(observer);
        flow.stop();
        corner.setVisibility(View.GONE);
    }

    /**
     * 창이 떠 있다
     *
     * @return 떠 있으면 참
     */
    public boolean up() { return flow.up(); }

    /** 앱의 화면이 포커스를 얻거나 잃었다 (폰의 비밀값 창이 가져간다). 폰 터미널이 열리거나 닫혔다 */
    public void focusChanged() {
        if (buttons != null) buttons.setVisibility(!host.phoneTerminal() && rule.buttons(host.focused()) ? View.VISIBLE : View.GONE);
    }

    /**
     * 지금 보이는 것 한 줄 (디버그): 요청의 종류와 차례, 구석 알림이 떠 있으면 corner
     *
     * @return 한 줄
     */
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
     * @param code  안드로이드 키코드
     * @param bare  수식키(Ctrl·Alt·Shift·⌘) 없이
     * @param first 반복이 아닌 첫 누름
     * @param at    그 누름의 때 (uptime ms)
     */
    public void key(int code, boolean bare, boolean first, long at) {
        if (first) keys++;
        flow.key(MonitorModalRule.keyOf(code, bare), first, at, SystemClock.uptimeMillis());
    }

    /**
     * 창이 떠 있는 동안 마우스 왼쪽 버튼의 누름과 뗌. (x, y) = Pocketop 커서의 자리 ({@link #layer} 좌표 = 모니터 px)
     *
     * @param x    커서 x (모니터 px)
     * @param y    커서 y (모니터 px)
     * @param down 누름이면 참, 뗌이면 거짓
     */
    public void pointer(float x, float y, boolean down) {
        MonitorModalRule.Side on = sideAt(x, y);
        long now = SystemClock.uptimeMillis();
        if (down) rule.press(on, now);
        else flow.release(on, now);
        paintPressed();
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
    private void refresh() { flow.refresh(SystemClock.uptimeMillis()); }

    private void openCard(MonitorModalRule.Card c) {
        card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(px(36), px(28), px(36), px(28));
        // 뒤의 화면을 어둡게 덮지 않는다 (화면 전체를 한 겹 더 섞게 된다). 테두리로 가른다
        card.setBackground(round(Theme.BASE, Theme.OVERLAY0));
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
        layer.removeView(card);
        Log.i(TAG, "모니터 모달 닫힘: 그동안 받은 키 " + keys + "개");
        keys = 0;
        card = null;
        countView = noView = yesView = null;
        buttons = null;
    }

    // ================= 구석 알림 =================
    /**
     * 답이 필요 없는 잠깐 알림 (머리줄의 잠깐 알림과 같은 것). 수명은 부르는 쪽이 센다: 끝나면 null 로 부른다.
     * @param text 보일 글, 내리려면 null
     * @param warn 실패·경고
     */
    public void corner(String text, boolean warn) {
        cornerText = text;
        cornerWarn = warn;
        showCorner();
    }

    private void showCorner() {
        boolean show = started && cornerText != null;
        if (show) {
            corner.setText(cornerText);
            corner.setTextColor(cornerWarn ? Theme.YELLOW : Theme.TEXT);
            corner.setBackground(round(Theme.BASE, cornerWarn ? Theme.YELLOW : Theme.OVERLAY0));
        }
        corner.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    // ================= 그리기 =================
    private int px(float v) { return draw.px(v); }

    private TextView text(String s, float size, int color, boolean bold) { return draw.text(s, size, color, bold); }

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
    private GradientDrawable round(int color, int stroke) { return draw.round(color, stroke); }
}
