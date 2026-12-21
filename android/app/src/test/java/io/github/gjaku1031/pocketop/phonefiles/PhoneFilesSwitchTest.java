package io.github.gjaku1031.pocketop.phonefiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 켜기·끄기와 안드로이드의 권한: 허용, 거절, 답 없음, 나중에 거둠 */
class PhoneFilesSwitchTest {
    private static final class Fake implements PhoneFilesSwitch.Port {
        boolean stored, granted;
        /** 권한 창의 답 (null 이면 답이 오지 않는다) */
        Boolean answer = true;
        int asked;
        @Override public boolean stored() { return stored; }
        @Override public void store(boolean on) { stored = on; }
        @Override public boolean granted() { return granted; }
        @Override public boolean ask() {
            asked++;
            if (answer != null) granted = answer;
            return answer != null;
        }
    }

    private final Fake port = new Fake();
    private final PhoneFilesSwitch s = new PhoneFilesSwitch(port);

    @Test void 처음은_꺼져_있고_허용하면_켜진다() throws Exception {
        assertFalse(s.on());
        assertEquals(PhoneFilesSwitch.Result.ON, s.turnOn());
        assertTrue(s.on());
        assertEquals(PhoneFilesSwitch.Result.ALREADY, s.turnOn());
        assertEquals(1, port.asked);
    }

    @Test void 거절하거나_답이_없으면_꺼진_채다() throws Exception {
        port.answer = false;
        assertEquals(PhoneFilesSwitch.Result.DENIED, s.turnOn());
        assertFalse(port.stored);
        port.answer = null;
        assertEquals(PhoneFilesSwitch.Result.NO_ANSWER, s.turnOn());
        assertFalse(port.stored);
    }

    @Test void 꺼도_권한은_남고_다시_켤_때_묻지_않는다() throws Exception {
        s.turnOn();
        s.turnOff();
        assertFalse(s.on());
        assertTrue(s.granted());
        assertEquals(PhoneFilesSwitch.Result.ON, s.turnOn());
        assertEquals(1, port.asked);
    }

    @Test void 나중에_권한을_거두면_꺼짐이고_권한을_다시_줘도_저절로_켜지지_않는다() throws Exception {
        s.turnOn();
        port.granted = false;
        assertFalse(s.on(), "저장한 값이 남아 있어도 꺼짐으로 보인다");
        assertTrue(s.tidy());
        port.granted = true;
        assertFalse(s.on());
        assertFalse(s.tidy());
    }
}
