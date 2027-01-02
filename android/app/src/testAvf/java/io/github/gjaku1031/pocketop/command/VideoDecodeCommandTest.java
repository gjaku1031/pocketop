package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;

/** {@code video-decode status} 가 이 판에 있고, 묻지 않고 설치 일꾼의 답을 그대로 낸다. 답의 글은 {@code AvfSetupTest} 가 본다 */
class VideoDecodeCommandTest {
    private final Fakes.FakePhone phone = new Fakes.FakePhone();
    private String now = "꺼짐";

    @Test void 터미널에서_치면_일꾼의_지금을_답한다() {
        Commands cs = new Commands();
        EngineCommands.add(cs, (GuestCommands.Port) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {GuestCommands.Port.class}, (p, m, args) -> {
            if (m.getName().equals("videoDecode")) return now;
            throw new AssertionError(m.getName());
        }));
        for (String s : List.of("꺼짐", "쓰는 중")) {
            now = s;
            Reply r = new Exchange(cs, phone, Entrance.GUEST).run(List.of("video-decode", "status"), t -> { }).reply();
            assertFalse(r.error, r.text);
            assertEquals(s, r.text);
        }
        assertEquals(List.of(), phone.asked, "보기만 하는 명령은 허용을 묻지 않는다");
    }
}
