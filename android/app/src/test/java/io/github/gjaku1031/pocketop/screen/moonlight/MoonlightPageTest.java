package io.github.gjaku1031.pocketop.screen.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.screen.moonlight.MoonlightPage.Action;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream.State;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** 폰 화면 문라이트 페이지의 상태 띠 단추·상태 이름 (#282), 손으로 누를 것만 (#303) */
class MoonlightPageTest {
    @Test
    void 가로_S24U_에서_오른쪽은_굴리지_않고_든다() {
        // rc5 사용자 화면 (2340×1080px, 밀도 2.625): 오른쪽 굴림 칸은 y 125px 에서 바닥 여백 8dp 위까지 = 약 356dp.
        // 묶음 제목 한 줄(16sp)은 56px ≈ 21.4dp. 연결된 PC 가 있어 관리 단추 셋이 다 나온 가장 긴 경우
        float view = (1080 - 125) / 2.625f - 8;
        float h = MoonlightPage.rightHeight(21.4f, 6, 3, 2);
        assertTrue(h <= view - 8, "오른쪽 " + h + "dp 가 " + view + "dp 에 들지 않는다");
        // 전에는 제목 줄 'PC 이름' 과 주소 줄이 따로라 약 363dp 로 7dp 넘쳐 막대가 늘 보이고 거의 움직이지 않았다
        assertTrue(h + 21.4f + MoonlightPage.SECTION_GAP_TWO > view);
    }

    @Test
    void 가로_폰은_두_쪽이고_세로나_모르는_너비는_한_쪽() {
        // S24U 가로의 폰 화면 왼쪽 칸 ≈ 570dp (밀도 2.8), 세로 ≈ 384dp
        assertTrue(MoonlightPage.twoPanes(Math.round(570 * 2.8f), 2.8f));
        assertFalse(MoonlightPage.twoPanes(Math.round(384 * 2.8f), 2.8f));
        assertFalse(MoonlightPage.twoPanes(0, 2.8f));
    }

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
        assertTrue(MoonlightPage.idleHint(State.IDLE, true, MonitorApp.MOONLIGHT).contains("‘연결’"));
        assertTrue(MoonlightPage.idleHint(State.IDLE, true, MonitorApp.DESKTOP).contains("‘모니터에 띄우기’"));
    }

    @Test
    void 상태_띠의_단추는_붙기_끊기만() {
        // PC 추가·관리·화질은 아래의 줄에 있다 (#31), 커서 단추는 #400 에서 걷어냄
        assertEquals(List.of(Action.SHOW_ON_MONITOR, Action.CONNECT, Action.DISCONNECT), List.of(Action.values()));
    }

    @Test
    void PC_가_없으면_이_페이지의_PC_추가를_가리킨다() {
        assertTrue(MoonlightPage.idleHint(State.IDLE, false, MonitorApp.MOONLIGHT).contains("‘PC 추가’"));
    }

    @Test
    void PC_가_없으면_Apollo_를_까는_것부터_네_단계를_보인다() {
        List<MoonlightPage.Step> g = MoonlightPage.guide(false);
        assertEquals(List.of("PC에 Apollo 설치", "PC에서 처음 설정", "폰에서 PC 추가하기", "안 될 때"), g.stream().map(MoonlightPage.Step::title).toList());
        assertEquals("https://github.com/ClassicOldSong/Apollo/releases", g.get(0).url());
        assertTrue(g.get(0).text().contains("Sunshine"));
        assertTrue(g.get(1).text().contains("https://localhost:47990"));
        assertEquals(List.of(false, false, true, false), g.stream().map(MoonlightPage.Step::addPc).toList(), "'PC 추가' 단추는 셋째 단계에만");
        assertTrue(g.get(2).text().contains("PIN"));
    }

    @Test
    void PC_가_하나라도_있으면_안내가_없다() {
        assertEquals(List.of(), MoonlightPage.guide(true));
    }

    @Test
    void 고르지_않은_PC_는_선택_단추와_주소만() {
        MoonlightPage.PcLook l = MoonlightPage.pcLook(State.IDLE, false);
        assertNull(l.state());
        assertEquals("선택", l.action());
        assertEquals("선택", MoonlightPage.pcLook(State.STREAMING, false).action(), "다른 PC 가 붙어 있어도 고를 수 있다");
    }

    @Test
    void 고른_PC_는_연결이_없을_때만_연결_단추() {
        assertEquals(new MoonlightPage.PcLook("선택한 PC", MoonlightPage.Tone.ON, "연결"), MoonlightPage.pcLook(State.IDLE, true));
        assertEquals(new MoonlightPage.PcLook("연결 중…", MoonlightPage.Tone.CAUTION, null), MoonlightPage.pcLook(State.CONNECTING, true));
        assertEquals(new MoonlightPage.PcLook("연결됨", MoonlightPage.Tone.ON, null), MoonlightPage.pcLook(State.STREAMING, true));
        assertNull(MoonlightPage.pcLook(State.PAIRING, true).action(), "페어링 중에는 누를 일이 없다 (끊기는 상태 띠)");
    }
}
