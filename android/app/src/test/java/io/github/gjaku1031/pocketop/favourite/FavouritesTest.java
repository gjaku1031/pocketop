package io.github.gjaku1031.pocketop.favourite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 즐겨찾기 타일의 목록과 저장하는 글 (#157) */
class FavouritesTest {
    private static final Favourite APP = new Favourite(1, Favourite.Kind.APP, "파일", "org.kde.dolphin", "", "/usr/share/icons/hicolor/128x128/apps/x.png");
    private static final Favourite KEYS = new Favourite(2, Favourite.Kind.KEYS, "정리", "Ctrl+Shift+I", "\uf005", "");
    private static final Favourite COMMAND = new Favourite(3, Favourite.Kind.COMMAND, "백업", "rsync -a ~/a \"$B\" && echo '됐다'", "", "");

    private static Favourites all() { return Favourites.of("").with(APP).with(KEYS).with(COMMAND); }

    @Test void 저장한_글을_다시_읽으면_그대로다() {
        assertEquals(List.of(APP, KEYS, COMMAND), Favourites.of(all().save()).all());
        assertEquals(List.of(), Favourites.of(null).all());
        assertEquals(List.of(), Favourites.of("").all());
        assertTrue(Favourites.valid(""));
        assertTrue(Favourites.valid(all().save()));
    }

    @Test void 번호는_겹치지_않고_고치고_지우면_그_타일만_바뀐다() {
        assertEquals(1, Favourites.of("").next());
        assertEquals(4, all().next());
        assertEquals(4, all().without("fav:1").next());
        assertEquals("새 이름", all().replaced(KEYS.renamed("새 이름")).find("fav:2").name());
        assertEquals(List.of(APP, COMMAND), all().without("fav:2").all());
        assertNull(all().without("fav:2").find("fav:2"));
        assertEquals(List.of(APP, COMMAND), all().without("fav:2").replaced(KEYS).all(), "그새 지운 것은 되살아나지 않는다");
    }

    @Test void 꼴이_틀린_글은_통째로_받지_않는다() {
        String good = "{\"no\":1,\"kind\":\"command\",\"name\":\"a\",\"value\":\"ls\"}";
        assertTrue(Favourites.valid("[" + good + "]"));
        for (String bad : List.of("x", "{}", "[1]", "[" + good + "," + good + "]",
                "[" + good.replace("command", "script") + "]", "[" + good.replace(":1", ":0") + "]", "[" + good.replace("\"a\"", "\"\"") + "]",
                "[" + good.replace("\"a\"", "\"a\\u202eb\"") + "]", "[" + good.replace("\"ls\"", "\" \"") + "]",
                "[" + good.replace("command", "keys") + "]",
                "[" + good.replace("command", "app").replace("\"ls\"", "\"../x\"") + "]", "[" + good.replace("command", "app").replace("\"ls\"", "\"-x\"") + "]",
                "[" + good.replace("}", ",\"icon\":\"abc\"}") + "]", "[" + good.replace("}", ",\"picture\":\"/a/../b\"}") + "]")) {
            assertFalse(Favourites.valid(bad), bad);
            assertEquals(List.of(), Favourites.of(bad).all());
        }
        Favourites many = Favourites.of("");
        for (int i = 1; i <= Favourites.MAX; i++) many = many.with(new Favourite(i, Favourite.Kind.COMMAND, "a", "ls", "", ""));
        assertTrue(many.full());
        assertTrue(Favourites.valid(many.save()));
        assertFalse(Favourites.valid(many.with(new Favourite(999, Favourite.Kind.COMMAND, "a", "ls", "", "")).save()));
    }

    @Test void 이름과_명령을_다듬는다() {
        assertEquals("내 앱", Favourite.name("  내\u202e 앱\n"));
        assertNull(Favourite.name(" \u200b "));
        assertEquals(Favourite.MAX_NAME, Favourite.name("가".repeat(100)).length());
        assertEquals("ls -l", Favourite.command(" ls -l \n"));
        assertNull(Favourite.command("  "));
        assertNull(Favourite.command("a".repeat(Favourite.MAX_COMMAND + 1)));
    }

    @Test void 아이콘은_고른_것이_먼저고_없으면_종류의_것이다() {
        assertEquals("\uf005", KEYS.glyph());
        assertEquals(Favourite.Kind.KEYS.glyph, KEYS.drawn("").glyph());
    }
}
