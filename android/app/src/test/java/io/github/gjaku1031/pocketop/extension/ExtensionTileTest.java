package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** manifest 의 타일 → 홈이 그릴 타일 (#40, 규격 3.5) */
class ExtensionTileTest {
    @Test void 예제의_타일_넷을_꼴대로_읽는다() {
        List<ExtensionTile> tiles = ExtensionTile.of(Examples.manifest(Examples.one("tiles")), "예제", "/opt/a");
        assertEquals(List.of("example.hello-tiles/note", "example.hello-tiles/top", "example.hello-tiles/term", "example.hello-tiles/stream"),
                tiles.stream().map(ExtensionTile::home).toList());
        assertEquals(List.of(ExtensionPress.How.GUEST, ExtensionPress.How.TERMINAL, ExtensionPress.How.MONITOR, ExtensionPress.How.BUILTIN),
                tiles.stream().map(t -> t.press().how()).toList());
        assertEquals("\uf040", tiles.get(0).glyph());
        assertTrue(tiles.get(0).label().contains("메모"));
        assertNull(tiles.get(1).sub());
        assertEquals("/opt/a/icons/term.png", tiles.get(2).picture());
        assertNull(tiles.get(2).glyph());
        assertTrue(tiles.get(2).press().inDesktop());
        assertEquals("game-streaming", tiles.get(3).press().builtin());
    }

    @Test void 이름의_안_보이는_글자를_빼고_글꼴의_자리가_아닌_코드는_기본_아이콘이다() {
        Map<String, Object> json = Examples.one("tiles");
        Examples.set(json, "/tiles/0/label", Map.of("en", "Set\u202etings"));
        Examples.set(json, "/tiles/0/icon", "nf:0041");
        ExtensionTile t = ExtensionTile.of(Examples.manifest(json), "예제", "/opt/a").get(0);
        assertEquals("\u2068Settings\u2069", t.label());
        assertNull(t.glyph());
        assertNull(t.picture());
    }

    @Test void 우분투를_쓰지_않는_기능은_우분투_없이도_움직인다() {
        List<ExtensionTile> tiles = ExtensionTile.of(Examples.manifest(Examples.one("tiles")), "예제", "/opt/a");
        assertEquals("우분투가 필요해요", tiles.get(0).resting(false, false));
        assertNull(tiles.get(0).resting(true, false));
        assertNull(tiles.get(3).resting(false, false));
        ExtensionTile desktop = new ExtensionTile("a.b", "", "x", null, null, "x", null,
                new ExtensionPress("a.b", ExtensionRun.Kind.TILE, "x", "x", ExtensionPress.How.GUEST, null, false), true);
        assertEquals("데스크탑이 필요해요", desktop.resting(true, false));
        assertNull(desktop.resting(true, true));
    }

    @Test void 폰에만_있는_확장의_명령_타일은_우분투가_있어도_쉰다() {
        List<ExtensionTile> tiles = ExtensionTile.of(Examples.manifest(Examples.one("tiles")), "예제", "/opt/a").stream().map(ExtensionTile::onPhone).toList();
        assertEquals("우분투가 필요해요", tiles.get(0).resting(false, false));
        assertEquals("우분투에 설치되지 않았어요", tiles.get(0).resting(true, true));
        assertNull(tiles.get(3).resting(false, false), "앱에 든 기능은 폰에서 된다");
        for (ExtensionTile t : tiles) assertNull(t.picture(), "그림의 자리는 게스트의 설치 폴더다");
    }
}
