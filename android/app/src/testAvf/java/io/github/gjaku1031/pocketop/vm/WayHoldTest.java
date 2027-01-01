package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 가상 머신이 켜져 있으면 우분투의 길을 알려 줄 쪽이 늘 있다: 앱의 서비스가 떴는지와 상관없이 */
class WayHoldTest {
    private final List<String> did = new ArrayList<>();
    private final WayHold hold = new WayHold(new WayHold.Binding() {
        @Override public void bind() { did.add("bind"); }
        @Override public void unbind() { did.add("unbind"); }
    });

    @Test void 켜져_있는_동안_한_번만_묶고_꺼지면_놓는다() {
        hold.live(false);   // 켠 적이 없다
        assertEquals(List.of(), did);
        hold.live(true);
        hold.live(true);
        assertEquals(List.of("bind"), did);
        hold.live(false);
        hold.live(false);
        hold.live(true);
        assertEquals(List.of("bind", "unbind", "bind"), did);
    }

    /** 이름으로 묶으므로 옮기거나 지우면 컴파일로는 모른다 */
    @Test void 묶는_서비스가_있고_앱의_메인_프로세스에서_돈다() throws Exception {
        assertEquals(WayHold.SERVICE, io.github.gjaku1031.pocketop.net.WayService.class.getName());
        Matcher m = Pattern.compile("<service [^>]*\"\\.net\\.WayService\"[^>]*>").matcher(Files.readString(Path.of("src/avf/AndroidManifest.xml")));
        assertTrue(m.find());
        assertFalse(m.group().contains("android:process"), "명령 port 가 같은 프로세스에서 길을 읽는다");
    }

    /** 알림을 묻는 것은 앱의 첫 채널이 생길 때다. 설치 가이드가 까닭을 보이기 전에도 도는 쪽이라 만들면 안 된다 */
    @Test void 길을_알려_주는_쪽은_알림을_쓰지_않는다() throws Exception {
        for (String f : List.of("WayService", "AndroidOutgoing"))
            assertFalse(Files.readString(Path.of("src/avf/java/io/github/gjaku1031/pocketop/net/" + f + ".java")).contains("android.app.Notification"), f);
    }
}
