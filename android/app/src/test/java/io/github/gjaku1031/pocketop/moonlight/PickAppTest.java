package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.limelight.nvstream.http.NvApp;

import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * PC 의 앱 목록에서 띄울 앱 고르기 (#84 첫 실기: 이름만 넘겼더니 launch 가 appid=0, appuuid= 로 나가 Apollo 가 세션을 곧바로 끝냈다).
 * 고른 앱은 ID·UUID 를 가진 채로 연결에 넘어가야 한다.
 */
class PickAppTest {
    private final List<NvApp> apollo = List.of(
            new NvApp("Desktop", "11111111-2222-3333-4444-555555555555", 881448767, true),
            new NvApp("Steam Big Picture", "A1B2", 1093255277, true));

    @Test
    void 이름으로_고른_앱은_목록의_ID_와_UUID_를_그대로_갖는다() throws Exception {
        NvApp app = AndroidStreamEngine.pickApp(apollo, "desktop");

        assertEquals(881448767, app.getAppId());
        assertEquals("11111111-2222-3333-4444-555555555555", app.getAppUUID());
        assertTrue(app.isInitialized(), "상류 NvConnection 이 이름으로 다시 찾지 않는다 (그 길은 빈 앱으로 launch 한다)");
    }

    @Test
    void 목록에_없는_이름이면_있는_앱을_알려_주며_그만둔다() {
        AndroidStreamEngine.Refused e = assertThrows(AndroidStreamEngine.Refused.class,
                () -> AndroidStreamEngine.pickApp(apollo, "Virtual Display"));

        assertTrue(e.getMessage().contains("'Virtual Display' 앱이 없어요"), e.getMessage());
        assertTrue(e.getMessage().contains("Desktop, Steam Big Picture"), e.getMessage());
    }

    @Test
    void 목록이_비어도_그만둔다() {
        assertThrows(AndroidStreamEngine.Refused.class, () -> AndroidStreamEngine.pickApp(List.of(), "Desktop"));
    }

    @Test
    void ID_도_UUID_도_없는_앱으로는_띄우지_않는다() {
        List<NvApp> broken = List.of(new NvApp("Desktop", "", 0, false));

        AndroidStreamEngine.Refused e = assertThrows(AndroidStreamEngine.Refused.class,
                () -> AndroidStreamEngine.pickApp(broken, "Desktop"));

        assertTrue(e.getMessage().contains("ID 가 없어"), e.getMessage());
    }

    @Test
    void UUID_만_있어도_고른다() throws Exception {
        NvApp app = AndroidStreamEngine.pickApp(List.of(new NvApp("Desktop", "11111111", 0, false)), "Desktop");

        assertEquals("11111111", app.getAppUUID());
    }
}
