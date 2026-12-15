package io.github.gjaku1031.pocketop.camera;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.camera.CameraList.Cam;
import io.github.gjaku1031.pocketop.camera.CameraList.Entry;
import io.github.gjaku1031.pocketop.camera.CameraList.Pick;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 카메라 고르기 (#420, 사용자 12-06): 목록과 이름, 빠졌을 때 전면으로, 다시 붙으면 고른 것으로 */
class CameraListTest {
    private static final int FRONT = 0, BACK = 1, EXT = 2;
    // S24 Ultra 꼴: 후면 주 24mm, 전면 26mm, 따로 열리는 초광각 13mm·망원 72mm(3배)·115mm(5배)
    private static final Cam MAIN = new Cam("0", BACK, 24), SELFIE = new Cam("1", FRONT, 26), WIDE = new Cam("2", BACK, 13),
            TELE3 = new Cam("3", BACK, 72), TELE5 = new Cam("4", BACK, 115);

    private static List<String> keys(List<Entry> l) {
        List<String> out = new ArrayList<>();
        for (Entry e : l) out.add(e.key);
        return out;
    }

    private static List<String> labels(List<Entry> l) {
        List<String> out = new ArrayList<>();
        for (Entry e : l) out.add(e.label);
        return out;
    }

    @Test void 목록은_전면_후면_렌즈_USB_끄기() {
        List<Entry> l = CameraList.list(List.of(TELE5, MAIN, WIDE, new Cam("100", EXT, 0), SELFIE, TELE3));
        assertEquals(List.of("front", "back", "back:ultrawide", "back:tele3", "back:tele5", "usb", "off"), keys(l));
        assertEquals(List.of("전면", "후면", "후면 초광각", "후면 망원 3배", "후면 망원 5배", "USB 카메라", "끄기"), labels(l));
        assertNull(l.get(6).cam);
        assertTrue(l.get(0).front());
        assertTrue(l.get(5).external());
    }

    @Test void 주_카메라는_가장_작은_id() {
        List<Entry> l = CameraList.list(List.of(new Cam("10", BACK, 13), new Cam("2", BACK, 24)));
        assertEquals("2", l.get(0).cam.id, "숫자 id 는 숫자 순서 (\"10\" < \"2\" 가 아니다)");
        assertEquals("back:ultrawide", l.get(1).key);
    }

    @Test void 초점거리를_모르거나_비슷하면_번호() {
        List<Entry> l = CameraList.list(List.of(MAIN, new Cam("5", BACK, 0), new Cam("6", BACK, 26)));
        assertEquals(List.of("back", "back:2", "back:3", "off"), keys(l));
        assertEquals("후면 2", l.get(1).label);
    }

    @Test void 같은_이름이_둘이면_뒤에_번호() {
        List<Entry> l = CameraList.list(List.of(MAIN, WIDE, new Cam("7", BACK, 14), new Cam("100", EXT, 0), new Cam("101", EXT, 0)));
        assertEquals(List.of("back", "back:ultrawide", "back:ultrawide2", "usb", "usb:2", "off"), keys(l));
        assertEquals("후면 초광각 2", l.get(2).label);
        assertEquals("USB 카메라 2", l.get(4).label);
        for (Entry e : l) assertTrue(io.github.gjaku1031.pocketop.settings.PocketopSettings.cameraKey(e.key), "설정이 받는 꼴: " + e.key);
    }

    @Test void 기본은_전면() {
        List<Entry> l = CameraList.list(List.of(MAIN, SELFIE));
        for (String c : new String[]{null, "", "front"}) {
            Pick p = CameraList.resolve(c, l);
            assertEquals("1", p.id());
            assertFalse(p.off || p.fallback);
        }
    }

    @Test void 끄기는_카메라_없이() {
        Pick p = CameraList.resolve("off", CameraList.list(List.of(MAIN, SELFIE)));
        assertTrue(p.off);
        assertNull(p.id());
        assertFalse(p.fallback);
    }

    @Test void 고른_카메라가_빠지면_전면으로() {
        Pick p = CameraList.resolve("usb", CameraList.list(List.of(MAIN, SELFIE)));
        assertTrue(p.fallback);
        assertEquals("1", p.id());
        assertEquals("고른 카메라 없음 — 전면 카메라", CameraList.FALLBACK_NOTE.get());
    }

    @Test void 전면도_없으면_첫_카메라_아무것도_없으면_null() {
        Pick p = CameraList.resolve("front", CameraList.list(List.of(MAIN)));
        assertEquals("0", p.id());
        assertTrue(p.fallback);
        p = CameraList.resolve("back", CameraList.list(List.of()));
        assertNull(p.id());
    }

    @Test void 다시_붙으면_id_가_바뀌어도_고른_것으로() {
        assertEquals("100", CameraList.resolve("usb", CameraList.list(List.of(SELFIE, new Cam("100", EXT, 0)))).id());
        Pick p = CameraList.resolve("usb", CameraList.list(List.of(SELFIE, new Cam("101", EXT, 0))));
        assertEquals("101", p.id(), "USB 를 다시 꽂아 id 가 바뀌어도 종류로 맞춘다");
        assertFalse(p.fallback);
    }

    @Test void 옛_설정_front_back_은_그대로() {
        List<Entry> l = CameraList.list(List.of(MAIN, SELFIE, WIDE));
        assertEquals("0", CameraList.resolve("back", l).id());
        assertEquals("1", CameraList.resolve("front", l).id());
    }

    @Test void 열쇠만으로_이름() {
        assertEquals("USB 카메라", CameraList.label("usb", List.of()), "빠진 카메라도 이름으로");
        assertEquals("후면 초광각", CameraList.label("back:ultrawide", List.of()));
        assertEquals("끄기", CameraList.label("off", CameraList.list(List.of())));
        assertEquals("전면", CameraList.label("front", List.of()));
    }
}
