package io.github.gjaku1031.pocketop.phoneoutput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class PhoneOutputPointerTest {
    private static final PhoneOutputLayout BELOW = new PhoneOutputLayout(0, 0, 2560, 1440, 740, 1440, 1080, 498, true);

    @Test public void 꺼져_있으면_끼어들지_않는다() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        assertNull(p.move(100, 100, 10, 10));
        p.layout(new PhoneOutputLayout(0, 0, 2560, 1440, 740, 1440, 1080, 498, false));
        assertFalse(p.active());
        assertNull(p.move(100, 100, 10, 10));
    }

    @Test public void 맞닿은_가장자리에서_넘어가고_돌아온다() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.layout(BELOW);
        PhoneOutputPointer.Spot s = p.move(1000, 1430, 0, 20);
        assertTrue(s.phone);
        assertEquals(260f, s.x, 0);   // 1000 − 740
        assertEquals(10f, s.y, 0);
        assertTrue(p.onPhone());
        s = p.move(0, 0, 0, -20);     // 폰 위에서는 모니터 자리를 쓰지 않는다
        assertFalse(s.phone);
        assertEquals(1000f, s.x, 0);
        assertEquals(1430f, s.y, 0);
    }

    @Test public void 천천히_밀어도_틈에_걸리지_않는다() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.pixels(2560, 1440, 2340, 1080);
        p.layout(new PhoneOutputLayout(0, 0, 2560, 1440, 760, 1440 + PhoneOutputLayout.GAP, 1040, 480, true));
        PhoneOutputPointer.Spot s = p.move(1280, 1438, 0, 1);
        assertFalse(s.phone);
        assertEquals(1439f, s.y, 0);
        s = p.move(s.x, s.y, 0, 1);
        assertTrue(s.phone);
        assertEquals(520 * 2.25f, s.x, 0.01f);
        assertEquals(0f, s.y, 0);
        s = p.move(0, 0, 0, -1);
        assertFalse(s.phone);
        assertEquals(1280f, s.x, 0.01f);
        assertEquals(1439f, s.y, 0);
    }

    @Test public void 폰이_없는_쪽_가장자리에서는_멈추고_미끄러진다() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.layout(BELOW);
        PhoneOutputPointer.Spot s = p.move(100, 1430, 30, 50);
        assertFalse(s.phone);
        assertEquals(130f, s.x, 0);
        assertEquals(1439f, s.y, 0);
    }

    @Test public void 폰_안에서_빈_곳으로는_못_나간다() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.layout(BELOW);
        p.touch(5, 400);
        PhoneOutputPointer.Spot s = p.move(0, 0, -50, 200);
        assertTrue(s.phone);
        assertEquals(0f, s.x, 0);
        assertEquals(497f, s.y, 0);
    }

    @Test public void 폰_위에_있을_때_꺼지면_모니터로() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.layout(BELOW);
        p.touch(10, 10);
        assertTrue(p.onPhone());
        p.layout(null);
        assertFalse(p.onPhone());
    }

    @Test public void 왼쪽에_세운_폰() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.layout(new PhoneOutputLayout(498, 0, 2560, 1440, 0, 0, 498, 1080, true));
        PhoneOutputPointer.Spot s = p.move(2, 50, -10, 0);
        assertTrue(s.phone);
        assertEquals(490f, s.x, 0);
        assertEquals(50f, s.y, 0);
    }

    @Test public void 데스크탑_배율이_달라도_가장자리에서_넘어간다() {
        // 모니터 2560x1440 을 150% 로 (논리 1707x960), 폰 출력 1080x498 은 100%, 모니터 아래
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.pixels(2560, 1440, 1080, 498);
        p.layout(new PhoneOutputLayout(0, 0, 1707, 960, 313, 960, 1080, 498, true));
        PhoneOutputPointer.Spot s = p.move(1280, 1200, 0, 30);
        assertFalse(s.phone, "논리 크기로만 견주면 960 을 넘어 벌써 폰으로 갔을 자리");
        assertEquals(1230f, s.y, 0.01f);
        s = p.move(1280, 1439, 0, 16);
        assertTrue(s.phone);
        assertEquals(1280 * 1707 / 2560f - 313, s.x, 0.01f);
        assertEquals(1455 * 960 / 1440f - 960, s.y, 0.01f);
        s = p.move(0, 0, 0, -30);
        assertFalse(s.phone);
        assertEquals(1280f, s.x, 0.01f);
        assertEquals(1425f, s.y, 0.01f);
    }

    @Test public void 폰_출력의_배율이_다르면_폰_픽셀로_돌려준다() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.pixels(2560, 1440, 1080, 498);
        p.layout(new PhoneOutputLayout(0, 0, 2560, 1440, 0, 1440, 540, 249, true));   // 폰만 200%
        PhoneOutputPointer.Spot s = p.move(100, 1430, 0, 20);
        assertTrue(s.phone);
        assertEquals(200f, s.x, 0.01f);
        assertEquals(20f, s.y, 0.01f);
        s = p.move(0, 0, 5000, 0);
        assertEquals(1079f, s.x, 0.01f);
    }

    @Test public void 폰을_돌려_작아지면_마우스도_안으로() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.pixels(2560, 1440, 1080, 498);
        p.layout(BELOW);
        p.touch(1000, 400);
        p.pixels(2560, 1440, 498, 1080);
        assertEquals(497f, p.phoneX(), 0);
        assertEquals(400f, p.phoneY(), 0);
    }
}
