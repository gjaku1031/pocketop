package io.github.gjaku1031.pocketop.appstop;

import static io.github.gjaku1031.pocketop.appstop.StopList.Why.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** 끌 앱과 남길 앱: 이름을 박지 않고 폰의 답으로 정한다 */
class StopListTest {
    private final FakePhone phone = new FakePhone();

    private StopList read(String... asked) throws IOException { return StopList.read(phone, FakePhone.OWN, FakePhone.FAMILY, List.of(asked)); }

    @Test void 폰이_맡긴_앱은_남기고_나머지를_끈다() throws IOException {
        StopList l = read();
        assertEquals(Set.of("com.example.chat", "com.example.game", "com.example.store"), l.stop().keySet());
        assertEquals(Map.of(FakePhone.OWN, OWN, "com.example.dialer", ROLE, "com.example.sms", ROLE, "com.example.home", ROLE, "com.example.keys", KEYBOARD,
                "com.example.clock", ALARM, "com.example.alarmer", ALARM, "com.example.vpn", VPN, "com.example.reader", CONTROL, "com.example.admin", CONTROL), l.keep());
    }

    @Test void 남기라고_한_앱과_uid_를_나누는_앱도_남긴다() throws IOException {
        phone.add("com.example.chat.plugin", 10101, true, false);
        StopList l = read("com.example.chat");
        assertEquals(ASKED, l.keep().get("com.example.chat"));
        assertEquals(SHARED, l.keep().get("com.example.chat.plugin"));
    }

    @Test void 모르는_시스템_앱과_uid_를_나누면_끄지_않는다() throws IOException {
        phone.add("com.example.store.core", 10103, false, false);
        assertEquals(SHARED, read().keep().get("com.example.store"));
    }

    @Test void 지킬_것을_묻지_못하면_정하지_않는다() {
        for (String c : List.of("cmd role get-role-holders --user 0 android.app.role.DIALER", "settings", "dumpsys alarm", "dumpsys device_policy", "cmd package query-services")) {
            phone.fails.clear();
            phone.fails.add(c);
            assertThrows(IOException.class, this::read, c);
        }
    }

    @Test void 그_폰에_없는_역할은_건너뛴다() throws IOException {
        phone.fails.add("cmd role get-role-holders --user 0 android.app.role.WALLET");
        assertFalse(read().stop().isEmpty());
    }

    @Test void 마이크와_통화_중인_앱을_안다() throws IOException {
        phone.answers.put("dumpsys appops --op RECORD_AUDIO", "  Uid 10101:\n    state=fg\n    Package com.example.chat:\n      RECORD_AUDIO (allow):\n        Running start at: +3s\n"
                + "  Uid 10102:\n    Package com.example.game:\n      RECORD_AUDIO (allow):\n        Access: [fg-s] 2026-12-01\n");
        phone.answers.put("dumpsys activity services", "  * ServiceRecord{1 u0 com.example.store/.Call}\n    packageName=com.example.store\n    isForeground=true foregroundId=1 types=0x00000004\n"
                + "  * ServiceRecord{2 u0 com.example.game/.Sync}\n    packageName=com.example.game\n    isForeground=true foregroundId=1 types=0x00000001\n");
        assertEquals(Set.of("com.example.chat", "com.example.store"), StopList.busy(phone));
    }

    private static String service(String types) {
        return "  * ServiceRecord{1 u0 com.example.chat/.Rec}\n    packageName=com.example.chat\n    isForeground=true foregroundId=1" + types + " foregroundNoti=Notification(x)\n";
    }

    @Test void 안드로이드_16_의_화면_녹화를_안다() throws IOException {
        phone.answers.put("dumpsys activity services", service(" types=0x00000020"));
        assertEquals(Set.of("com.example.chat"), StopList.busy(phone));
    }

    @Test void 안드로이드_14_의_화면_녹화를_안다() throws IOException {
        phone.answers.put("dumpsys activity services", service(" types=00000020"));
        assertEquals(Set.of("com.example.chat"), StopList.busy(phone));
    }

    @Test void 안드로이드_13_은_종류를_말하지_않으니_쓰는_중으로_본다() throws IOException {
        phone.answers.put("dumpsys activity services", service(""));
        assertEquals(Set.of("com.example.chat"), StopList.busy(phone));
    }

    @Test void 기본_전화_앱이_비면_정하지_않는다() {
        phone.answers.put("cmd role get-role-holders --user 0 android.app.role.DIALER", "\n");
        assertThrows(IOException.class, this::read);
    }

    @Test void 깔려_있지_않은_이름이나_모르는_키보드로는_정하지_않는다() {
        phone.answers.put("cmd role get-role-holders --user 0 android.app.role.SMS", "null\n");
        assertThrows(IOException.class, this::read);
        phone.answers.put("cmd role get-role-holders --user 0 android.app.role.SMS", "com.example.sms\n");
        phone.answers.put("settings --user 0 get secure default_input_method", "null\n");
        assertThrows(IOException.class, this::read);
    }
}
