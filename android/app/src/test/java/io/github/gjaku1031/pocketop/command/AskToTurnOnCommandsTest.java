package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

/** 입력 상주를 명령으로 켜는 것은 개발자 옵션 + 폰 허용 (small-060, settings.AskToTurnOn). 끄기·되돌리기·폰 화면은 그대로 */
class AskToTurnOnCommandsTest {
    static final Entrance[] OUTSIDE = {Entrance.GUEST, Entrance.ADB};
    final String k = PocketopSettings.SHELL_INPUT;
    final TestCatalog t = new TestCatalog();

    AskToTurnOnCommandsTest() { t.developer = true; }

    Reply direct(Entrance from, String value) throws Exception {
        Command c = t.commands.find("settings_set");
        return t.commands.run(new Call(c, new JSONObject().put("key", k).put("value", value), Commands.phoneIo(t.phone, from, x -> { })));
    }

    @Test void 명령으로_켜면_폰에서_묻고_거절하면_켜지_않는다() throws Exception {
        for (Entrance e : OUTSIDE) {
            t.phone.asked.clear();
            t.phone.allow = false;
            Reply r = t.run(e, "settings", "set", k, "on").reply();
            assertEquals(Exit.DENIED, r.exit, e + ": " + r.text);
            assertNull(t.stored.get(k), "거절하면 저장소에 닿지 않는다");
            assertEquals(1, t.phone.asked.size(), t.phone.asked.toString());
            Fakes.FakePhone p = new Fakes.FakePhone();   // 허용 창의 글까지 적는 폰
            Command c = t.commands.find("settings_set");
            assertEquals(Exit.DENIED, t.commands.run(new Call(c, new JSONObject().put("key", k).put("value", "on"), Commands.phoneIo(p, e, x -> { }))).exit);
            String asked = p.asked.get(0);
            assertTrue(asked.contains("key = \"shellInput\"") && asked.contains("value = \"on\""), "허용 창에 열쇠와 값 (approvalText 의 다듬기): " + asked);
            assertTrue(asked.contains("다른 앱에 입력한 글"), asked);
        }
        t.phone.allow = true;
        assertEquals(Exit.OK, t.run(Entrance.GUEST, "settings", "set", k, "on").reply().exit);
        assertEquals("on", t.stored.get(k));
        assertTrue(t.touched.contains("applied " + k));
    }

    @Test void 대소문자가_달라도_켜는_값이면_묻는다() throws Exception {
        t.phone.allow = false;
        assertEquals(Exit.DENIED, direct(Entrance.GUEST, "ON").exit);
        assertNull(t.stored.get(k));
    }

    @Test void 잇단_거절_뒤에는_잠깐_묻지_않는다() {
        // 위험한 명령과 같은 자리라 허용 한도(ApprovalLimit)도 같이 탄다
        t.phone.allow = false;
        for (int i = 0; i < ApprovalLimit.DENIALS; i++) assertEquals(Exit.DENIED, t.run(Entrance.GUEST, "settings", "set", k, "on").reply().exit);
        assertEquals(Exit.TOO_OFTEN, t.run(Entrance.GUEST, "settings", "set", k, "on").reply().exit);
    }

    @Test void 이미_켜져_있어도_켬을_쓰면_묻는다() {
        t.stored.put(k, "on");
        t.phone.allow = false;
        assertEquals(Exit.DENIED, t.run(Entrance.GUEST, "settings", "set", k, "on").reply().exit);
    }

    @Test void 끄기와_되돌리기는_묻지_않는다() {
        t.phone.allow = false;
        for (Entrance e : OUTSIDE) {
            t.stored.put(k, "on");
            assertEquals(Exit.OK, t.run(e, "settings", "set", k, "off").reply().exit, e.name());
            assertEquals("off", t.stored.get(k));
            t.stored.put(k, "on");
            assertEquals(Exit.OK, t.run(e, "settings", "reset", k).reply().exit, e.name());
            assertNull(t.stored.get(k), "켜진 것은 기본값(켬)으로");
            t.stored.put(k, "off");
            t.run(e, "settings", "reset", k);
            assertEquals("off", t.stored.get(k), "꺼진 것은 되돌리기로 켜지지 않는다");
        }
        assertTrue(t.phone.asked.isEmpty(), t.phone.asked.toString());
        assertEquals(Exit.OK, t.run(Entrance.GUEST, "settings", "set", "mouseSpeed", "2").reply().exit, "다른 설정도 그대로");
        assertTrue(t.phone.asked.isEmpty());
    }

    @Test void 개발자_옵션이_꺼져_있으면_묻기_전에_막는다() {
        t.developer = false;
        t.phone.allow = true;
        assertEquals(Exit.DEVELOPER_OFF, t.run(Entrance.GUEST, "settings", "set", k, "on").reply().exit);
        assertTrue(t.phone.asked.isEmpty());
        assertNull(t.stored.get(k));
    }

    @Test void 틀린_값은_묻지_않고_거절한다() {
        t.phone.allow = true;
        Reply r = t.run(Entrance.GUEST, "settings", "set", k, "maybe").reply();
        assertTrue(r.error);
        assertTrue(t.phone.asked.isEmpty(), "허용받고서 못 한다고 하지 않게");
    }

    @Test void 폰_화면에서_켜는_것은_묻지_않는다() throws Exception {
        t.phone.allow = false;
        assertEquals(Exit.OK, direct(Entrance.SCREEN, "on").exit);
        assertEquals("on", t.stored.get(k));
        assertTrue(t.phone.asked.isEmpty(), t.phone.asked.toString());
    }

    @Test void 모두_되돌리기는_켜지_않는다() {
        t.phone.allow = true;
        t.stored.put(k, "on");
        Reply r = t.run(Entrance.GUEST, "settings", "reset-all").reply();
        assertFalse(r.error, r.text);
        assertNull(t.stored.get(k));
        assertEquals(1, t.phone.asked.size(), "모두 되돌리기 자체의 허용 하나");
        t.stored.put(k, "off");
        t.run(Entrance.GUEST, "settings", "reset-all");
        assertEquals("off", t.stored.get(k), "끈 것은 끈 채");
    }
}
