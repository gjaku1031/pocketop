package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.CommandLocked;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.ServerLocked;
import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;

import org.junit.jupiter.api.Test;

/** 셸 상주를 띄운 뒤 무선 디버깅 스스로 끄기 (door-narrow 3): 조건이 모두 맞을 때만, 끈 뒤 상주가 답하지 않으면 되돌린다 */
class WirelessAutoOffTest {
    @Test void 조건이_모두_맞을_때만_끈다() {
        assertNull(WirelessAutoOff.blocker(true, false, true, true, true, true, false));
        assertEquals("설정 꺼짐", WirelessAutoOff.blocker(false, false, true, true, true, true, false), "기본 끔");
        assertTrue(WirelessAutoOff.blocker(true, true, true, true, true, true, false).contains("표시"), "끄니 상주가 죽은 폰은 다시 끄지 않는다");
        assertTrue(WirelessAutoOff.blocker(true, false, false, true, true, true, false).contains("USB"), "USB 디버깅이 꺼져 있으면 adbd 가 내려갈 수 있다");
        assertTrue(WirelessAutoOff.blocker(true, false, true, false, true, true, false).contains("이미 꺼짐"));
        assertTrue(WirelessAutoOff.blocker(true, false, true, true, false, true, false).contains("답하지 않음"), "상주가 없으면 끄지 않는다");
        assertTrue(WirelessAutoOff.blocker(true, false, true, true, true, false, false).contains("권한"));
        assertTrue(WirelessAutoOff.blocker(true, false, true, true, true, true, true).contains("페어링"), "페어링하는 동안은 무선 디버깅이 필요하다");
    }

    @Test void 끈_뒤_상주가_답해야_살아_있다() {
        assertTrue(WirelessAutoOff.survived(new WorkerDoor.Reply(true, 0, "/a.apk", null)));
        assertFalse(WirelessAutoOff.survived(new WorkerDoor.Reply(false, 0, "", "닿지 못함")));
        assertFalse(WirelessAutoOff.survived(new WorkerDoor.Reply(true, 0, "", WorkerDoor.BUSY)), "바쁨은 산 것이 확실하지 않다: 되돌리는 쪽");
    }

    @Test void 설정은_기본_끔이고_서버는_바꾸지_못하며_명령으로는_바꾼다() {
        PocketopSettings.Choice c = (PocketopSettings.Choice) PocketopSettings.item(PocketopSettings.WIRELESS_AUTO_OFF);
        assertEquals("off", c.def);
        assertTrue(ServerLocked.locked(PocketopSettings.WIRELESS_AUTO_OFF), "원격 서버는 폰의 무선 디버깅을 끄고 켜게 하지 못한다");
        assertFalse(CommandLocked.locked("pocketop", PocketopSettings.WIRELESS_AUTO_OFF), "끄는 쪽이라 문을 여는 위험이 없다: 이 폰의 명령으로는 바꾼다");
    }
}
