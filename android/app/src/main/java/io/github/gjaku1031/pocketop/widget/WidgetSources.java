package io.github.gjaku1031.pocketop.widget;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.session.TimeZoneWatch;
import io.github.gjaku1031.pocketop.notify.SideAlerts;
import io.github.gjaku1031.pocketop.moonlight.StreamUsage;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.usage.Battery;
import io.github.gjaku1031.pocketop.usage.BatteryBadge;
import io.github.gjaku1031.pocketop.usage.UsageSampler;
import io.github.gjaku1031.pocketop.usage.UsageSnapshot;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 앱에 든 위젯 원천 ({@link BuiltinWidgets}): 시계, 배터리, 폰 사용량, 알림 목록. 그 값을 쓰는 위젯이 보이는 동안만 엔진이 열어 둔다.
 * 폰 화면 상태 묶음 밖에서 따로 돈다 (2초마다 묶음을 다시 모으지 않게). 프로세스에 하나이고 폰 화면의 엔진들이 함께 쓴다
 * ({@link SharedSources}). 메인 스레드 전용
 */
@NotShown("디버그 인텐트의 답과 로그")
public final class WidgetSources {
    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다 (of 가 getApplicationContext 로 바꿔 넣는다)
    private static WidgetSources instance;

    /**
     * 이 프로세스의 것 (처음 부를 때 만든다)
     *
     * @param c       아무 Context (앱 Context 로 바꿔 쥔다)
     * @param session 모니터 앱이 문라이트인지와 스트림 값을 묻는 곳
     * @return 프로세스에 하나인 것 (두 번째부터는 인자를 보지 않는다)
     */
    public static WidgetSources of(Context c, Session session) {
        if (instance == null) instance = new WidgetSources(c.getApplicationContext(), session);
        return instance;
    }

    private final Context app;
    private final Session session;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Map<String, WidgetEngine.Source> all = SharedSources.of(Map.of(BuiltinWidgets.CLOCK, this::openClock, BuiltinWidgets.BATTERY, this::openBattery,
            BuiltinWidgets.PHONE_USAGE, this::openUsage, BuiltinWidgets.ALERTS, this::openAlerts));

    private final UsageSampler sampler;
    /** 열려 있는 원천이 값을 내는 곳. 닫혔으면 null */
    private Consumer<WidgetValue> clock, battery, usage;
    private Battery power;
    private UsageSnapshot snapshot;
    /** 디버그 {@code debug usage battery …} 로 끼운 가짜 배터리. null 이면 진짜 */
    private Battery fake;
    /** 디버그 {@code debug usage off} 로 껐다 (모으기를 켜고 끄며 모니터 박자를 견줄 때) */
    private boolean off;

    private WidgetSources(Context app, Session session) {
        this.app = app;
        this.session = session;
        sampler = new UsageSampler(app, s -> { snapshot = s; drawUsage(); });
    }

    /**
     * 앱에 든 원천들 (나눠 쓰는 꺼풀을 씌운 것). 위젯 엔진에 넘긴다.
     *
     * @return 원천의 이름 → 원천
     */
    public Map<String, WidgetEngine.Source> all() { return all; }

    // ================= 시계 =================
    private Runnable openClock(Consumer<WidgetValue> out) {
        clock = out;
        Runnable[] tick = {null};
        tick[0] = () -> {
            tick();
            h.removeCallbacks(tick[0]);
            h.postDelayed(tick[0], 60_000 - System.currentTimeMillis() % 60_000 + 50);
        };
        tick[0].run();
        Runnable zoneOff = TimeZoneWatch.on(app, tick[0]);
        return () -> { clock = null; h.removeCallbacks(tick[0]); zoneOff.run(); };
    }

    /** 지금 시각을 낸다. 언어가 바뀌었을 때도 */
    public void tick() { if (clock != null) clock.accept(WidgetValue.text(SideClock.format(System.currentTimeMillis()))); }

    // ================= 배터리 =================
    private Runnable openBattery(Consumer<WidgetValue> out) {
        battery = out;
        Runnable unwatch = Battery.watch(app, b -> { power = b; drawBattery(); });
        return () -> { battery = null; unwatch.run(); };
    }

    private Battery shownBattery() { return fake != null ? fake : power; }

    private void drawBattery() {
        Battery b = shownBattery();
        if (battery == null || b == null) return;
        BatteryBadge badge = BatteryBadge.of(b.pct(), b.charge());
        battery.accept(!badge.visible() ? WidgetValue.NONE : new WidgetValue(badge.number() + "%", badge.level(),
                badge.low() ? WidgetValue.Tone.BAD : WidgetValue.Tone.NORMAL, List.of(), List.of(), badge));
    }

    // ================= 폰 사용량 =================
    private Runnable openUsage(Consumer<WidgetValue> out) {
        usage = out;
        if (!off) sampler.start();
        return () -> { usage = null; sampler.stop(); };
    }

    private void drawUsage() { if (usage != null) usage.accept(WidgetValue.panel(UsageRows.meters(snapshot), UsageRows.of(snapshot, stream()))); }

    /** 문라이트가 모니터에 떠 있고 영상을 받는 동안만 스트림 수 (아니면 null) */
    private StreamUsage stream() { return session.monitorApp() == MonitorApp.MOONLIGHT ? session.moonlight().usage() : null; }

