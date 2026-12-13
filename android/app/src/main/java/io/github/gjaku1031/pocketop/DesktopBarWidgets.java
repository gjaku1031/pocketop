package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import io.github.gjaku1031.pocketop.extension.Declared;
import io.github.gjaku1031.pocketop.extension.DeclaredWidgets;
import io.github.gjaku1031.pocketop.extension.ExtensionPress;
import io.github.gjaku1031.pocketop.guest.DesktopBarWidget;
import io.github.gjaku1031.pocketop.settings.DeckSettings;
import io.github.gjaku1031.pocketop.settings.SettingEffects;
import io.github.gjaku1031.pocketop.ui.DeckPaint;
import io.github.gjaku1031.pocketop.ui.WidgetChip;
import io.github.gjaku1031.pocketop.widget.BuiltinWidgets;
import io.github.gjaku1031.pocketop.widget.Widget;
import io.github.gjaku1031.pocketop.widget.WidgetEngine;
import io.github.gjaku1031.pocketop.widget.WidgetRows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 확장이 데스크탑 막대에 낸 위젯 (규격 3.6 의 {@code desktop-bar-*}, #144): 막대가 보이는 동안만 값을 읽어 칩으로 만든다. 파일에 쓰는 것은 {@link DesktopBarFeed}.
 * 막대가 보인다 = 모니터 화면이 있고, 데스크탑이 앞이고, 우리 막대 위젯이 배치에 있다. 차례와 켬·끔은 폰 덱의 위젯과 같은 배치({@link DeckSettings#WIDGETS})다.
 * 앱의 칩(연결·머신·사용량·카메라·마이크·시계, {@link BuiltinWidgets#BAR})도 같은 배치에서 켜고 끄고 옮긴다 (#159): 여기서는 차례만 낸다 ({@link #order}).
 * 앱에 든 원천은 폰 화면의 것이라 여기서는 "—" 로 보인다. 메인 스레드 전용
 */
final class DesktopBarWidgets {
    /** 막대 위젯이 배치에 있는지 다시 보는 간격: 사람이 막대에 위젯을 놓고 기다릴 만한 시간 */
    private static final long PLACED_MS = 15_000;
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
    private final WidgetEngine engine;
    /** 모니터 화면이 없으면 null. 아래 둘은 처음 생겼을 때 정해진다 */
    private Host host;
    private Context app;
    private Declared extensions;
    private boolean placed, queued;
    /** 막대에 보일 것의 id 를 차례대로, 앱의 칩까지. 모니터 화면이 생기기 전에는 처음 값 */
    private List<String> order = ids(BuiltinWidgets.BAR);
    private final Runnable look = this::look;
    /** 확장 목록을 읽은 스레드에서 온다 */
    private final Runnable declared = () -> h.post(this::arrange);
    private final Consumer<String> setting = key -> { if (key.equals(DeckSettings.WIDGETS) || key.equals(DeckSettings.LANGUAGE)) arrange(); };

    /** @param onChange 칩이 바뀌었다 */
    DesktopBarWidgets(Session session, Runnable onChange) {
        this.session = session;
        this.onChange = onChange;
        engine = GuestWidgets.engine(h, Map.of(), () -> host != null && host.desktopUp(), s -> changed());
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
    }

    private void arrange() {
        if (host == null) return;
        List<Widget> all = DeclaredWidgets.of(extensions), now = new ArrayList<>();
        all.removeIf(w -> !w.slot().bar() || !WidgetRows.fits(w));
        all.addAll(0, BuiltinWidgets.BAR);
        now.addAll(new DeckSettings(app).widgets().bar(all));
        order = ids(now);
        now.removeAll(BuiltinWidgets.BAR);
        engine.set(now);
        changed();
        h.removeCallbacks(look);
        if (!now.isEmpty()) look();
    }

    /** 보일 확장의 위젯이 있는 동안만 배치를 본다 */
    private void look() {
        IO.execute(() -> {
            boolean p = DesktopBarWidget.placed();
            h.post(() -> { placed = p; sync(); });
        });
        h.postDelayed(look, PLACED_MS);
    }

    /** 막대가 보이면 읽고 아니면 멈춘다. 모니터 앱이 바뀌면 부른다 */
    void sync() {
        if (host != null && placed && session.monitorApp() == MonitorApp.DESKTOP) engine.start(); else engine.stop();
    }

    /** 한 번에 여럿이 바뀌어도 막대는 한 번만 다시 쓴다 */
    private void changed() {
        if (queued) return;
        queued = true;
        h.post(() -> { queued = false; onChange.run(); });
    }

    List<String> order() { return order; }

    private static List<String> ids(List<Widget> widgets) { return widgets.stream().map(Widget::id).toList(); }

    List<WidgetChip> chips(DeckPaint measure) {
        List<WidgetChip> out = new ArrayList<>();
        for (WidgetEngine.Shown s : engine.shown()) if (s.stopped() || !s.value().hidden()) out.add(WidgetChip.of(measure, s, tap(s.widget()) != null));
        return out;
    }

    /** 배치 화면이 멈춘 까닭을 보이는 데 쓴다 */
    List<WidgetEngine.Shown> shown() { return engine.shown(); }

    boolean retry(String id) { return engine.retry(id); }

    /** 막대에서 칩을 눌렀다: 멈춘 것이면 한 번 더 돌리고, 아니면 확장이 적은 일을 한다 */
    void press(String id) {
        if (host == null || engine.retry(id)) return;
        for (WidgetEngine.Shown s : engine.shown()) {
            ExtensionPress p = s.widget().id().equals(id) ? tap(s.widget()) : null;
            if (p != null) host.tap(p);
        }
    }

    private ExtensionPress tap(Widget w) { return ExtensionPress.tap(extensions, w.id(), w.label() == null ? w.id() : w.label()); }
}
