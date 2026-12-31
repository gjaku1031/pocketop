package io.github.gjaku1031.pocketop.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.setup.Guide.Step;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 설치 가이드가 누구에게 뜨고 어디서 이어지는지 (#24) */
class GuideTest {
    private final Map<String, String> saved = new HashMap<>();
    private boolean inVm;
    private boolean ubuntu, dex = true;

    /** 앱이 다시 뜬 것처럼 적어 둔 것만으로 새로 만든다 */
    private Guide guide() {
        return new Guide(new Guide.Store() {
            @Override public String get(String key) { return saved.get(key); }
            @Override public void put(String key, String value) { if (value == null) saved.remove(key); else saved.put(key, value); }
        }, () -> ubuntu, () -> dex, inVm);
    }

    @Test void 처음이면_첫_단계부터_뜬다() {
        assertTrue(guide().pending());
        assertEquals(Step.DEVICE, guide().step());
    }

    @Test void 우분투가_있는_사람에게는_뜨지_않고_알림도_막지_않는다() {
        ubuntu = true;
        assertFalse(guide().pending());
        assertFalse(guide().holdsNotices());
    }

    @Test void 앱이_죽었다_다시_떠도_하던_단계에서_잇는다() {
        guide().at(Step.UBUNTU);
        assertEquals(Step.UBUNTU, guide().step());
        assertTrue(guide().pending());
    }

    @Test void 가이드가_깔던_우분투는_마칠_때까지_이어서_보인다() {
        guide().at(Step.UBUNTU);
        guide().installing();
        ubuntu = true;
        assertTrue(guide().pending());
        guide().finish();
        assertFalse(guide().pending());
    }

    @Test void 설치에_실패한_뒤_백업을_가져오면_다시_뜨지_않는다() {
        guide().installing();
        guide().restoring();
        assertTrue(guide().pending(), "가져오기가 안 됐으면 다시 뜬다");
        ubuntu = true;
        assertFalse(guide().pending());
    }

    @Test void 알림은_권한_단계에서_풀릴_때까지_막는다() {
        assertTrue(guide().holdsNotices());
        guide().releaseNotices();
        assertFalse(guide().holdsNotices());
        assertTrue(guide().pending(), "가이드는 그대로 이어진다");
    }

    @Test void 가상_머신에서_도는_판은_무선_디버깅이_먼저이고_데스크탑_단계가_없다() {
        inVm = true;
        assertEquals(List.of(Step.DEVICE, Step.PERMISSIONS, Step.DEX, Step.WIRELESS, Step.UBUNTU, Step.EXTRAS), guide().steps());
        dex = false;
        assertEquals(Step.WIRELESS, guide().after(Step.PERMISSIONS));
        assertEquals(Step.EXTRAS, guide().after(Step.UBUNTU));
    }

    @Test void 우분투는_권한_다음이다() {
        assertEquals(List.of(Step.DEVICE, Step.PERMISSIONS, Step.UBUNTU, Step.DEX, Step.WIRELESS, Step.DESKTOP, Step.EXTRAS), guide().steps());
        assertEquals(Step.UBUNTU, guide().after(Step.PERMISSIONS));
        assertEquals(Step.PERMISSIONS, guide().before(Step.UBUNTU));
        assertNull(guide().after(Step.EXTRAS));
        assertNull(guide().before(Step.DEVICE));
        saved.put("step", "없는 단계");
        assertEquals(Step.DEVICE, guide().step(), "모르는 단계가 적혀 있으면 처음부터");
    }

    /** 옛 판의 단계 이름을 잇지 않는다 (결정 120): 없앤 단계에서 멈춘 사람은 처음부터 다시 간다 */
    @Test void 없앤_단계가_적혀_있으면_처음부터() {
        for (String old : new String[]{"EXTENSIONS", "CRASH_REPORT"}) {
            saved.put("step", old);
            assertEquals(Step.DEVICE, guide().step(), old);
        }
    }

    @Test void DeX_가_없는_폰에는_그_단계가_없다() {
        dex = false;
        assertEquals(Step.WIRELESS, guide().after(Step.UBUNTU));
        assertEquals(Step.UBUNTU, guide().before(Step.WIRELESS));
    }

    @Test void 모바일_데이터는_단계마다_한_번_묻는다() {
        guide().agreeMetered(Step.UBUNTU);
        assertTrue(guide().meteredAgreed(Step.UBUNTU));
        assertFalse(guide().meteredAgreed(Step.DESKTOP), "100 MB 를 허락한 것이 1 GB 를 허락한 것은 아니다");
    }

    @Test void 되돌리면_처음부터다() {
        Guide g = guide();
        g.at(Step.UBUNTU); g.installing(); g.releaseNotices(); g.agreeMetered(Step.UBUNTU); g.agreeMetered(Step.DESKTOP); g.finish();
        g.reset();
        assertEquals(Map.of(), saved);
    }
}
