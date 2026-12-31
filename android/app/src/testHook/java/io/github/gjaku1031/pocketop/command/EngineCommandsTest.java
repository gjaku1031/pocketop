package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** 지금 판에만 있는 명령: Wine 준비와 영상 해독 ({@link EngineCommands}) */
class EngineCommandsTest {
    /** 가짜 설치 일꾼과 명령을 부르는 손 */
    private final GuestCommandsTest ubuntu = new GuestCommandsTest();

    /** 상시 알림의 '다시 시도' 와 같은 일: 시작하지 못하면 까닭을 그대로 */
    @Test void Windows_프로그램_다시_준비는_못_한_까닭을_알린다() {
        ubuntu.refused = () -> "네트워크 없음";
        Reply r = ubuntu.run("ubuntu_wine_finish", Map.of());
        assertTrue(r.error);
        assertTrue(r.text.contains("네트워크 없음"), r.text);
        ubuntu.refused = null;
        assertFalse(ubuntu.run("ubuntu_wine_finish", Map.of()).error);
        assertEquals(List.of("wine finish", "wine finish"), ubuntu.did);
        ubuntu.installed = false;
        assertTrue(ubuntu.run("ubuntu_wine_finish", Map.of()).error, "우분투가 없으면 부르지 않는다");
        assertEquals(2, ubuntu.did.size());
    }

    @Test void 다시_준비가_안_됐으면_까닭과_그_일의_로그로_끝난다() {
        ubuntu.failure = () -> Texts.get(R.string.fail_no_host);
        Reply r = Texts.inTerminal(() -> ubuntu.run("ubuntu_wine_finish", Map.of()));
        assertEquals(Exit.FAILED, r.exit);
        assertTrue(r.text.contains(Texts.inTerminal(() -> Texts.get(R.string.fail_no_host))) && r.text.endsWith("앞 줄\n끝 줄"), r.text);
    }

    /** 상시 알림의 '나중에' 와 같은 일 */
    @Test void 나중에는_붙잡은_데스크톱이_있을_때만_된다() {
        assertTrue(ubuntu.run("ubuntu_wine_later", Map.of()).error);
        ubuntu.wineHolding = true;
        assertFalse(ubuntu.run("ubuntu_wine_later", Map.of()).error);
        assertEquals(List.of("wine later", "wine later"), ubuntu.did);
    }

    @Test void 영상_해독은_지금_상태를_말한다() {
        assertEquals("해독 상태", ubuntu.run("video_decode_status", Map.of()).text);
    }
}
