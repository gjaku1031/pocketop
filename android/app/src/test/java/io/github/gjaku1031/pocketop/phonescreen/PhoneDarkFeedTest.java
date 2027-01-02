package io.github.gjaku1031.pocketop.phonescreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.pacesetter.Known;
import io.github.gjaku1031.pocketop.panel.PanelState;
import io.github.gjaku1031.pocketop.phonescreen.PhoneDark.Panel;
import io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply;

import org.junit.jupiter.api.Test;

/** 상주의 답 풀이 ({@link PhoneDarkFeed#judge}): 됐다는 말은 종료 값 0 일 때만 믿고, 모르면 꺼져 있을 수 있다고 본다 */
class PhoneDarkFeedTest {
    private static final long ASKED = 1000;
    private static final Reply DONE = new Reply(true, 0, "ok", null), FAILED = new Reply(true, 1, "refused", null),
            REFUSED = new Reply(true, 0, "", "모르는 동사"), GONE = new Reply(false, 0, "", "닿지 않음");

    private static PanelState guard(PanelState.What what, long at) { return new PanelState(what, "asked", at); }

    @Test void 됐다는_답은_종료_값이_0_일_때만이다() {
        for (boolean on : new boolean[]{true, false}) {
            assertEquals(Panel.DONE, PhoneDarkFeed.judge(on, DONE, null, ASKED));
            assertEquals(on ? Panel.UNKNOWN : Panel.LIT, PhoneDarkFeed.judge(on, FAILED, null, ASKED));
        }
    }

    @Test void 상주에_닿지_않으면_그렇게_말한다() {
        assertEquals(Panel.UNREACHED, PhoneDarkFeed.judge(false, GONE, null, ASKED));
        assertEquals(Panel.UNREACHED, PhoneDarkFeed.judge(true, GONE, null, ASKED));
    }

    @Test void 옛_상주가_모르는_동사라면_패널은_켜져_있다() {
        assertEquals(Panel.LIT, PhoneDarkFeed.judge(false, REFUSED, null, ASKED));
    }

    @Test void 답은_없는데_지킴이가_그_뒤에_꺼짐을_적었으면_모르는_것이다() {
        assertEquals(Panel.UNKNOWN, PhoneDarkFeed.judge(false, GONE, guard(PanelState.What.OFF, ASKED + 1), ASKED));
        assertEquals(Panel.UNKNOWN, PhoneDarkFeed.judge(false, FAILED, guard(PanelState.What.TURNING, ASKED + 1), ASKED));
    }

    @Test void 답은_없어도_지킴이가_그_뒤에_켜짐을_적었으면_켜졌다() {
        assertEquals(Panel.LIT, PhoneDarkFeed.judge(true, GONE, guard(PanelState.What.ON, ASKED + 1), ASKED));
    }

    @Test void 부탁하기_앞의_상태는_보지_않는다() {
        assertEquals(Panel.UNREACHED, PhoneDarkFeed.judge(true, GONE, guard(PanelState.What.ON, ASKED - 1), ASKED));
    }

    @Test void 거절한_상주는_켰다는_말도_못_켰다는_말도_아니다() { assertEquals(Panel.UNREACHED, PhoneDarkFeed.judge(true, REFUSED, null, ASKED)); }

    @Test void 모니터가_포커스를_가져가도_폰의_앞은_우리_화면이다() {
        assertTrue(PhoneDarkFeed.front(true, true, false));
        assertTrue(PhoneDarkFeed.front(true, false, false), "포커스만 잃었다 (F-200): 어두운 채로 둔다");
        assertFalse(PhoneDarkFeed.front(false, false, false), "폰에서 다른 화면이 앞에 왔다");
        assertFalse(PhoneDarkFeed.front(false, true, false));
        assertTrue(PhoneDarkFeed.front(true, true, true));
        assertFalse(PhoneDarkFeed.front(true, false, true), "나눠 쓰는 옆 앱을 쓰는 중이다");
    }

    @Test void USB_디버깅이_확실히_켜졌을_때만_패널을_끈다() {
        assertEquals(null, PhoneDarkFeed.bar(Known.ON, true));
        assertEquals(Panel.USB_OFF, PhoneDarkFeed.bar(Known.OFF, true));
        assertEquals(Panel.USB_UNKNOWN, PhoneDarkFeed.bar(Known.UNKNOWN, true));
        assertEquals(Panel.CALLS_UNKNOWN, PhoneDarkFeed.bar(Known.ON, false));
    }
}
