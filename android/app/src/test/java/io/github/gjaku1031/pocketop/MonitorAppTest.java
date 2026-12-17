package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** 모니터 앱의 이름(디버그 인텐트·컴포지터에 넘기는 글자) (#48, 앱의 것은 둘만 ADR-0031 결정 1, 확장의 프로그램 #40) */
class MonitorAppTest {

    @Test
    void 디버그_인텐트의_이름으로_모니터_앱을_찾는다() {
        assertEquals(MonitorApp.DESKTOP, MonitorApp.of("ubuntu"));
        assertEquals(MonitorApp.MOONLIGHT, MonitorApp.of("moonlight"));
    }

    @Test
    void 모니터_앱은_데스크탑과_문라이트와_확장의_프로그램() {
        assertEquals(java.util.List.of(MonitorApp.DESKTOP, MonitorApp.MOONLIGHT, MonitorApp.PROGRAM), java.util.List.of(MonitorApp.values()));
    }

    @Test
    void 이름이_없거나_모르는_이름이면_열지_않는다() {
        assertNull(MonitorApp.of(null));
        assertNull(MonitorApp.of("dex"));
    }

    @Test
    void 데스크탑의_이름은_ubuntu_다() {
        // 디버그 인텐트 gui "app ubuntu" 가 데스크탑을 띄운다 (GuiService 는 늘 pocketop-desktop)
        assertEquals("ubuntu", MonitorApp.DESKTOP.id);
    }
}
