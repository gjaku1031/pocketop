package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.view.KeyEvent;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 폰에 돌려주는 키의 누른 때 (F-151) */
class DownTimesTest {
    private static final int PLAY = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, NEXT = KeyEvent.KEYCODE_MEDIA_NEXT;
    private final DownTimes times = new DownTimes();

    @Test void 반복과_뗌은_처음_누른_때를_싣는다() {
        assertEquals(1000, times.of(PLAY, true, 0, 1000));
        assertEquals(1000, times.of(PLAY, true, 1, 1400));
        assertEquals(1000, times.of(PLAY, true, 2, 1450));
        assertEquals(1000, times.of(PLAY, false, 0, 1500));
    }

    @Test void 다시_누르면_새로_센다() {
        times.of(PLAY, true, 0, 1000);
        times.of(PLAY, false, 0, 1080);
        assertEquals(2000, times.of(PLAY, true, 0, 2000));
        assertEquals(2000, times.of(PLAY, false, 0, 2080));
    }

    @Test void 겹쳐_누른_키는_저마다_센다() {
        times.of(PLAY, true, 0, 1000);
        times.of(NEXT, true, 0, 1050);
        assertEquals(1000, times.of(PLAY, false, 0, 1100));
        assertEquals(1050, times.of(NEXT, false, 0, 1150));
    }

    @Test void 누른_것을_못_본_키는_지금으로() {
        assertEquals(1000, times.of(PLAY, false, 0, 1000));
        assertEquals(2000, times.of(PLAY, true, 3, 2000));
        assertEquals(2100, times.of(PLAY, false, 0, 2100));
    }

    /** 단위 시험의 KeyEvent 는 껍데기라 실은 값을 읽을 수 없다: 두 길이 이것을 쓰는지만 글로 본다 */
    @Test void 폰에_돌려주는_두_길이_모두_쓴다() throws Exception {
        for (String name : new String[]{"ShellInput", "KeyInjector"}) {
            String s = new String(Files.readAllBytes(Path.of("src/main/java/io/github/gjaku1031/pocketop/shellinput/" + name + ".java")), StandardCharsets.UTF_8);
            assertTrue(s.contains("new KeyEvent(downTimes.of("), name);
            assertFalse(s.contains("new KeyEvent(s.eventTime()"), name);
        }
    }
}
