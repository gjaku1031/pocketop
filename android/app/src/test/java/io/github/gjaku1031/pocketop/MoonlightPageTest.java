package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.MoonlightPage.Action;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream.State;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** 폰 덱 문라이트 페이지의 상태 띠 단추·상태 이름 (#282), 손으로 누를 것만 (#303) */
class MoonlightPageTest {
    @Test
    void 영상이_오는_중이면_끊기만() {
        // 커서 단추(#281)는 #400 에서 걷어냈다: 마우스는 상대 모드 하나, 커서는 영상 속 PC 커서 하나
        assertEquals(Collections.singletonList(Action.DISCONNECT), MoonlightPage.actions(State.STREAMING, MonitorApp.MOONLIGHT, true));
    }

    @Test
    void 모니터가_문라이트이고_연결이_없으면_연결() {
        assertEquals(Collections.singletonList(Action.CONNECT), MoonlightPage.actions(State.IDLE, MonitorApp.MOONLIGHT, true));
    }

    @Test
    void 모니터가_다른_앱이면_모니터에_띄우기() {
        assertEquals(Collections.singletonList(Action.SHOW_ON_MONITOR), MoonlightPage.actions(State.IDLE, MonitorApp.DESKTOP, true));
        // 페어링은 모니터 앱과 무관하게 이어진다: 그만두려면 끊기
        assertEquals(Arrays.asList(Action.SHOW_ON_MONITOR, Action.DISCONNECT),
                MoonlightPage.actions(State.PAIRING, MonitorApp.DESKTOP, true));
    }

    @Test
    void PC_가_없으면_연결이_없다() {
        assertEquals(Collections.emptyList(), MoonlightPage.actions(State.IDLE, MonitorApp.MOONLIGHT, false));
        assertEquals(Collections.singletonList(Action.SHOW_ON_MONITOR), MoonlightPage.actions(State.IDLE, MonitorApp.DESKTOP, false));
    }

    @Test
    void 상태_이름은_한국어() {
        assertEquals("연결됨", MoonlightPage.stateTitle(State.STREAMING, true));
        assertEquals("연결 중", MoonlightPage.stateTitle(State.CONNECTING, true));
        assertEquals("페어링 중", MoonlightPage.stateTitle(State.PAIRING, false));
        assertEquals("연결 안 됨", MoonlightPage.stateTitle(State.IDLE, true));
        assertEquals("PC 없음", MoonlightPage.stateTitle(State.IDLE, false));
    }

    @Test
    void 안내는_연결이_없을_때만() {
        assertNull(MoonlightPage.idleHint(State.STREAMING, true, MonitorApp.MOONLIGHT));
        assertTrue(MoonlightPage.idleHint(State.IDLE, true, MonitorApp.MOONLIGHT).contains("'연결'"));
        assertTrue(MoonlightPage.idleHint(State.IDLE, true, MonitorApp.DESKTOP).contains("'모니터에 띄우기'"));
    }

    @Test
    void 상태_띠의_단추는_붙기_끊기만() {
        // PC 추가·관리·화질은 아래의 줄에 있다 (#31), 커서 단추는 #400 에서 걷어냄
        assertEquals(List.of(Action.SHOW_ON_MONITOR, Action.CONNECT, Action.DISCONNECT), List.of(Action.values()));
    }

    @Test
    void PC_가_없으면_이_페이지의_PC_추가를_가리킨다() {
        assertTrue(MoonlightPage.idleHint(State.IDLE, false, MonitorApp.MOONLIGHT).contains("'PC 추가'"));
        assertTrue(MoonlightPage.noPc().contains("'PC 추가'"));
        assertTrue(MoonlightPage.noPc().contains("PIN"));
    }
}
