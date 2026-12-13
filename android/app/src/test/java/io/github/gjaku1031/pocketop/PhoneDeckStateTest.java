package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.camera.CameraList;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 폰 덱 상태 묶음과 다시 그리기 하나 (#458): 모든 페이지가 묶음 하나로 그린다 */
class PhoneDeckStateTest {
    /** 그린 것을 적어 두는 가짜 화면 */
    private static final class FakeScreen implements PhoneDeckPages.Screen {
        final List<List<PhoneDeckState.AudioRow>> audioBuilt = new ArrayList<>();
        final List<List<MonitorSummary.Row>> monitorBuilt = new ArrayList<>();
        List<TileGrid.Tile> home, desktop, mic, camera;
        int marketDrawn;

        @Override public void headline(PhoneHeadline.State s) { }
        @Override public void home(List<TileGrid.Tile> tiles) { home = tiles; }
        @Override public void moonCapture(List<TileGrid.Tile> tiles) { }
        @Override public void desktop(List<TileGrid.Tile> tiles) { desktop = tiles; }
        @Override public void mic(List<TileGrid.Tile> tiles) { mic = tiles; }
        @Override public void camera(List<TileGrid.Tile> tiles) { camera = tiles; }
        @Override public void audio(List<PhoneDeckState.AudioRow> rows) { audioBuilt.add(rows); }
        @Override public void monitorInfo(List<MonitorSummary.Row> rows) { monitorBuilt.add(rows); }
        @Override public void notices(List<NoticeBoard.Row> rows) { }
        @Override public void market(io.github.gjaku1031.pocketop.extension.MarketDesk.State s) { marketDrawn++; }
        @Override public void settings(SettingsPage.Values v) { }
    }

    private static MonitorSummary dell(double hz) {
        return new MonitorSummary("DELL S2725DC", 2560, 1440, hz, List.of(60, 120), 120, 16,
                io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus.APPLIED, null);
    }

    @Test void 묶음의_모니터_요약으로_모니터_타일과_정보_페이지를_그린다() {
        // #464: 모니터 정보는 머리줄 글이 아니라 홈 ⓘ 타일과 모니터 정보 페이지. 페이지는 보일 때, 줄이 바뀔 때만 다시 만든다
        FakeScreen screen = new FakeScreen();
        PhoneDeckPages pages = new PhoneDeckPages(screen);
        pages.draw(new PhoneDeckState.Builder().monitor(dell(119.998)).build());
        assertEquals("DELL · 120Hz", screen.home.get(2).sub);
        assertEquals(0, screen.monitorBuilt.size(), "정보 페이지가 안 보이면 만들지 않는다");
        PhoneDeckState.Builder on = new PhoneDeckState.Builder().page(PhoneDeckTiles.Page.MONITOR).monitor(dell(119.998));
        pages.draw(on.build());
        pages.draw(on.capture(false, false).build());
        assertEquals(1, screen.monitorBuilt.size(), "줄이 그대로면 다시 만들지 않는다");
        pages.draw(on.monitor(dell(59.951)).build());
        assertEquals(2, screen.monitorBuilt.size(), "주사율이 바뀌면 다시");
    }

    @Test void 마켓_페이지는_보일_때_바뀐_것만_그린다() {
        FakeScreen screen = new FakeScreen();
        PhoneDeckPages pages = new PhoneDeckPages(screen);
        pages.draw(new PhoneDeckState.Builder().build());
        assertEquals(0, screen.marketDrawn);
        PhoneDeckState.Builder on = new PhoneDeckState.Builder().page(PhoneDeckTiles.Page.MARKET);
        pages.draw(on.build());
        pages.draw(on.capture(false, false).build());
        assertEquals(1, screen.marketDrawn, "다른 것이 바뀌었을 때 뷰를 갈아 끼우면 누르던 것이 사라진다");
        pages.draw(on.market(new io.github.gjaku1031.pocketop.extension.MarketDesk.State(null, true, false, null, null, List.of())).build());
        assertEquals(2, screen.marketDrawn);
    }

    private static PhoneDeckState.Builder audioPage() {
        return new PhoneDeckState.Builder().page(PhoneDeckTiles.Page.AUDIO).audio("auto", "외장 모니터 (HDMI)")
                .output("9:HDMI", "외장 모니터 (HDMI)").output("2:", "폰 스피커");
    }

    @Test void 이어폰을_연결하거나_빼면_오디오_출력_페이지를_다시_만든다() {
        // #448 의 뜻: 블루투스 이어폰이 붙으면 출력 장치 목록에 바로 보인다 (예전엔 audioWatch 가 타일만 다시 그려 그대로였다)
        FakeScreen screen = new FakeScreen();
        PhoneDeckPages pages = new PhoneDeckPages(screen);
        pages.renewAudio();
        pages.draw(audioPage().build());
        assertEquals(1, screen.audioBuilt.size(), "페이지를 열면 만든다");

        pages.draw(audioPage().output("8:Buds", "블루투스 · Buds").build());
        assertEquals(2, screen.audioBuilt.size(), "이어폰이 붙으면 다시 만든다");
        assertEquals("블루투스 · Buds", screen.audioBuilt.get(1).get(3).label);

        pages.draw(audioPage().build());
        assertEquals(3, screen.audioBuilt.size(), "이어폰이 빠지면 다시 만든다");
        assertEquals(3, screen.audioBuilt.get(2).size());
    }

    @Test void 줄_목록이_그대로면_오디오_출력_페이지를_다시_만들지_않는다() {
        // 음량 막대를 끄는 중·스크롤 중에 다른 계기(MCP·사용 중)로 다시 그려도 뷰를 갈아 끼우지 않는다
        FakeScreen screen = new FakeScreen();
        PhoneDeckPages pages = new PhoneDeckPages(screen);
        pages.draw(audioPage().build());
        pages.draw(audioPage().capture(false, true).build());
        pages.draw(audioPage().build());
        assertEquals(1, screen.audioBuilt.size());

        pages.draw(audioPage().audio("2:", "폰 스피커").build());
        assertEquals(2, screen.audioBuilt.size(), "출력을 고르면 켜진 줄이 바뀌어 다시 만든다");
        assertTrue(screen.audioBuilt.get(1).get(2).on);
        assertEquals("지금: 폰 스피커", screen.audioBuilt.get(1).get(0).sub);

        pages.renewAudio();
        pages.draw(audioPage().audio("2:", "폰 스피커").build());
        assertEquals(3, screen.audioBuilt.size(), "페이지를 새로 열면 같은 줄이어도 만든다 (음량 글을 지금 값으로)");
    }

    @Test void 오디오_출력_페이지가_안_보이면_만들지_않는다() {
        FakeScreen screen = new FakeScreen();
        PhoneDeckPages pages = new PhoneDeckPages(screen);
        pages.draw(audioPage().page(PhoneDeckTiles.Page.DESKTOP).build());
        pages.draw(audioPage().page(PhoneDeckTiles.Page.DESKTOP).output("8:Buds", "블루투스 · Buds").build());
        assertEquals(0, screen.audioBuilt.size());
        assertNull(screen.mic, "마이크·카메라 목록은 그 페이지가 보일 때만");
        assertNull(screen.camera);
    }

    @Test void 데스크탑_카메라가_끄기면_부제는_끔() {
        // 데스크탑 페이지에서는 카메라 목록을 읽지 않는다: 키에서 이름을 푼다. 끄기는 방향 없이 '끔' (예전엔 'off · 가로')
        FakeScreen screen = new FakeScreen();
        new PhoneDeckPages(screen).draw(new PhoneDeckState.Builder().page(PhoneDeckTiles.Page.DESKTOP).camera(CameraList.OFF, "landscape", null).build());
        TileGrid.Tile cam = screen.desktop.get(5);
        assertEquals("camera", cam.id);
        assertEquals("끔", cam.sub);
        assertEquals(PhoneDeckTiles.I_CAMERA_OFF, cam.icon);
    }
}
