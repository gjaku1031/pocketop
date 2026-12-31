package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.guest.WineFinish.Plan;
import org.junit.jupiter.api.Test;

class WineFinishTest {
    private static final String NEW = "fex-emu-wine 2612.1-1~r", OLD = "hangover 11.16~resolute+pocketop1";

    @Test void 데스크탑이_있고_깔_것이_있을_때만_돌린다() {
        assertEquals(Plan.RUN, WineFinish.plan(true, true, false, false, false, null, false, false, true, false, 0, false), "앞 판에서 켠 Wine: 감싸개가 없다");
        assertEquals(Plan.RUN, WineFinish.plan(true, true, false, false, true, null, false, false, true, false, 0, false), "어느 FEX 인지 적힌 것이 없다");
        assertEquals(Plan.NONE, WineFinish.plan(false, true, false, false, false, null, false, false, true, false, 0, false), "데스크탑이 없다");
        assertEquals(Plan.NONE, WineFinish.plan(true, true, false, false, true, NEW, false, false, true, false, 0, false), "이미 마저 깔렸다");
    }

    @Test void Hangover_의_FEX_로_둔_것은_다음_앱_판에서_다시_본다() {
        assertEquals(Plan.RUN, WineFinish.plan(true, true, false, false, true, OLD, false, false, true, false, 0, false), "앞 판에서 받지 못했다");
        assertEquals(Plan.NONE, WineFinish.plan(true, true, false, false, true, OLD, true, false, true, false, 0, false), "이 판에서 이미 받아 보았다");
    }

    @Test void 망이_없거나_다른_일이_돌면_세지_않고_다음에() {
        assertEquals(Plan.LATER, WineFinish.plan(true, true, false, false, false, null, false, false, false, false, 0, false));
        assertEquals(Plan.LATER, WineFinish.plan(true, true, false, false, false, null, false, true, true, false, 1, false));
    }

    @Test void 판마다_세_번까지() {
        assertEquals(Plan.RUN, WineFinish.plan(true, true, false, false, false, null, false, false, true, false, WineFinish.MOST - 1, false));
        assertEquals(Plan.GAVE_UP, WineFinish.plan(true, true, false, false, false, null, false, false, true, false, WineFinish.MOST, false));
        assertEquals(Plan.GAVE_UP, WineFinish.plan(true, true, false, false, false, null, false, false, false, false, WineFinish.MOST, false), "그만둔 뒤에는 망을 보지 않는다");
    }

    @Test void 데스크톱이_이미_떠_있으면_닫지_않고_미룬다() {
        assertEquals(Plan.DESKTOP_RUNNING, WineFinish.plan(true, true, false, false, false, null, false, false, true, false, 0, true));
        assertEquals(Plan.NONE, WineFinish.plan(true, true, false, false, true, NEW, false, false, true, false, 0, true), "할 것이 없으면 데스크톱을 보지 않는다");
        assertEquals(Plan.LATER, WineFinish.plan(true, true, false, false, false, null, false, false, false, false, 0, true), "망이 없으면 그것이 먼저");
    }

    /** Wine 은 데스크탑의 일부다: Wine 이 없던 폰(0.5.5 에서 올라옴)도 데스크탑이 있으면 깐다 */
    @Test void Hangover_가_없으면_처음부터_깔고_모바일_데이터면_기다린다() {
        assertEquals(Plan.RUN, WineFinish.plan(true, false, false, false, false, null, false, false, true, false, 0, false));
        assertEquals(Plan.METERED, WineFinish.plan(true, false, false, false, false, null, false, false, true, true, 0, false), "약 330 MB 를 저절로 받지 않는다");
        assertEquals(Plan.RUN, WineFinish.plan(true, true, false, false, false, null, false, false, true, true, 0, false), "Hangover 가 있으면 받는 것이 작다");
        assertEquals(Plan.RUN, WineFinish.plan(true, false, false, false, true, NEW, false, false, true, false, 0, false), "감싸개만 남고 Hangover 가 없다 (앱의 표시도 없음: 확장이 깔았다 지운 것 등)");
        assertEquals(true, WineFinish.full(false, false));
        assertEquals(false, WineFinish.full(true, false), "확장이 깐 폰·앞 판에서 켠 폰은 없는 것만");
        assertEquals(true, WineFinish.full(true, true), "깔린 Hangover 의 판이 달라 마저 깔지 못했으면 처음부터");
    }

    /** 리뷰 B3: 판이 다른 Hangover 를 갈아 끼우는 것도 약 310 MB 를 받는다 */
    @Test void 판이_달라_처음부터_까는_것도_모바일_데이터면_기다린다() {
        assertEquals(Plan.METERED, WineFinish.plan(true, true, false, true, true, OLD, false, false, true, true, 0, false));
        assertEquals(Plan.RUN, WineFinish.plan(true, true, false, true, true, OLD, false, false, true, false, 0, false), "Wi-Fi 면 받는다");
        assertEquals(Plan.LATER, WineFinish.plan(true, true, false, true, true, OLD, false, false, false, true, 0, false), "망이 없으면 그것이 먼저");
    }

    /** 리뷰 B2: apt remove hangover-wine 으로 지운 것은 저절로 다시 깔지도 권하지도 않는다 */
    @Test void 사람이_지운_Wine_은_다시_깔지_않는다() {
        assertEquals(true, WineFinish.removed(true, false), "앱이 깐 표시가 있는데 패키지가 없다");
        assertEquals(false, WineFinish.removed(false, false), "처음부터 없던 폰 (0.5.5 에서 올라옴): 데스크탑의 일부로 깐다");
        assertEquals(false, WineFinish.removed(true, true));
        assertEquals(false, WineFinish.removed(false, true), "확장이 깐 폰");
        assertEquals(Plan.NONE, WineFinish.plan(true, false, true, false, true, NEW, false, false, true, false, 0, false));
        assertEquals(Plan.NONE, WineFinish.plan(true, false, true, false, true, NEW, false, false, true, false, WineFinish.MOST, false), "'다시 시도' 를 권하지 않는다 (그만둠이 아니다)");
    }

    @Test void 할_수_없는_상태였으면_이_판에서는_다시_하지_않는다() {
        assertEquals(WineFinish.MOST, WineFinish.after(1, WineFinish.CANNOT));
        assertEquals(1, WineFinish.after(1, 1), "실패는 다음 실행에 다시");
        assertEquals(2, WineFinish.after(2, 0));
    }
}
