package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;

/** 우분투의 프로그램이 사용자 모르게 폰 파일 쓰기를 켤 수 없다 (ADR-0078) */
class PhoneFilesCommandsTest {
    private final TestCatalog t = new TestCatalog();

    private Exit run(Entrance from, String... argv) { return t.run(from, argv).reply().exit; }

    @Test void 켜기는_폰에서_허용해야_하고_거절하면_권한_창도_뜨지_않는다() {
        t.developer = true;
        t.phone.allow = false;
        assertNotEquals(Exit.OK, run(Entrance.GUEST, "phone-files", "on"));
        assertEquals(1, t.phone.asked.size());
        assertEquals(0, t.storageAsked);
        assertNull(t.stored.get("phoneFiles"));
        t.phone.allow = true;
        assertEquals(Exit.OK, run(Entrance.GUEST, "phone-files", "on"));
        assertEquals("on", t.stored.get("phoneFiles"));
    }

    @Test void 개발자_옵션이_꺼져_있거나_서버에서는_켜지_못한다() {
        t.phone.allow = true;
        assertNotEquals(Exit.OK, run(Entrance.GUEST, "phone-files", "on"));
        t.developer = true;
        assertNotEquals(Exit.OK, run(Entrance.REMOTE, "phone-files", "on"));
        assertNull(t.stored.get("phoneFiles"));
        assertEquals(0, t.storageAsked);
    }

    @Test void 설정_명령으로_켜는_옆길은_막힌다() {
        t.developer = true;
        t.phone.allow = true;
        for (Entrance from : new Entrance[]{Entrance.GUEST, Entrance.REMOTE}) assertNotEquals(Exit.OK, run(from, "settings", "set", "phoneFiles", "on"));
        assertNull(t.stored.get("phoneFiles"));
    }

    @Test void 설정_화면의_스위치는_안드로이드의_권한만_묻고_거절하면_꺼진_채_까닭을_답한다() {
        t.storageAnswer = false;
        Reply r = t.run(Entrance.SCREEN, "phone-files", "on").reply();
        assertEquals(Exit.FAILED, r.exit);
        assertFalse(r.text.isBlank());
        assertTrue(t.phone.asked.isEmpty(), "사람이 누른 것이라 폰 허용은 다시 묻지 않는다");
        assertEquals(1, t.storageAsked);
        t.storageAnswer = true;
        assertEquals(Exit.OK, run(Entrance.SCREEN, "phone-files", "on"));
        assertEquals("on", t.stored.get("phoneFiles"));
        assertEquals(Exit.OK, run(Entrance.SCREEN, "phone-files", "off"));
        assertEquals("off", t.stored.get("phoneFiles"));
    }

    @Test void 끄기의_답과_상태는_권한이_거둬지기_전에는_꺼짐이_아니다() {
        t.developer = true;
        t.stored.put("phoneFiles", "on");
        t.storageGranted = true;
        String ending = Texts.get(R.string.phone_files_is_ending);
        assertEquals(ending, t.run(Entrance.SCREEN, "phone-files", "off").reply().text);
        assertEquals(ending, t.run(Entrance.SCREEN, "phone-files", "status").reply().text);
        assertEquals(Exit.FAILED, run(Entrance.SCREEN, "phone-files", "on"));
        assertEquals("off", t.stored.get("phoneFiles"));
        t.storageGranted = false;
        assertEquals(Texts.get(R.string.phone_files_is_off), t.run(Entrance.SCREEN, "phone-files", "status").reply().text);
    }

    @Test void 권한을_거두면_상태는_꺼짐이다() {
        t.stored.put("phoneFiles", "on");
        t.storageGranted = true;
        String on = t.run(Entrance.GUEST, "phone-files", "status").reply().text;
        t.storageGranted = false;
        String off = t.run(Entrance.GUEST, "phone-files", "status").reply().text;
        assertNotEquals(on, off);
    }
}
