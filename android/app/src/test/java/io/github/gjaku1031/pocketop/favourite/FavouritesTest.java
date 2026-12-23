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
                "[" + good.replace(":1", ":0") + "]", "[" + good.replace("\"a\"", "\"\"") + "]",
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

    @Test void 모르는_종류의_타일은_보이지_않을_뿐_버리지_않는다() {
        String later = "{\"no\":9,\"kind\":\"later-kind\",\"name\":\"뒤 판의 것\",\"value\":\"x\",\"more\":true}";
        String saved = "[" + later + "," + all().save().substring(1);
        assertTrue(Favourites.valid(saved));
        Favourites f = Favourites.of(saved);
        assertEquals(List.of(APP, KEYS, COMMAND), f.all());
        assertEquals(10, f.next(), "그 번호를 다시 쓰지 않는다");
        assertTrue(f.has("fav:9"), "단 그림도 지우지 않는다");
        assertTrue(f.has("fav:1"));
        assertFalse(f.has("fav:5"));
        String again = f.without("fav:1").replaced(KEYS.renamed("새 이름")).with(new Favourite(10, Favourite.Kind.COMMAND, "a", "ls", "", "")).save();
        assertTrue(again.contains("later-kind") && again.contains("more"), again);
        assertFalse(Favourites.valid("[" + later + "," + later + "]"), "번호가 겹친다");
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

    private static Favourite made(Favourite.Kind kind, String value) { return new Favourite(1, kind, Favourite.autoName(kind, value), value, "", ""); }

    @Test void 저절로_붙은_이름은_할_일을_바꾸면_따라간다() {
        Favourite c = made(Favourite.Kind.COMMAND, "/usr/bin/rsync -a ~/a ~/b");
        assertEquals("rsync", c.name());
        c = c.valued("~/bin/backup.sh --all");
        assertEquals("backup.sh", c.name());
        assertEquals("touch", c.valued("touch ~/x").name(), "두 번째로 바꿔도 따라간다");
        assertEquals("rsync", made(Favourite.Kind.COMMAND, "rsync -a").valued("rsync -b").name());
        assertEquals("Meta", made(Favourite.Kind.KEYS, "Ctrl+A").valued("Meta").name());
        Favourite longName = made(Favourite.Kind.COMMAND, "a".repeat(60));
        assertEquals("ls", longName.valued("ls").name(), "길어서 잘린 이름도 저절로 붙은 것이다");
    }

    @Test void 사람이_적은_이름은_할_일을_바꿔도_그대로다() {
        assertEquals("백업", COMMAND.valued("ls").name());
        assertEquals("정리", KEYS.valued("Meta").name());
        assertEquals("내 것", made(Favourite.Kind.COMMAND, "ls").renamed("내 것").valued("pwd").name());
    }

    @Test void 새_할_일에서_이름을_지을_수_없으면_앞의_이름이_남는다() {
        assertNull(Favourite.autoName(Favourite.Kind.COMMAND, "/opt/ x"));
        Favourite f = made(Favourite.Kind.COMMAND, "ls").valued("/opt/ x");
        assertEquals("ls", f.name());
        assertTrue(f.valid());
    }
}
