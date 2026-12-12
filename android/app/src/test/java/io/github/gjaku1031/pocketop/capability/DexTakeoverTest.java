package io.github.gjaku1031.pocketop.capability;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** DeX 가 모니터를 가져갔다는 알림 (#20, 결정 57) */
class DexTakeoverTest {
    private final List<String> did = new ArrayList<>();
    private final DexTakeover dex = new DexTakeover(new DexTakeover.Notice() {
        @Override public void post() { did.add("알림"); }
        @Override public void withdraw() { did.add("거둠"); }
    });

    @Test void 모니터를_가져간_동안_알림은_하나다() {
        dex.settled(false, true);
        dex.settled(true, false);
        dex.settled(true, false);
        assertEquals(List.of("알림"), did);
    }

    @Test void DeX_를_끄면_거두고_다시_켜지면_다시_알린다() {
        dex.settled(true, false);
        dex.settled(false, true);
        dex.settled(true, false);
        assertEquals(List.of("알림", "거둠", "알림"), did);
    }

    @Test void 앱이_모니터를_쓰고_있으면_DeX_가_켜져도_알리지_않는다() {
        dex.settled(true, true);
        assertEquals(List.of(), did);
    }

    @Test void DeX_없이_모니터만_없으면_알리지_않는다() {
        dex.settled(false, false);
        assertEquals(List.of(), did);
    }
}
