package io.github.gjaku1031.pocketop.phonefiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 켜기·끄기와 안드로이드의 권한: 허용, 거절, 답 없음, 나중에 거둠 */
class PhoneFilesSwitchTest {
    private static final class Fake implements PhoneFilesSwitch.Port {
        boolean stored, granted;
        /** 권한 둘 가운데 하나만 남았다 */
        boolean half;
        /** 안드로이드 13 이상: 앱이 권한을 내려놓을 수 있다 */
        boolean canDrop = true;
        boolean dropping;
        /** 권한 창의 답 (null 이면 답이 오지 않는다) */
        Boolean answer = true;
        int asked;
        @Override public boolean stored() { return stored; }
        @Override public void store(boolean on) { stored = on; }
        @Override public boolean granted() { return granted; }
        @Override public boolean held() { return granted || half; }
        @Override public void drop() { dropping = canDrop; }
        @Override public boolean dropping() { return dropping; }
        /** Pocketop 이 종료되고 다시 열렸다: 내려놓은 권한은 거둬져 있다 */
        void quitAndReopen() {
            if (dropping) granted = half = false;
            dropping = false;
        }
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

    @Test void 끄면_권한을_내려놓고_거둬질_때까지는_꺼짐이라고_하지_않는다() throws Exception {
        s.turnOn();
        assertEquals(PhoneFilesSwitch.State.ENDING, s.turnOff());
        assertFalse(s.on());
        assertTrue(port.dropping);
        assertEquals(PhoneFilesSwitch.State.ENDING, s.state());
        port.quitAndReopen();
        assertFalse(s.tidy());
        assertEquals(PhoneFilesSwitch.State.OFF, s.state());
    }

    @Test void 끄는_중에는_켜지지_않고_다시_연_뒤에_권한을_새로_묻는다() throws Exception {
        s.turnOn();
        s.turnOff();
        assertEquals(PhoneFilesSwitch.Result.ENDING, s.turnOn());
        assertFalse(port.stored);
        port.quitAndReopen();
        assertEquals(PhoneFilesSwitch.Result.ON, s.turnOn());
        assertEquals(2, port.asked);
    }

    @Test void 스스로_내려놓지_못하는_안드로이드에서는_권한이_남았다고_말한다() throws Exception {
        port.canDrop = false;
        s.turnOn();
        assertEquals(PhoneFilesSwitch.State.ALLOWED, s.turnOff());
        assertEquals(PhoneFilesSwitch.Result.ON, s.turnOn(), "거둬질 권한이 아니니 바로 다시 켜진다");
        assertEquals(1, port.asked);
        s.turnOff();
        port.granted = false;   // 안드로이드 설정에서 껐다
        assertEquals(PhoneFilesSwitch.State.OFF, s.state());
    }

    @Test void 값만_꺼졌거나_끄다가_죽었으면_맞출_때_권한을_내려놓는다() {
        port.granted = true;
        assertFalse(s.tidy());
        assertEquals(PhoneFilesSwitch.State.ENDING, s.state());
    }

    @Test void 권한이_하나만_남아도_꺼짐이_아니다() {
        port.stored = true;
        port.half = true;
        assertFalse(s.on());
        assertTrue(s.tidy());
        assertEquals(PhoneFilesSwitch.State.ENDING, s.state());
    }

    @Test void 안드로이드_설정에서_허용한_뒤_켜면_바로_켜진다() throws Exception {
        port.answer = false;
        assertEquals(PhoneFilesSwitch.Result.DENIED, s.turnOn());
        port.granted = true;
        assertEquals(PhoneFilesSwitch.State.ALLOWED, s.state());
        assertEquals(PhoneFilesSwitch.Result.ON, s.turnOn());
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
