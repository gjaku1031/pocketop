package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.extension.ExtensionSettings;
import io.github.gjaku1031.pocketop.extension.MarketDesk;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.List;

/**
 * 폰 화면 다시 그리기 하나 (#458): {@link PhoneScreenState 폰 화면 상태 묶음} 하나를 받아 머리줄과 모든 페이지를 그린다.
 * 타일은 {@link PhoneScreenTiles} 가 짓는다 (#484).
 * 다시 그리는 계기는 모두 {@link PhoneScreenGather 폰 화면 상태 모으기}의 '바뀌었다' 알림(과 페이지 바꿈) → {@code PhoneScreen.redraw} → 여기 {@link #draw} 한 길이다.
 * <ul>
 * <li>타일 페이지(홈·데스크탑)는 매번 새 타일로. 마이크·카메라 페이지는 그 목록을 담았을 때(보일 때)만.</li>
 * <li>오디오 출력 페이지는 보일 때, 줄 목록이 바뀔 때만 다시 만든다: 음량 막대를 끄는 중·스크롤 중에 뷰를 갈아 끼우지 않게.</li>
 * </ul>
 * 안드로이드 클래스를 쓰지 않는다: 그리는 일은 {@link Screen} (진짜는 PhoneScreen 의 뷰, 시험은 가짜).
 */
final class PhoneScreenPages {
    /** 묶음에서 나온 것을 실제로 그리는 쪽 */
    interface Screen {
        void headline(PhoneHeadline.State s);
        void home(List<TileGrid.Tile> tiles);
        void desktop(List<TileGrid.Tile> tiles);
        void mic(List<TileGrid.Tile> tiles);
        void camera(List<TileGrid.Tile> tiles);
        /** 오디오 출력 페이지를 이 줄들로 새로 만든다 */
        void audio(List<PhoneScreenState.AudioRow> rows);
        /** 지난 알림 페이지를 이 줄들로 새로 만든다 (#16) */
        void notices(List<NoticeBoard.Row> rows);
        /** 마켓 페이지를 이것으로 그린다 (#38). settings 는 깔린 확장의 설정 항목 (#40) */
        void market(MarketDesk.State s, List<ExtensionSettings.Shown> settings);
        /** 설정 페이지를 이 값으로 그린다 (#15) */
        void settings(SettingsPage.Values v);
    }

    private final Screen screen;
    /** 오디오 출력 페이지를 마지막으로 만든 줄들 (null = 아직 없음·다시 만들어야 함) */
    private List<PhoneScreenState.AudioRow> audioShown;
    /** 지난 알림 페이지를 마지막으로 만든 줄들 */
    private List<NoticeBoard.Row> noticesShown;
    /** 마켓 페이지를 마지막으로 그린 것 */
    private MarketDesk.State marketShown;
    private List<ExtensionSettings.Shown> marketSettings;

    PhoneScreenPages(Screen screen) { this.screen = screen; }

    void draw(PhoneScreenState s) {
        screen.headline(s.headline);
        PhoneScreenTiles.Tiles t = PhoneScreenTiles.tiles(s);
        screen.home(t.home());
        screen.desktop(t.desktop());
        if (t.mic() != null) screen.mic(t.mic());
        if (t.camera() != null) screen.camera(t.camera());
        if (s.page == PhoneScreenTiles.Page.AUDIO) {
            List<PhoneScreenState.AudioRow> rows = s.audioRows();
            if (!rows.equals(audioShown)) {
                audioShown = rows;
                screen.audio(rows);
            }
        }
        if (s.page == PhoneScreenTiles.Page.NOTICES) {
            List<NoticeBoard.Row> rows = s.notices.rows();
            if (!rows.equals(noticesShown)) {
                noticesShown = rows;
                screen.notices(rows);
            }
        }
        if (s.page == PhoneScreenTiles.Page.MARKET && !(s.market.equals(marketShown) && s.extensionSettings.equals(marketSettings))) {
            marketShown = s.market;
            marketSettings = s.extensionSettings;
            screen.market(s.market, s.extensionSettings);
        }
        if (s.settings != null) screen.settings(s.settings);
    }

    /** 오디오 출력 페이지를 줄이 같아도 다음 그리기에 새로 만든다 (페이지를 새로 열 때: 음량 글을 지금 값으로) */
    void renewAudio() { audioShown = null; }

    /** 마켓 페이지를 상태가 같아도 다음 그리기에 다시 그린다 (언어가 바뀌었을 때: 칸 이름과 안내 글) */
    void renewMarket() { marketShown = null; }
}