    // ================= 알림 목록 =================
    /** 줄이 바뀌면 값을 낸다. 줄을 그리는 것은 {@code PhoneWidgets} 가 목록에서 직접 한다: 값은 바뀐 때를 알리는 것이다 */
    private Runnable openAlerts(Consumer<WidgetValue> out) {
        SideAlerts list = SideAlerts.get();
        Runnable draw = () -> {
            List<WidgetValue.Line> lines = new java.util.ArrayList<>();
            for (SideAlerts.Row r : list.rows()) lines.add(new WidgetValue.Line(r.alert().title(), r.alert().text(), WidgetValue.Tone.NORMAL, "", WidgetValue.Tone.MUTED));
            out.accept(WidgetValue.panel(List.of(), lines));
        };
        Runnable changed = () -> h.post(draw);
        list.addObserver(changed);
        draw.run();
        return () -> list.removeObserver(changed);
    }

    // ================= 디버그 =================
    private static final String USAGE = "usage [on|off] | usage battery <%> charging|full|plugged|protected|battery | usage battery off";

    /**
     * 디버그 {@code debug usage [on|off]}: 빈 값이면 지금 값들을 한 줄로 (dumpsys 와 견줄 때). 위젯이 꺼져 있으면 마지막으로 읽은 값이다.
     * off·on 은 모으기·셸을 멈추고 다시 켠다 (모니터 박자를 견줄 때, 보이는 줄은 그대로 남는다). 앱을 다시 띄우면 켬.
     * {@code battery <%> charging|full|plugged|protected|battery} 는 배터리 위젯을 가짜 값으로 (실기: '충전 안 됨' 아이콘),
     * {@code battery off} 는 진짜 값으로
     *
     * @param command {@code usage} 뒤의 글
     * @return 답 한 줄
     */
    public String debug(String command) {
        String c = command.trim();
        if (c.equals("battery") || c.startsWith("battery ")) return fakeBattery(c.substring("battery".length()).trim());
        switch (c) {
            case "": return line();
            case "off":
                off = true;
                sampler.stop();
                return "끔 (모으기·셸 멈춤)";
            case "on":
                off = false;
                if (usage != null) sampler.start();
                return "켬" + (usage != null ? "" : " (사용량 위젯이 보이면 모으기 시작)");
            default: return "쓰는 법: " + USAGE;
        }
    }

    private String fakeBattery(String args) {
        String[] a = args.split("\\s+");
        if (a[0].equals("off")) {
            fake = null;
        } else {
            Battery.Charge ch = a.length == 2 ? charge(a[1]) : null;
            int pct;
            try { pct = Integer.parseInt(a[0]); } catch (NumberFormatException e) { pct = -2; }
            if (ch == null || pct < -1 || pct > 100) return "쓰는 법: " + USAGE;
            fake = new Battery(pct, ch, -1, -1, null);
        }
        drawBattery();
        BatteryBadge b = badge();
        return "배터리: " + (fake == null ? "진짜 값" : "가짜 " + fake.pct() + "% " + fake.charge())
                + " — " + (b.visible() ? b.number() + (b.low() ? "(빨강)" : "") + " · 옆 " + b.glyph() : "숨김");
    }

    private static Battery.Charge charge(String s) {
        switch (s) {
            case "charging": return Battery.Charge.CHARGING;
            case "full": return Battery.Charge.FULL;
            case "plugged": return Battery.Charge.PLUGGED_IDLE;
            case "protected": return Battery.Charge.PROTECTED;
            case "battery": return Battery.Charge.BATTERY;
            default: return null;
        }
    }

    private BatteryBadge badge() {
        Battery b = shownBattery();
        return b == null ? BatteryBadge.HIDDEN : BatteryBadge.of(b.pct(), b.charge());
    }

    private String line() {
        if (snapshot == null) return "아직 표본 없음 (사용량 위젯이 보이는 동안 " + UsageSampler.PERIOD_MS / 1000 + "초마다)";
        UsageSnapshot s = snapshot;
        StringBuilder sb = new StringBuilder();
        for (WidgetValue.Bar m : UsageRows.meters(s)) {
            if (sb.length() > 0) sb.append(" | ");
            sb.append(m.label()).append(' ').append(m.text());
        }
        for (WidgetValue.Line r : UsageRows.of(s, stream())) {
            sb.append(" | ").append(r.label().isEmpty() ? "" : r.label() + " ").append(r.value());
            if (!r.note().isEmpty()) sb.append(" (").append(r.note()).append(')');
        }
        BatteryBadge b = badge();
        sb.append(" | 배터리 ").append(b.visible() ? b.number() + " · 옆 " + b.glyph() : "숨김");
        Battery p = power != null ? power : new Battery(-1, Battery.Charge.UNKNOWN, -1, -1, null);
        sb.append(String.format(Locale.US, " || 원값 cpu %.1f/%.1f gpu %.1f/%.1f mem %d/%d ubuntu %d kB ap %.1f skin %.1f 열 %d 배터리 %d%% %s 보호 %d 한도 %d 전류 %s",
                s.phoneCpu, s.pocketopCpu, s.phoneGpu, s.pocketopGpu, s.memUsedKb, s.memTotalKb, s.ubuntuKb, s.apC, s.skinC, s.thermalStatus,
                p.pct(), p.charge(), p.protect(), p.threshold(), p.currentMa() == null ? "?" : p.currentMa() + "mA"));
        if (fake != null) sb.append(" (배터리 아이콘은 가짜 값)");
        return sb.toString();
    }
}
