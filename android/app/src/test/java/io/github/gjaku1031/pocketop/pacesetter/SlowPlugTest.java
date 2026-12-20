package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 60Hz 로 붙음 알림: 목표보다 낮게 붙은 꽂음을 한 번만 알리고, 다시 꽂아 이기거나 다시 꽂아도 소용없으면 알리지 않는다.
 */
class SlowPlugTest {
    /** 가짜 앱: 목표·모니터 주사율·알릴 곳이 있는지를 정하고 알린 것을 적는다 */
    private static final class FakeHost implements SlowPlug.Host {
        int target = 120;
        List<Integer> rates = List.of(60, 120, 144);
        boolean ui = true;
        final List<String> said = new ArrayList<>();

        @Override public int slowPlugTargetHz() { return target; }
        @Override public List<Integer> slowPlugRates() { return rates; }
        @Override public boolean slowPlugSaid(int nowHz, int targetHz) {
            if (!ui) return false;
            said.add(nowHz + "→" + targetHz);
            return true;
        }
    }

    private final FakeHost host = new FakeHost();
    private final SlowPlug plug = new SlowPlug(host);

    @Test void 목표보다_낮게_붙으면_한_번만_알린다() {
        assertEquals(false, plug.seen(7, 60));
        plug.seen(7, 60);
        plug.seen(7, 60);
        assertEquals(List.of("60→120"), host.said);
    }

    @Test void 주사율이_확인되기_전에는_기다린다() {
        plug.seen(7, 0);
        assertEquals(List.of(), host.said);
        plug.seen(7, 60);
        assertEquals(List.of("60→120"), host.said);
    }

    @Test void 목표로_붙으면_알리지_않고_그_꽂음은_끝이다() {
        plug.seen(7, 120);
        plug.seen(7, 60);   // 같은 꽂음에서 나중에 낮게 재도 (드문 박자) 다시 정하지 않는다
        assertEquals(List.of(), host.said);
    }

    @Test void 다시_꽂아_이기면_알리지_않는다() {
        plug.seen(7, 60);
        plug.seen(-1, 0);
        plug.seen(8, 120);
        assertEquals(List.of("60→120"), host.said);
    }

    @Test void 다시_꽂아_또_지면_또_알린다() {
        plug.seen(7, 60);
        plug.seen(-1, 0);
        plug.seen(8, 60);
        assertEquals(List.of("60→120", "60→120"), host.said);
    }

    @Test void 같은_화면_id_로_다시_붙어도_빠졌다_붙으면_새_꽂음이다() {
        plug.seen(7, 60);
        plug.seen(-1, 0);
        plug.seen(7, 60);
        assertEquals(2, host.said.size());
    }

    @Test void 목표가_60_이면_알리지_않는다() {
        host.target = 60;
        plug.seen(7, 60);
        assertEquals(List.of(), host.said);
    }

    @Test void 모니터가_목표를_알리지_않으면_알리지_않는다() {
        host.rates = List.of(60);
        plug.seen(7, 60);
        assertEquals(List.of(), host.said);
    }

    @Test void 알릴_곳이_없으면_다시_보라고_하고_생기면_알린다() {
        host.ui = false;
        assertEquals(true, plug.seen(7, 60));
        assertEquals(true, plug.seen(7, 60));
        host.ui = true;
        assertEquals(false, plug.seen(7, 60));
        assertEquals(List.of("60→120"), host.said);
    }

    @Test void 알릴_곳을_기다리는_동안_빠지면_그만둔다() {
        host.ui = false;
        plug.seen(7, 60);
        assertEquals(false, plug.seen(-1, 0));
        host.ui = true;
        plug.seen(8, 120);
        assertEquals(List.of(), host.said);
    }

    @Test void 알릴_일인지() {
        assertEquals(true, SlowPlug.slow(60, 120, List.of(60, 120)));
        assertEquals(true, SlowPlug.slow(120, 144, List.of(60, 120, 144)), "144 목표에 120 으로 붙음");
        assertEquals(false, SlowPlug.slow(120, 120, List.of(60, 120)));
        assertEquals(false, SlowPlug.slow(60, 60, List.of(60, 120)));
        assertEquals(false, SlowPlug.slow(60, 120, List.of(60, 75)));
    }
}
