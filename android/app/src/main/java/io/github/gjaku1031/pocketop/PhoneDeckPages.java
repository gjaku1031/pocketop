package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.extension.MarketDesk;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.List;

/**
 * 폰 덱 다시 그리기 하나 (#458): {@link PhoneDeckState 폰 덱 상태 묶음} 하나를 받아 머리줄과 모든 페이지를 그린다.
 * 타일은 {@link PhoneDeckTiles} 가 짓는다 (#484).
 * 다시 그리는 계기는 모두 {@link PhoneDeckGather 폰 덱 상태 모으기}의 '바뀌었다' 알림(과 페이지 바꿈) → {@code PhoneDeck.redraw} → 여기 {@link #draw} 한 길이다.
 * <ul>
 * <li>타일 페이지(홈·데스크탑·문라이트 잡기 띠)는 매번 새 타일로. 마이크·카메라 페이지는 그 목록을 담았을 때(보일 때)만.</li>
 * <li>오디오 출력 페이지는 보일 때, 줄 목록이 바뀔 때만 다시 만든다: 음량 막대를 끄는 중·스크롤 중에 뷰를 갈아 끼우지 않게.</li>
 * <li>모니터 정보 페이지(#464)도 보일 때, 줄이 바뀔 때만.</li>
 * </ul>
 * 안드로이드 클래스를 쓰지 않는다: 그리는 일은 {@link Screen} (진짜는 PhoneDeck 의 뷰, 시험은 가짜).
 */
final class PhoneDeckPages {
    /** 묶음에서 나온 것을 실제로 그리는 쪽 */
    interface Screen {
        void headline(PhoneHeadline.State s);
        void home(List<TileGrid.Tile> tiles);
        void moonCapture(List<TileGrid.Tile> tiles);
        void desktop(List<TileGrid.Tile> tiles);
        void mic(List<TileGrid.Tile> tiles);
        void camera(List<TileGrid.Tile> tiles);
        /** 오디오 출력 페이지를 이 줄들로 새로 만든다 */
        void audio(List<PhoneDeckState.AudioRow> rows);
        /** 모니터 정보 페이지를 이 줄들로 새로 만든다 (#464) */
        void monitorInfo(List<MonitorSummary.Row> rows);
        /** 지난 알림 페이지를 이 줄들로 새로 만든다 (#16) */
        void notices(List<NoticeBoard.Row> rows);
        /** 마켓 페이지를 이것으로 그린다 (#38) */
        void market(MarketDesk.State s);
        /** 설정 페이지를 이 값으로 그린다 (#15) */
        void settings(SettingsPage.Values v);
    }

    private final Screen screen;
    /** 오디오 출력 페이지를 마지막으로 만든 줄들 (null = 아직 없음·다시 만들어야 함) */
    private List<PhoneDeckState.AudioRow> audioShown;
    /** 모니터 정보 페이지를 마지막으로 만든 줄들 */
    private List<MonitorSummary.Row> monitorShown;
    /** 지난 알림 페이지를 마지막으로 만든 줄들 */
    private List<NoticeBoard.Row> noticesShown;
    /** 마켓 페이지를 마지막으로 그린 것 */
    private MarketDesk.State marketShown;

    PhoneDeckPages(Screen screen) { this.screen = screen; }

    void draw(PhoneDeckState s) {
        screen.headline(s.headline);
        PhoneDeckTiles.Tiles t = PhoneDeckTiles.tiles(s);
        screen.home(t.home());
        screen.moonCapture(t.moonCapture());
        screen.desktop(t.desktop());
        if (t.mic() != null) screen.mic(t.mic());
        if (t.camera() != null) screen.camera(t.camera());
        if (s.page == PhoneDeckTiles.Page.AUDIO) {
            List<PhoneDeckState.AudioRow> rows = s.audioRows();
            if (!rows.equals(audioShown)) {
                audioShown = rows;
                screen.audio(rows);
            }
        }
        if (s.page == PhoneDeckTiles.Page.MONITOR) {
            List<MonitorSummary.Row> rows = s.monitorRows();
            if (!rows.equals(monitorShown)) {
                monitorShown = rows;
                screen.monitorInfo(rows);
            }
        }
        if (s.page == PhoneDeckTiles.Page.NOTICES) {
            List<NoticeBoard.Row> rows = s.notices.rows();
            if (!rows.equals(noticesShown)) {
                noticesShown = rows;
                screen.notices(rows);
            }
        }
        if (s.page == PhoneDeckTiles.Page.MARKET && !s.market.equals(marketShown)) {
            marketShown = s.market;
            screen.market(s.market);
        }
        if (s.settings != null) screen.settings(s.settings);
    }

    /** 오디오 출력 페이지를 줄이 같아도 다음 그리기에 새로 만든다 (페이지를 새로 열 때: 음량 글을 지금 값으로) */
    void renewAudio() { audioShown = null; }
}
