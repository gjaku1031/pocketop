package io.github.gjaku1031.pocketop;

import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.extension.Declared;
import io.github.gjaku1031.pocketop.extension.DeclaredWidgets;
import io.github.gjaku1031.pocketop.extension.ExtensionAlerts;
import io.github.gjaku1031.pocketop.extension.ExtensionPress;
import io.github.gjaku1031.pocketop.extension.ExtensionRun;
import io.github.gjaku1031.pocketop.extension.SideAlerts;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.SettingEffects;
import io.github.gjaku1031.pocketop.terminal.TerminalBackend;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.BatteryView;
import io.github.gjaku1031.pocketop.ui.GraphView;
import io.github.gjaku1031.pocketop.ui.Theme;
import io.github.gjaku1031.pocketop.ui.TileGrid;
import io.github.gjaku1031.pocketop.ui.UsageView;
import io.github.gjaku1031.pocketop.usage.BatteryBadge;
import io.github.gjaku1031.pocketop.widget.BuiltinWidgets;
import io.github.gjaku1031.pocketop.widget.Widget;
import io.github.gjaku1031.pocketop.widget.WidgetEngine;
import io.github.gjaku1031.pocketop.widget.WidgetLayout;
import io.github.gjaku1031.pocketop.widget.WidgetRows;
import io.github.gjaku1031.pocketop.widget.WidgetValue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * 폰 화면의 위젯 (#42, ADR-0045): 배치({@link PocketopSettings#WIDGETS})대로 오른쪽 칸과 머리줄 끝에 뷰를 놓고, 엔진이 낸 값을 그린다.
 * 값을 언제 읽는지는 {@link WidgetEngine}, 앱에 든 원천은 {@link WidgetSources}. {@link PhoneScreen} 마다 하나, 메인 스레드 전용
 */
final class PhoneWidgets {
    /** 폰 화면 오른쪽 칸. 위젯이 많으면 넘친다: 스크롤로. 껐으면 ({@link PocketopSettings#SIDE_COLUMN}) 자리를 차지하지 않는다 */
    final ScrollView side;
    /** 머리줄의 오른쪽 끝. 위젯이 없으면 자리를 차지하지 않는다 */
    final LinearLayout top;
    final WidgetSources sources;

    private final PocketopActivity act;
    private final Session session;
    private final Typeface icons;
    private final LinearLayout column;
    private final WidgetEngine engine;
    /** 놓인 위젯의 id → 그리기 */
    private final Map<String, Consumer<WidgetEngine.Shown>> views = new HashMap<>();
    /** 확장이 선언한 위젯과, 확장의 id → 보일 이름 */
    private List<Widget> declared = List.of();
    private Map<String, String> owners = Map.of();
    /** 디버그 {@code gui "widget try …"} 로 끼운 것. 없으면 null */
    private Widget trial;
    private List<Widget> placed = List.of();
    /** 배치 화면: 놓인 것이나 값이 바뀔 때마다 부른다 */
    private Runnable onChange = () -> { };
    private Runnable beforeOff = () -> { };
    /** 폰 화면이 보인다 ({@link #start}~{@link #stop}): 알림 목록의 '몇 분 전' 을 그동안만 고친다 */
    private boolean running;
    /** 지금 페이지가 화면 너비를 다 쓴다 (마켓, #170) */
    private boolean wholeWidth;
    private final Consumer<ExtensionPress> onTap;
    private final Declared extensions;
    /** 확장 목록을 읽은 스레드에서 온다 */
    private final Runnable declaredChanged;
    private final Consumer<String> changed = key -> { if (key.equals(PocketopSettings.WIDGETS) || key.equals(PocketopSettings.SIDE_COLUMN)) arrange(); };

    /** @param onTap 확장이 적은 누름 */
    PhoneWidgets(PocketopActivity act, Session session, Typeface icons, Consumer<ExtensionPress> onTap) {
        this.onTap = onTap;
        this.act = act;
        this.session = session;
        this.icons = icons;
        Handler h = new Handler(Looper.getMainLooper());
        extensions = ((PocketopApp) act.getApplicationContext()).declared();
        declaredChanged = () -> h.post(this::declare);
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
        engine = GuestWidgets.engine(h, sources.all(), this::guestUp, s -> {
            Consumer<WidgetEngine.Shown> v = views.get(s.widget().id());
            if (v != null) v.accept(s);
            onChange.run();
        });
        declare();
    }

    /** 폰 화면이 보인다. 안 보이는 동안 바뀐 배치도 여기서 따라간다 */
    void start() {
        running = true;
        SettingEffects.of(act).addObserver(changed);
        extensions.addObserver(declaredChanged);
        declare();
        engine.start();
    }

    void stop() {
        running = false;
        SettingEffects.of(act).removeObserver(changed);
        extensions.removeObserver(declaredChanged);
        engine.stop();
    }

    /** 확장이 선언한 위젯을 다시 놓는다 */
    private void declare() {
        declared = DeclaredWidgets.of(extensions);
        owners = DeclaredWidgets.names(extensions);
        // 처음 본 차례를 적어 둔다: 나중에 깐 것이 먼저 깐 것의 앞에 서지 않게 (규격 3.6 "깔면 맨 끝에"). 막대의 칩도 적어 둔다: 테마를 입은 동안
        // 사람이 끈 것을 '새로 생긴 것' 으로 보면 테마를 벗을 때 되돌아간다 (WidgetLayout.extendsFrom). 보이는 것은 그대로라 알리지 않는다
        List<Widget> all = BuiltinWidgets.own();
        all.addAll(declared);
        WidgetLayout now = act.settings.widgets(), known = now.with(all);
        if (!known.save().equals(now.save())) act.settings.setWidgets(known);
        arrange();
    }

    // ================= 배치 화면 (#120) =================
    void onChange(Runnable r) { onChange = r; }

    List<WidgetPlaces.Place> places() {
        List<WidgetEngine.Shown> shown = new ArrayList<>(engine.shown());
        shown.addAll(bar().shown());
        return WidgetPlaces.of(act.settings.sideColumn(), act.settings.widgets(), all(), shown, owners);
    }

    private DesktopBarWidgets bar() { return DesktopBarFeed.of(session).widgets; }

    /** 오른쪽 칸을 끄기 바로 전에 부른다: 그때 보이는 타일로 껐을 때의 자리를 정하는 것은 폰 화면이다 */
    void beforeOff(Runnable r) { beforeOff = r; }

    /** 오른쪽 칸을 보이거나 끈다 (#140). 배치는 건드리지 않아 다시 켜면 그대로다 */
    void showSide(boolean on) {
        if (!on) beforeOff.run();
        act.settings.setSideColumn(on);
        SettingEffects.of(act).changed(PocketopSettings.SIDE_COLUMN);
    }

    /**
     * 이 페이지가 보이는 동안 오른쪽 칸을 비켜 준다 (#170): 칸을 껐을 때와 같은 모습이고, 머리줄에 작은 시계와 배터리가 나온다.
     * 설정과 배치는 건드리지 않는다: 위젯 배치 화면과 타일의 자리는 그대로다
     */
    void wholeWidth(boolean on) {
        if (on == wholeWidth) return;
        wholeWidth = on;
        arrange();
    }

    private boolean sideShown() { return act.settings.sideColumn() && !wholeWidth; }

    void turn(String id, boolean on) { place(act.settings.widgets().with(all()).turn(id, on)); }

    /** @param dir -1 앞으로, 1 뒤로 */
    void move(String id, int dir) { place(act.settings.widgets().move(id, dir, all())); }

    /** 멈춘 위젯을 한 번 더 돌린다 */
    void retry(String id) { if (!engine.retry(id)) bar().retry(id); }

    /** 배치에 놓을 수 있는 위젯 모두. 잠깐 비켜 준 것({@link #wholeWidth})은 배치와 상관없다 */
    private List<Widget> all() { return all(act.settings.sideColumn()); }

    /** 그릴 수 있는 위젯 모두 */
    private List<Widget> all(boolean column) {
        List<Widget> more = new ArrayList<>(declared);
        if (trial != null) more.add(trial);
        List<Widget> all = BuiltinWidgets.offered(column, more);
        all.removeIf(w -> !WidgetRows.fits(w));
        return all;
    }

    /** 언어가 바뀌었다 */
    void relabel() {
        sources.tick();
        declare();   // 위젯의 이름도 기기 언어다
        for (WidgetEngine.Shown s : engine.shown()) views.get(s.widget().id()).accept(s);
    }

    // ================= 게스트 =================
    /** 우분투가 켜져 있나: 데스크탑이 떠 있거나 폰 터미널의 셸이 우분투에서 돈다 */
    private boolean guestUp() {
        TerminalBackend terminal = session.local();
        return act.desktopOpen() || terminal != null && terminal.inGuest();
    }

    // ================= 놓기 =================
    private void arrange() {
        WidgetLayout layout = act.settings.widgets();
        List<Widget> all = all(sideShown());
        side.setVisibility(sideShown() ? View.VISIBLE : View.GONE);
        List<Widget> right = layout.shown(Widget.Slot.PHONE_SIDE, all), head = layout.shown(Widget.Slot.PHONE_TOP, all);
        List<Widget> now = new ArrayList<>(right);
        now.addAll(head);
        if (now.equals(placed)) { onChange.run(); return; }   // 꺼진 것끼리의 차례는 여기 안 보이지만 배치 화면에는 보인다
        placed = now;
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
        onChange.run();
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
        if (w.source() instanceof Widget.Builtin b && b.name().equals(BuiltinWidgets.ALERTS)) return alerts(w);
        View v;
        if (w.shape() == Widget.Shape.GRAPH) {
            GraphView g = new GraphView(act);
            views.put(w.id(), s -> g.set(w.label() == null ? "" : w.label(), s.stopped() ? stopped() : s.value().text(),
                    UsageView.color(s.stopped() ? WidgetValue.Tone.WARN : s.value().tone()), s.history()));
            v = g;
        } else {
            UsageView u = new UsageView(act);
            views.put(w.id(), s -> u.set(WidgetRows.bars(s), WidgetRows.lines(s, stopped())));
            v = u;
        }
        v.setPadding(4, 0, 0, 0);
        return pressable(w, v);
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

    /** 한 줄: 에이전트의 알림이면 마크 · 제목 / 글 · 몇 분 전 (예전 Pocketop), 아니면 확장 이름: 제목 / 글 · 몇 분 전 */
    private View alertRow(SideAlerts all, SideAlerts.Row r, long now) {
        ExtensionAlerts.Alert a = r.alert();
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(14, 12, 18, 12);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(TileGrid.TILE);
        bg.setCornerRadius(18);
        row.setBackground(bg);
        if (a.agent() != null) row.addView(mark(a.agent()), new LinearLayout.LayoutParams(56, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout text = new LinearLayout(act);
        text.setOrientation(LinearLayout.VERTICAL);
        String head = a.agent() != null ? (a.title().isEmpty() ? a.name() : a.title()) : a.title().isEmpty() ? a.name() : a.name() + ": " + a.title();
        text.addView(PhoneScreen.label(act, head, 15, TileGrid.TEXT, true));
        text.addView(PhoneScreen.label(act, a.text().replace('\n', ' ') + " · " + ago(SideAlerts.minutes(r.at(), now)), 12, TileGrid.SUB, false));
        row.addView(text, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.setFocusable(false);
        row.setOnClickListener(v -> {
            SideAlerts.Row taken = all.take(r.key());
            if (taken != null && !taken.alert().open().isEmpty()) {
                String label = taken.alert().name();
                ((PocketopApp) act.getApplicationContext()).actions().press(ExtensionRun.open(taken.alert().ext(), taken.alert().open()),
                        () -> new Handler(Looper.getMainLooper()).post(() -> session.headline().toast(PhoneHeadline.Toast.INFO, label + ": " + Texts.get(R.string.home_extension_failed))));
            }
            act.recapture();
        });
        return row;
    }

    /** 에이전트 마크: Claude ✻ (Claude 주황), Codex 로고 글리프, 그 밖은 점 (예전 Pocketop 의 PhoneAgents) */
    private TextView mark(String agent) {
        TextView m;
        if (agent.equals("claude")) m = PhoneScreen.label(act, "✻", 22, Theme.CLAUDE, true);
        else if (agent.equals("codex")) { m = PhoneScreen.label(act, Theme.I_OPENAI, 20, Theme.CODEX, false); m.setTypeface(icons); }
        else m = PhoneScreen.label(act, "●", 14, TileGrid.SUB, false);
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
        return pressable(w, t);
    }

    /** 글·아이콘·칩 한 줄: 이름(작고 흐리게) · 아이콘 · 글. 멈췄으면 값 대신 경고 */
    private CharSequence styled(WidgetEngine.Shown s) {
        Widget.Shape shape = s.widget().shape();
        WidgetValue v = s.value();
        SpannableStringBuilder b = new SpannableStringBuilder();
        if (s.widget().label() != null) add(b, s.widget().label() + "  ", new ForegroundColorSpan(TileGrid.SUB), new RelativeSizeSpan(shape == Widget.Shape.TEXT ? 0.6f : 1f));
        ForegroundColorSpan color = new ForegroundColorSpan(UsageView.color(s.stopped() ? WidgetValue.Tone.WARN : v.tone()));
        if (s.stopped()) return shape == Widget.Shape.TEXT ? add(b, stopped(), color, new RelativeSizeSpan(0.6f)) : add(b, "!", color);
        boolean icon = shape != Widget.Shape.TEXT && v.icon() != null;
        if (icon) add(b, v.icon(), color, new TypefaceSpan(icons));
        if (shape != Widget.Shape.ICON || !icon) add(b, (icon ? " " : "") + v.text(), new ForegroundColorSpan(UsageView.color(v.tone())));
        return b;
    }

    private static SpannableStringBuilder add(SpannableStringBuilder b, String text, Object... spans) {
        int at = b.length();
        b.append(text);
        for (Object s : spans) b.setSpan(s, at, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }

    private static String stopped() { return Texts.get(R.string.widget_stopped); }

    /** 누르면 멈춘 명령을 한 번 더 돌리고, 멈추지 않았으면 확장이 적은 일을 한다 (규격 3.6 의 tap). 둘 다 없으면 누르지 못한다 */
    private View pressable(Widget w, View v) {
        ExtensionPress tap = ExtensionPress.tap(extensions, w.id(), w.label() == null ? w.id() : w.label());
        if (tap == null && !(w.source() instanceof Widget.Command)) return v;
        v.setOnClickListener(x -> {
            if (!engine.retry(w.id()) && tap != null) onTap.accept(tap);
            act.recapture();
        });
        v.setFocusable(false);
        return v;
    }

    // ================= 디버그 =================
    @NotShown("디버그 인텐트의 답")
    private static final String USAGE = "widget | widget first|before | widget on|off <id> | widget side on|off | widget try [top] <모양> <초> <명령…> | widget try off";

    /** 디버그 {@code gui "widget …"}: 놓인 위젯과 값, 배치 바꾸기, 게스트 명령 하나를 위젯으로 끼워 보기 (확장 없이 실기에서) */
    @NotShown("디버그 인텐트의 답")
    String debug(String command) {
        List<String> a = Arrays.asList(command.trim().split("\\s+"));
        switch (a.get(0)) {
            case "": break;
            case "first": place(WidgetLayout.FIRST); break;
            case "before": place(WidgetLayout.BEFORE_WIDGETS); break;
            case "on": case "off":
                if (a.size() != 2 || !WidgetLayout.valid(a.get(1))) return "쓰는 법: " + USAGE;
                place(act.settings.widgets().turn(a.get(1), a.get(0).equals("on")));
                break;
            case "side":
                if (a.size() != 2 || !a.get(1).matches("on|off")) return "쓰는 법: " + USAGE;
                showSide(a.get(1).equals("on"));
                break;
            case "try":
                try { trial = a.size() == 2 && a.get(1).equals("off") ? null : trial(a.subList(1, a.size())); }
                catch (IllegalArgumentException | IndexOutOfBoundsException e) { return "쓰는 법: " + USAGE; }
                arrange();
                break;
            default: return "쓰는 법: " + USAGE;
        }
        return "우분투 " + (guestUp() ? "켜짐" : "꺼짐") + ", 오른쪽 칸 " + (sideShown() ? "보임" : act.settings.sideColumn() ? "비켜 줌" : "꺼짐") + " — " + engine.shown().stream()
                .map(s -> s.widget().id() + " " + s.widget().shape() + " '" + s.value().text() + "'" + (s.stopped() ? " 멈춤(" + s.why() + ")" : "")).collect(Collectors.joining(" | "));
    }

    private void place(WidgetLayout layout) {
        act.settings.setWidgets(layout);
        SettingEffects.of(act).changed(PocketopSettings.WIDGETS);
    }

    private static Widget trial(List<String> a) {
        boolean top = a.get(0).equals("top");
        List<String> b = top ? a.subList(1, a.size()) : a;
        return new Widget("debug/try", top ? Widget.Slot.PHONE_TOP : Widget.Slot.PHONE_SIDE, Widget.Shape.valueOf(b.get(0).toUpperCase(Locale.ROOT)), "try",
                new Widget.Command(b.subList(2, b.size()), Integer.parseInt(b.get(1)), Map.of()));
    }
}
