package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 디버그 {@code gui page} 답의 타일 목록 글 (#482 T25: 실기에서 페이지마다 타일을 글로 떠 머지 전후를 견준다) */
class TileGridDescribeTest {
    @Test void 타일마다_id_아이콘_코드포인트_이름_부제_켜짐_흐림() {
        TileGrid.Tile a = new TileGrid.Tile("ubuntu", "\uf31b", "우분투 데스크톱");
        a.sub = "KDE Plasma";
        a.on = true;
        TileGrid.Tile b = new TileGrid.Tile("wireless", "\udb80\udc02", "무선 디버깅");
        b.sub = "꺼짐";
        b.dim = true;
        TileGrid.Tile c = new TileGrid.Tile("home", "", "홈");
        TileGrid.Tile d = new TileGrid.Tile("notices", "\uf0f3", "알림");
        d.alert = true;
        d.badge = "3";
        assertEquals("ubuntu|U+F31B|우분투 데스크톱|KDE Plasma|켜짐 ; wireless|U+F0002|무선 디버깅|꺼짐|흐림 ; home|-|홈|-|- ; (빈칸) ; notices|U+F0F3|알림|-|강조·배지 3", TileGrid.describe(List.of(a, b, c, TileGrid.Tile.blank(), d)));
        assertEquals("(타일 없음)", TileGrid.describe(List.of()));
    }

    @Test void 아이콘_이미지를_고른_타일은_이미지라고_적는다() {
        TileGrid.Tile a = new TileGrid.Tile("fav:1", "\uf005", "내 타일");
        a.image = "fav=1.gif";
        TileGrid.Tile b = new TileGrid.Tile("settings", "\uf013", "설정");
        b.image = "settings.png";
        b.on = true;
        assertEquals("fav:1|U+F005|내 타일|-|이미지 ; settings|U+F013|설정|-|켜짐·이미지", TileGrid.describe(List.of(a, b)));
    }
}
