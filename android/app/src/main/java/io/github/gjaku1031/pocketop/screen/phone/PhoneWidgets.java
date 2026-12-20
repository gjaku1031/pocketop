package io.github.gjaku1031.pocketop.screen.phone;

import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.PocketopApp;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notify.SideAlerts;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.SettingEffects;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.BatteryView;
import io.github.gjaku1031.pocketop.ui.TileGrid;
import io.github.gjaku1031.pocketop.ui.UsageView;
import io.github.gjaku1031.pocketop.usage.BatteryBadge;
import io.github.gjaku1031.pocketop.widget.BuiltinWidgets;
import io.github.gjaku1031.pocketop.widget.Widget;
import io.github.gjaku1031.pocketop.widget.WidgetEngine;
import io.github.gjaku1031.pocketop.widget.WidgetRows;
import io.github.gjaku1031.pocketop.widget.WidgetSources;
import io.github.gjaku1031.pocketop.widget.WidgetValue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 폰 화면의 위젯 (#42, ADR-0045): 정해진 구성({@link BuiltinWidgets})을 오른쪽 칸과 머리줄 끝에 놓고, 엔진이 낸 값을 그린다.
 * 오른쪽 칸은 설정의 스위치로 열고 닫기만 한다 ({@link PocketopSettings#SIDE_COLUMN}, ADR-0069).
 * 값을 언제 읽는지는 {@link WidgetEngine}, 앱에 든 원천은 {@link WidgetSources}. {@link PhoneScreen} 마다 하나, 메인 스레드 전용
 */
final class PhoneWidgets {
    /** 폰 화면 오른쪽 칸. 위젯이 많으면 넘친다: 스크롤로. 껐으면 ({@link PocketopSettings#SIDE_COLUMN}) 자리를 차지하지 않는다 */
    final ScrollView side;
    /** 머리줄의 오른쪽 끝. 위젯이 없으면 자리를 차지하지 않는다 */
    final LinearLayout top;
    final WidgetSources sources;

    private final PocketopActivity act;
    private final Typeface icons;
    private final LinearLayout column;
    private final WidgetEngine engine;
    /** 놓인 위젯의 id → 그리기 */
    private final Map<String, Consumer<WidgetEngine.Shown>> views = new HashMap<>();
    private List<Widget> placed = List.of();
    private Runnable beforeOff = () -> { };
    /** 폰 화면이 보인다 ({@link #start}~{@link #stop}): 알림 목록의 '몇 분 전' 을 그동안만 고친다 */
    private boolean running;
    private final Consumer<String> changed = key -> { if (key.equals(PocketopSettings.SIDE_COLUMN)) arrange(); };

    PhoneWidgets(PocketopActivity act, Session session, Typeface icons) {
        this.act = act;
        this.icons = icons;
        column = new LinearLayout(act);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(0, 18, 28, 20);
        side = new ScrollView(act);
        side.setFocusable(false);
        side.setVerticalScrollBarEnabled(false);
        side.addView(column);
        top = new LinearLayout(act);
        top.setGravity(Gravity.CENTER_VERTICAL);
        sources = WidgetSources.of(act, session);
        engine = new WidgetEngine(sources.all(), s -> {
            Consumer<WidgetEngine.Shown> v = views.get(s.widget().id());
            if (v != null) v.accept(s);
        });
        arrange();
    }

    /** 폰 화면이 보인다. 안 보이는 동안 열고 닫은 칸도 여기서 따라간다 */
    void start() {
        running = true;
        SettingEffects.of(act).addObserver(changed);
        arrange();
        engine.start();
    }

    void stop() {
        running = false;
        SettingEffects.of(act).removeObserver(changed);
        engine.stop();
    }

    /** 오른쪽 칸을 끄기 바로 전에 부른다: 그때 보이는 타일로 껐을 때의 자리를 정하는 것은 폰 화면이다 */
    void beforeOff(Runnable r) { beforeOff = r; }

    /** 오른쪽 칸을 보이거나 끈다 (#140) */
    void showSide(boolean on) {
        if (!on) beforeOff.run();
        act.settings.setSideColumn(on);
        SettingEffects.of(act).changed(PocketopSettings.SIDE_COLUMN);
    }

    private boolean sideShown() { return act.settings.sideColumn(); }

    /** 언어가 바뀌었다 */
    void relabel() {
        sources.tick();
        for (WidgetEngine.Shown s : engine.shown()) views.get(s.widget().id()).accept(s);
    }

    // ================= 놓기 =================
    private void arrange() {
        boolean shown = sideShown();
        side.setVisibility(shown ? View.VISIBLE : View.GONE);
        List<Widget> now = BuiltinWidgets.shown(shown);
        if (now.equals(placed)) return;
        placed = now;
        List<Widget> right = shown ? now : List.of(), head = shown ? List.of() : now;
        views.clear();
        column.removeAllViews();
        top.removeAllViews();
        boolean wide = false;
        for (List<Widget> row : WidgetRows.of(right)) {
            boolean first = column.getChildCount() == 0, was = wide;
            wide = WidgetRows.wide(row.get(0).shape());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            // 막대와 줄은 제 아래에 틈을 그린다: 잇따르면 붙이고, 글 줄과 만나는 곳만 띄운다
            lp.setMargins(0, first || wide && was ? 0 : 14, 0, 0);
            column.addView(wide ? panel(row.get(0)) : line(row), lp);
        }
        for (Widget w : head) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(24, 0, 0, 0);
            top.addView(small(w, 13), lp);
        }
        engine.set(now);
    }

    /** 글 하나와 그 끝의 작은 것들. 글이 없으면 작은 것들을 오른쪽 끝에 */
    private View line(List<Widget> row) {
        LinearLayout l = new LinearLayout(act);
        l.setGravity(Gravity.CENTER_VERTICAL);
        boolean text = row.get(0).shape() == Widget.Shape.TEXT;
        if (!text) l.addView(new View(act), new LinearLayout.LayoutParams(0, 0, 1f));
        for (int i = 0; i < row.size(); i++) {
            boolean lead = text && i == 0;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(lead ? 0 : LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, lead ? 1f : 0);
            lp.setMargins(i == 0 || text && i == 1 ? 0 : 18, 0, 0, 0);
            l.addView(lead ? text(row.get(i), 24) : small(row.get(i), 15), lp);
        }
        return l;
    }

    private View panel(Widget w) {
        if (w.source().equals(BuiltinWidgets.ALERTS)) return alerts(w);
        UsageView u = new UsageView(act);
        views.put(w.id(), s -> u.set(WidgetRows.bars(s), WidgetRows.lines(s)));
        u.setPadding(4, 0, 0, 0);
        return u;
    }

    // ================= 알림 목록 (#195) =================
    /** 오른쪽 칸의 알림 목록: 줄마다 누른다. 엔진의 값은 바뀐 때만 알리고 줄은 목록에서 읽는다. 몇 분 전인지는 분마다 고친다 */
    private View alerts(Widget w) {
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        Handler h = new Handler(Looper.getMainLooper());
        Runnable[] draw = {null};
        draw[0] = () -> {
            h.removeCallbacks(draw[0]);
            list.removeAllViews();
            SideAlerts all = ((PocketopApp) act.getApplicationContext()).sideAlerts();
            List<SideAlerts.Row> rows = all.rows();
            long now = System.currentTimeMillis();
            if (rows.isEmpty()) {
                TextView none = PhoneScreen.label(act, Texts.get(R.string.side_alerts_none), 14, TileGrid.SUB, false);
                none.setPadding(4, 6, 0, 0);
                list.addView(none);
                return;
            }
            for (SideAlerts.Row r : rows) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 4, 0, 4);
                list.addView(alertRow(all, r, now), lp);
            }
            if (running) h.postDelayed(draw[0], 60_000 - now % 60_000 + 50);
        };
        views.put(w.id(), s -> draw[0].run());
        draw[0].run();
        return list;
    }

    /** 한 줄: 에이전트(claude·codex)의 알림이면 마크 · 제목 / 글 · 몇 분 전 (예전 Pocketop), 아니면 보낸 쪽: 제목 / 글 · 몇 분 전. 누르면 줄이 빠진다 */
    private View alertRow(SideAlerts all, SideAlerts.Row r, long now) {
        SideAlerts.Alert a = r.alert();
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(14, 12, 18, 12);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(TileGrid.TILE);
        bg.setCornerRadius(18);
        row.setBackground(bg);
        boolean agent = AGENTS.contains(a.from());
        if (agent) row.addView(mark(a.from()), new LinearLayout.LayoutParams(56, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout text = new LinearLayout(act);
        text.setOrientation(LinearLayout.VERTICAL);
        String head = a.title().isEmpty() ? a.from() : agent ? a.title() : a.from() + ": " + a.title();
        text.addView(PhoneScreen.label(act, head, 15, TileGrid.TEXT, true));
        text.addView(PhoneScreen.label(act, a.text().replace('\n', ' ') + " · " + ago(SideAlerts.minutes(r.at(), now)), 12, TileGrid.SUB, false));
        row.addView(text, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.setFocusable(false);
        row.setOnClickListener(v -> {
            all.take(r.key());
            act.recapture();
        });
        return row;
    }

    /** 마크를 붙이는 보낸 쪽 */
    private static final java.util.Set<String> AGENTS = java.util.Set.of("claude", "codex");

    /** 에이전트 마크: Claude ✻ (Claude 주황), Codex 로고 글리프 (예전 Pocketop 의 PhoneAgents) */
    private TextView mark(String agent) {
        TextView m;
        if (agent.equals("claude")) m = PhoneScreen.label(act, "✻", 22, io.github.gjaku1031.pocketop.ui.Theme.CLAUDE, true);
        else { m = PhoneScreen.label(act, io.github.gjaku1031.pocketop.ui.Theme.I_OPENAI, 20, io.github.gjaku1031.pocketop.ui.Theme.CODEX, false); m.setTypeface(icons); }
        m.setGravity(Gravity.CENTER);
        return m;
    }

    private static String ago(long min) {
        if (min < 1) return Texts.get(R.string.side_alerts_now);
        if (min < 60) return Texts.get(R.string.side_alerts_minutes, (int) min);
        return min < 24 * 60 ? Texts.get(R.string.side_alerts_hours, (int) (min / 60)) : Texts.get(R.string.side_alerts_days, (int) (min / 60 / 24));
    }

    private View small(Widget w, float sp) {
        if (w.shape() != Widget.Shape.BATTERY) return text(w, sp);
        BatteryView b = new BatteryView(act);
        views.put(w.id(), s -> b.set(s.value().badge() == null ? BatteryBadge.HIDDEN : s.value().badge()));
        return b;
    }

    private View text(Widget w, float sp) {
        TextView t = PhoneScreen.label(act, "", sp, TileGrid.TEXT, true);
        views.put(w.id(), s -> t.setText(styled(s)));
        return t;
    }

    /** 글 한 줄: 이름(작고 흐리게) · 글 */
    private static CharSequence styled(WidgetEngine.Shown s) {
        WidgetValue v = s.value();
        SpannableStringBuilder b = new SpannableStringBuilder();
        if (s.widget().label() != null) add(b, s.widget().label() + "  ", new ForegroundColorSpan(TileGrid.SUB), new RelativeSizeSpan(0.6f));
        return add(b, v.text(), new ForegroundColorSpan(UsageView.color(v.tone())));
    }

    private static SpannableStringBuilder add(SpannableStringBuilder b, String text, Object... spans) {
        int at = b.length();
        b.append(text);
        for (Object x : spans) b.setSpan(x, at, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }

    // ================= 디버그 =================
    /**
     * 디버그 {@code gui "widget …"}: 놓인 위젯과 값, 오른쪽 칸 열고 닫기.
     *
     * @param command {@code widget} 뒤의 글
     * @return 답 한 줄
     */
    @NotShown("디버그 인텐트의 답")
    String debug(String command) {
        String[] a = command.trim().split("\\s+");
        if (a.length == 2 && a[0].equals("side") && a[1].matches("on|off")) showSide(a[1].equals("on"));
        else if (!command.isBlank()) return "쓰는 법: widget | widget side on|off";
        StringBuilder out = new StringBuilder("오른쪽 칸 " + (sideShown() ? "보임" : "꺼짐") + " —");
        for (WidgetEngine.Shown x : engine.shown()) out.append(' ').append(x.widget().id()).append(" '").append(x.value().text()).append("' |");
        return out.toString();
    }
}
