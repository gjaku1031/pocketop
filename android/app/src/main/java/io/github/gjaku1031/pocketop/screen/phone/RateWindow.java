package io.github.gjaku1031.pocketop.screen.phone;

import java.util.ArrayList;
import java.util.List;

/**
 * 주사율 창이 보일 것: 열려 있는 동안 모니터 요약을 받아, 보이는 것이 달라질 때만 새로 그릴 것을 낸다.
 * 모니터를 뺀 동안은 줄을 남기고 '지금' 만 뗀다: 다시 꽂는 것이 고른 값을 거는 길이라, 그사이 목록이 비면 안 된다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 그리는 쪽은 {@code PhoneScreen}.
 */
final class RateWindow {
    /**
     * 주사율 창에 보일 것.
     *
     * @param rates       모니터가 알린 주사율들
     * @param canPick     고를 수 있는가
     * @param pickMissing 고른 값을 이 모니터가 알리지 않는다
     */
    public record View(List<MonitorSummary.Rate> rates, boolean canPick, boolean pickMissing) { }

    /** 지금 보이는 것 (null = 닫힘) */
    private View shown;

    View open(MonitorSummary now) {
        shown = null;
        return shown = view(now);
    }

    /** 새로 그릴 것. 닫혀 있거나 그대로면 null */
    View changed(MonitorSummary now) {
        if (shown == null) return null;
        View v = view(now);
        if (v.equals(shown)) return null;
        return shown = v;
    }

    void close() { shown = null; }

    private View view(MonitorSummary now) {
        if (shown != null && !now.connected()) {
            List<MonitorSummary.Rate> kept = new ArrayList<>();
            for (MonitorSummary.Rate r : shown.rates) kept.add(new MonitorSummary.Rate(r.hz(), false, r.hz() == now.picked()));
            return new View(kept, now.canPick(), false);
        }
        return new View(now.rateList(), now.canPick(), now.pickMissing());
    }
}
