package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import io.github.gjaku1031.pocketop.extension.Declared;
import io.github.gjaku1031.pocketop.extension.DeclaredWidgets;
import io.github.gjaku1031.pocketop.extension.ExtensionPress;
import io.github.gjaku1031.pocketop.guest.DesktopBarWidget;
import io.github.gjaku1031.pocketop.guest.DesktopTerminal;
import io.github.gjaku1031.pocketop.settings.DeckSettings;
import io.github.gjaku1031.pocketop.settings.SettingEffects;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.ui.DeckPaint;
import io.github.gjaku1031.pocketop.ui.DeskCard;
import io.github.gjaku1031.pocketop.ui.DesktopBar;
import io.github.gjaku1031.pocketop.ui.WidgetChip;
import io.github.gjaku1031.pocketop.widget.BuiltinWidgets;
import io.github.gjaku1031.pocketop.widget.Widget;
import io.github.gjaku1031.pocketop.widget.WidgetEngine;
import io.github.gjaku1031.pocketop.widget.WidgetLayout;
import io.github.gjaku1031.pocketop.widget.WidgetRows;
import io.github.gjaku1031.pocketop.widget.WidgetValue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * 데스크탑에 보이는 위젯 (규격 3.6): 확장이 막대에 낸 칩({@code desktop-bar-*}, #144)과 바탕 위의 카드({@code desktop}, #160). 보이는 동안만 값을 읽는다.
 * 파일에 쓰는 것은 {@link DesktopBarFeed}.
 * 막대가 보인다 = 모니터 화면이 있고, 데스크탑이 앞이고, 우리 막대 위젯이 배치에 있다. 바탕은 거기에 더해 창이 다 가리지 않았다: 창은 게스트의 위젯이 보고
 * 알리고({@link #deskSeen}), 바탕에 깔린 터미널은 여기서 본다 ({@link DesktopTerminal}). 막대와 바탕은 따로 쉬므로 엔진도 따로다. 차례와 켬·끔은 폰 덱의 위젯과 같은 배치({@link DeckSettings#WIDGETS})다.
 * 앱의 칩(연결·머신·사용량·카메라·마이크·시계, {@link BuiltinWidgets#BAR})도 같은 배치에서 켜고 끄고 옮긴다 (#159): 여기서는 차례만 낸다 ({@link #order}).
 * 앱에 든 원천은 폰 덱과 함께 쓴다 ({@link WidgetSources}). 메인 스레드 전용
 */
final class DesktopBarWidgets {
    /** 막대 위젯이 배치에 있는지 다시 보는 간격: 사람이 막대에 위젯을 놓고 기다릴 만한 시간 */
    private static final long PLACED_MS = 15_000;
    /** 바탕의 값을 파일에 쓰는 가장 짧은 간격: 폰 사용량은 2초마다 오는데, 쓸 때마다 데스크탑이 다시 그린다 (기획서 9.1 의 5초) */
    private static final long DESK_MS = Widget.MIN_EVERY_SEC * 1000L;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "deck-bar-placed");
        t.setDaemon(true);
        return t;
    });

    /** 모니터 화면의 것 */
    interface Host {
        boolean desktopUp();
        void tap(ExtensionPress p);
    }

    private final Session session;
    private final Runnable onChange;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final WidgetEngine engine, desk;
    /** 모니터 화면이 없으면 null. 아래 둘은 처음 생겼을 때 정해진다 */
    private Host host;
    private Context app;
    private Declared extensions;
    private DesktopBarWidget.Where placed = new DesktopBarWidget.Where(false, false);
    private boolean queued;
    /** 바탕이 창에 다 가려지지 않았다 (게스트의 위젯이 알린다), 바탕에 깔린 터미널이 있다 */
    private boolean seen = true, terminal;
    /** 바탕의 값을 마지막으로 쓴 때, 그 다음 쓰기를 기다린다 */
    private long deskAt;
    private boolean deskWaits;
    private final Runnable deskLater = this::deskNow;
    private boolean deskOn;
    /** 바탕에 쓴 값과, 보이기 시작한 뒤로 값이 온 위젯 (처음 온 값은 기다리지 않고 쓴다) */
    private List<WidgetEngine.Shown> cards = List.of();
    private final Set<String> drawn = new HashSet<>();
    /** 막대에 보일 것의 id 를 차례대로, 앱의 칩까지. 모니터 화면이 생기기 전에는 처음 값 */
    private List<String> order = BuiltinWidgets.ids(BuiltinWidgets.BAR);
    private final Runnable look = this::look;
    /** 확장 목록을 읽은 스레드에서 온다 */
    private final Runnable declared = () -> h.post(this::arrange);
    private final Consumer<String> setting = key -> { if (key.equals(DeckSettings.WIDGETS) || key.equals(DeckSettings.LANGUAGE)) arrange(); };

    /** @param onChange 칩이 바뀌었다 */
    DesktopBarWidgets(Session session, Runnable onChange) {
        this.session = session;
        this.onChange = onChange;
        // 원천은 보일 때 연다: 여기서는 아직 앱의 Context 가 없다
        Map<String, WidgetEngine.Source> sources = new HashMap<>();
        for (String name : List.of(BuiltinWidgets.CLOCK, BuiltinWidgets.BATTERY, BuiltinWidgets.PHONE_USAGE, BuiltinWidgets.PANES))
            sources.put(name, out -> WidgetSources.of(app, session).all().get(name).open(out));
        engine = GuestWidgets.engine(h, sources, () -> host != null && host.desktopUp(), s -> changed());
        desk = GuestWidgets.engine(h, sources, () -> host != null && host.desktopUp(), this::deskChanged);
    }

    void start(Context app, Host host) {
        boolean first = this.host == null;
        this.host = host;
        if (!first) return;
        this.app = app;
        extensions = ((DeckApp) app).declared();
        extensions.addObserver(declared);
        SettingEffects.of(app).addObserver(setting);
        arrange();
    }

    void stop() {
        if (host == null) return;
        host = null;
        extensions.removeObserver(declared);
        SettingEffects.of(app).removeObserver(setting);
        h.removeCallbacks(look);
        engine.stop();
        desk.stop();
        deskOn = false;
    }

    private void arrange() {
        if (host == null) return;
        List<Widget> all = DeclaredWidgets.of(extensions), now = new ArrayList<>();
        all.removeIf(w -> !WidgetRows.fits(w));
        all.addAll(0, BuiltinWidgets.DESK);
        all.addAll(0, BuiltinWidgets.BAR);
        WidgetLayout layout = new DeckSettings(app).widgets();
        now.addAll(layout.bar(all.stream().filter(w -> w.slot().bar()).collect(Collectors.toList())));
        order = BuiltinWidgets.ids(now);
        now.removeAll(BuiltinWidgets.BAR);
        engine.set(now);
        desk.set(layout.shown(Widget.Slot.DESKTOP, all));
        deskNow();
        changed();
        look();
    }

    /** 어디에 놓였고 바탕이 터미널에 가렸는지. 데스크탑이 앞이고 볼 것이 있는 동안만 본다 */
    private void look() {
        h.removeCallbacks(look);
        sync();
        if (!front()) return;
        IO.execute(() -> {
            DesktopBarWidget.Where p = DesktopBarWidget.where();
            boolean t = p.desk() && DesktopTerminal.running();
            h.post(() -> {
                boolean moved = !p.equals(placed);
                placed = p;
                terminal = t;
                sync();
                if (moved) changed();
            });
        });
        h.postDelayed(look, PLACED_MS);
    }

    private boolean front() { return host != null && session.monitorApp() == MonitorApp.DESKTOP; }

    /** 우리 막대 위젯이 보인다: 모니터에 데스크탑이 떠서 앞에 있고 막대에 놓여 있다 */
    boolean barUp() { return front() && placed.bar() && host.desktopUp(); }

    /** 모니터 앱이 바뀌었다 */
    void frontChanged() { look(); }

    /** 바탕이 보이기 시작했거나 창에 다 가려졌다 ({@link DesktopBarLink}) */
    void deskSeen(boolean now) {
        if (seen == now) return;
        seen = now;
        sync();
        changed();
    }

    /** 보이면 읽고 아니면 멈춘다 */
    private void sync() {
        if (front() && placed.bar()) engine.start(); else engine.stop();
        boolean on = front() && placed.desk() && seen && !terminal;
        if (on && !deskOn) drawn.clear();
        deskOn = on;
        if (on) desk.start(); else desk.stop();
    }

    private void deskChanged(WidgetEngine.Shown s) {
        boolean first = s.value() != WidgetValue.NONE && drawn.add(s.widget().id());
        long wait = first || s.stopped() ? 0 : deskAt + DESK_MS - SystemClock.elapsedRealtime();
        if (wait <= 0) { deskNow(); return; }
        if (deskWaits) return;
        deskWaits = true;
        h.postDelayed(deskLater, wait);
    }

    private void deskNow() {
        h.removeCallbacks(deskLater);
        deskWaits = false;
        deskAt = SystemClock.elapsedRealtime();
        cards = desk.shown();
        if (placed.desk()) changed();
    }

    /** 바탕에 놓이지 않았으면 null */
    DesktopBar.Desk desk(DeckPaint measure) {
        if (!placed.desk()) return null;
        List<DeskCard> out = new ArrayList<>();
        for (WidgetEngine.Shown s : cards) if (s.stopped() || !s.value().hidden()) out.add(DeskCard.of(measure, s, tap(s.widget()) != null));
        if (out.isEmpty()) out.add(DeskCard.empty(measure));
        return new DesktopBar.Desk(seen, out);
    }

    /** 디버그: 바탕의 위젯이 도는지와 쉬는 까닭 */
    @NotShown("디버그 인텐트의 답")
    String deskState() {
        return !placed.desk() ? "놓이지 않음" : !front() ? "쉼 (데스크탑이 뒤)" : terminal ? "쉼 (바탕 터미널이 덮음)" : !seen ? "쉼 (창이 덮음)" : "켬";
    }

    /** 한 번에 여럿이 바뀌어도 막대는 한 번만 다시 쓴다 */
    private void changed() {
        if (queued) return;
        queued = true;
        h.post(() -> { queued = false; onChange.run(); });
    }

    List<String> order() { return order; }

    List<WidgetChip> chips(DeckPaint measure) {
        List<WidgetChip> out = new ArrayList<>();
        for (WidgetEngine.Shown s : engine.shown()) if (s.stopped() || !s.value().hidden()) out.add(WidgetChip.of(measure, s, tap(s.widget()) != null));
        return out;
    }

    /** 배치 화면이 멈춘 까닭을 보이는 데 쓴다 */
    List<WidgetEngine.Shown> shown() {
        List<WidgetEngine.Shown> out = new ArrayList<>(engine.shown());
        out.addAll(desk.shown());
        return out;
    }

    boolean retry(String id) { return engine.retry(id) || desk.retry(id); }

    /** 막대나 바탕에서 눌렀다: 멈춘 것이면 한 번 더 돌리고, 아니면 확장이 적은 일을 한다 */
    void press(String id) {
        if (host == null || retry(id)) return;
        for (WidgetEngine.Shown s : shown()) {
            ExtensionPress p = s.widget().id().equals(id) ? tap(s.widget()) : null;
            if (p != null) host.tap(p);
        }
    }

    private ExtensionPress tap(Widget w) { return ExtensionPress.tap(extensions, w.id(), w.label() == null ? w.id() : w.label()); }
}
