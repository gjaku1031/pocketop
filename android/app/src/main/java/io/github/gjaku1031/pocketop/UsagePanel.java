package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.moonlight.StreamUsage;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.ui.BatteryView;
import io.github.gjaku1031.pocketop.ui.UsageView;
import io.github.gjaku1031.pocketop.usage.BatteryBadge;
import io.github.gjaku1031.pocketop.usage.UsageRows;
import io.github.gjaku1031.pocketop.usage.UsageSampler;
import io.github.gjaku1031.pocketop.usage.UsageSnapshot;

import java.util.Locale;

/**
 * 폰 덱 오른쪽 칸의 폰 사용량 패널 (#283) 과 시계 줄 끝의 배터리 (#464): 폰 쪽 표본({@link UsageSampler}) 하나로 둘을 그린다.
 * 패널 = CPU·GPU·메모리 막대 한 줄 + 온도 + 문라이트면 스트림(디코더·자체 페이서의 {@link StreamUsage}, fps 포함).
 * 모니터 줄(fps·끊김)은 #464 에서 뺐다. 폰 덱 상태 묶음 밖에서 따로 그린다 (2초마다: 묶음을 다시 모으지 않게, #464 메인 결정).
 * Activity 마다 하나 ({@link PhoneDeck} 가 쥔다), 메인 스레드 전용.
 */
@NotShown("디버그 인텐트의 답과 로그")
final class UsagePanel implements UsageSampler.Listener {
    final UsageView view;

    private final Session session;
    private final BatteryView battery;
    private final UsageSampler sampler;
    private UsageSnapshot snapshot;
    /** 디버그 {@code gui "usage battery …"} 로 끼운 가짜 배터리 % 와 충전 상태 (null = 진짜) */
    private Integer fakePct;
    private UsageSnapshot.Charge fakeCharge;
    /** 폰 덱이 보이는 중 / 디버그 {@code gui "usage off"} 로 껐다 (패널 켬·끔으로 모니터 박자를 견줄 때) */
    private boolean visible, off;

    UsagePanel(DeckActivity act, Session session, BatteryView battery) {
        this.session = session;
        this.battery = battery;
        view = new UsageView(act);
        sampler = new UsageSampler(act, this);
    }

    /** 폰 덱이 보일 때만 모은다 */
    void start() {
        visible = true;
        if (!off) sampler.start();
    }

    void stop() {
        visible = false;
        sampler.stop();
    }

    @Override public void onUsage(UsageSnapshot s) {
        snapshot = s;
        view.set(UsageRows.meters(s), UsageRows.of(s, stream()));
        drawBattery();
    }

    /** 문라이트가 모니터에 떠 있고 영상을 받는 동안만 스트림 수 (아니면 null) */
    private StreamUsage stream() {
        return session.monitorApp() == MonitorApp.MOONLIGHT ? session.moonlight().usage() : null;
    }

    private void drawBattery() {
        if (fakePct != null) battery.set(BatteryBadge.of(fakePct, fakeCharge));
        else battery.set(snapshot == null ? BatteryBadge.HIDDEN : BatteryBadge.of(snapshot.batteryPct, snapshot.charge));
    }

    /**
     * 디버그 {@code gui "usage [on|off]"}: 빈 값이면 지금 보이는 줄들을 한 줄로 (값을 dumpsys 와 견줄 때).
     * off·on 은 모으기·셸을 멈추고 다시 켠다 (패널 켬·끔으로 모니터 박자를 견줄 때, 마지막 줄은 그대로 남는다). 앱을 다시 띄우면 켬.
     * {@code battery <%> charging|full|plugged|protected|battery} 는 시계 줄 끝 배터리를 가짜 값으로 (#464 실기: '충전 안 됨' 아이콘),
     * {@code battery off} 는 진짜 값으로
     */
    String debug(String command) {
        String c = command.trim();
        if (c.equals("battery") || c.startsWith("battery ")) return battery(c.substring("battery".length()).trim());
        switch (c) {
            case "": return line();
            case "off":
                off = true;
                sampler.stop();
                return "끔 (모으기·셸 멈춤)";
            case "on":
                off = false;
                if (visible) sampler.start();
                return "켬" + (visible ? "" : " (폰 덱이 보이면 모으기 시작)");
            default: return "쓰는 법: " + USAGE;
        }
    }

    static final String USAGE = "usage [on|off] | usage battery <%> charging|full|plugged|protected|battery | usage battery off";

    private String battery(String args) {
        String[] a = args.split("\\s+");
        if (a[0].equals("off")) {
            fakePct = null;
            fakeCharge = null;
        } else {
            UsageSnapshot.Charge ch = a.length == 2 ? charge(a[1]) : null;
            int pct;
            try { pct = Integer.parseInt(a[0]); } catch (NumberFormatException e) { pct = -2; }
            if (ch == null || pct < -1 || pct > 100) return "쓰는 법: " + USAGE;
            fakePct = pct;
            fakeCharge = ch;
        }
        drawBattery();
        BatteryBadge b = battery.badge();
        return "배터리: " + (fakePct == null ? "진짜 값" : "가짜 " + fakePct + "% " + fakeCharge)
                + " — " + (b.visible() ? b.number() + (b.low() ? "(빨강)" : "") + " · 옆 " + b.glyph() : "숨김");
    }

    private static UsageSnapshot.Charge charge(String s) {
        switch (s) {
            case "charging": return UsageSnapshot.Charge.CHARGING;
            case "full": return UsageSnapshot.Charge.FULL;
            case "plugged": return UsageSnapshot.Charge.PLUGGED_IDLE;
            case "protected": return UsageSnapshot.Charge.PROTECTED;
            case "battery": return UsageSnapshot.Charge.BATTERY;
            default: return null;
        }
    }

    private String line() {
        if (snapshot == null) return "아직 표본 없음 (폰 덱이 보이는 동안 " + UsageSampler.PERIOD_MS / 1000 + "초마다)";
        UsageSnapshot s = snapshot;
        StringBuilder sb = new StringBuilder();
        for (UsageRows.Meter m : UsageRows.meters(s)) {
            if (sb.length() > 0) sb.append(" | ");
            sb.append(m.label()).append(' ').append(m.text());
        }
        for (UsageRows.Row r : UsageRows.of(s, stream())) {
            sb.append(" | ").append(r.label().isEmpty() ? "" : r.label() + " ").append(r.value());
            if (!r.note().isEmpty()) sb.append(" (").append(r.note()).append(')');
        }
        BatteryBadge b = battery.badge();
        sb.append(" | 배터리 ").append(b.visible() ? b.number() + " · 옆 " + b.glyph() : "숨김");
        sb.append(String.format(Locale.US, " || 원값 cpu %.1f/%.1f gpu %.1f/%.1f mem %d/%d ubuntu %d kB ap %.1f skin %.1f 열 %d 배터리 %d%% %s 보호 %d 한도 %d 전류 %s",
                s.phoneCpu, s.deckCpu, s.phoneGpu, s.deckGpu, s.memUsedKb, s.memTotalKb, s.ubuntuKb, s.apC, s.skinC, s.thermalStatus,
                s.batteryPct, s.charge, s.protectBattery, s.protectThreshold, s.currentMa == null ? "?" : s.currentMa + "mA"));
        if (fakePct != null) sb.append(" (배터리 아이콘은 가짜 값)");
        return sb.toString();
    }
}
