package io.github.gjaku1031.pocketop.pacesetter;

import java.util.ArrayList;
import java.util.List;

/**
 * 시험용 도는 주사율 (#408): 진짜 {@link ActualRefresh} 에 기준 화면·모드·박자 소식을 가짜로 넣는다. 박자 재기는 부른 세대만 적어 두고,
 * {@link #measured} 가 그 세대로 박자를 넣고 다 쟀다고 알린다.
 */
public final class FakeRefresh implements ActualRefresh.Beats {
    /** 기준 화면이 곧 걸린다 ({@code MonitorPacesetter.applying}) */
    public boolean coming;
    /** 안드로이드 13 아래처럼 못 잰다 */
    public boolean cannotMeasure;
    /** {@link #measure} 가 불린 세대 */
    public final List<Integer> measures = new ArrayList<>();
    public final ActualRefresh rate = new ActualRefresh(this, () -> coming);

    @Override public boolean canMeasure() { return !cannotMeasure; }
    @Override public void measure(int generation) { measures.add(generation); }

    /** 마지막으로 재기를 부른 세대 (없으면 -1) */
    public int lastMeasure() { return measures.isEmpty() ? -1 : measures.get(measures.size() - 1); }

    /** 모니터의 모드 (DisplayManager): 모드 주사율과 대체 주사율, 앱에 보이는 것은 모드와 같게 */
    public FakeRefresh display(float modeHz, float... alternativeHz) {
        rate.display(modeHz, alternativeHz, modeHz);
        return this;
    }

    /**
     * 기준 화면이 모니터로 걸려(그때 SF 모드 sfHz) 박자를 beatNs 로 다 쟀다. 이미 걸려 있었으면 다시 건 것처럼 한다
     * (운영도 다시 걸 때 거는 중(WORKING)을 거쳐 한 번 풀린다)
     */
    public void measured(long beatNs, double sfHz) {
        if (rate.onMonitor() && rate.sfHz() == sfHz && !rate.coming()) off();
        rate.pacesetter(true, sfHz);
        int gen = lastMeasure();
        if (gen < 0) throw new IllegalStateException("재기를 부르지 않았다");
        for (int i = 0; i < BeatMeter.MIN_BEATS; i++) rate.beat(gen, beatNs);
        rate.measured(gen);
    }

    /** 기준 화면이 모니터가 아니다 (풀림·무선 디버깅 꺼짐) */
    public void off() { rate.pacesetter(false, 0); }
}
