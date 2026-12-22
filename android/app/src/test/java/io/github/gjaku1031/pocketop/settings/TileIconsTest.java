package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.backup.ImportRule;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 홈 타일의 아이콘 이미지의 짝과 파일 이름, 크기 한도, 치우기 (사용자 12-15) */
class TileIconsTest {
    @Test void 짝을_저장하고_다시_읽는다() {
        TileIcons t = TileIcons.of("").with("fav:3", TileIcons.Kind.GIF).with("ubuntu", TileIcons.Kind.JPEG).with("weather/now", TileIcons.Kind.WEBP);
        assertEquals("fav:3=gif,ubuntu=jpg,weather/now=webp", t.save());
        assertEquals(t, TileIcons.of(t.save()));
        assertEquals("fav=3.gif", t.file("fav:3"));
        assertEquals("weather+now.webp", t.file("weather/now"));
        assertNull(t.file("settings"));
    }

    @Test void 같은_타일에_다시_고르면_바뀌고_기본으로_되돌리면_빠진다() {
        TileIcons t = TileIcons.of("ubuntu=gif").with("ubuntu", TileIcons.Kind.PNG);
        assertEquals("ubuntu=png", t.save());
        assertTrue(t.without("ubuntu").isEmpty());
        assertEquals(t, t.without("settings"), "없는 타일은 그대로");
    }

    @Test void 없앤_타일의_그림은_치울_때_빠진다() {
        TileIcons t = TileIcons.of("weather/now=png,market=gif,fav:1=jpg");
        TileIcons.Tidy d = t.tidy(t.files(), io.github.gjaku1031.pocketop.settings.HomeSlots::gone);
        assertEquals("fav:1=jpg", d.kept().save());
        assertEquals(2, d.delete().size(), "확장 타일과 마켓 타일의 그림");
    }

    @Test void 파일_이름은_id_마다_다르고_폴더를_벗어나지_않는다() {
        Set<String> seen = new java.util.HashSet<>();
        for (String id : List.of("a:b", "a/b", "a.b", "a-b", "ab", "a::b", "a/:b"))
            assertTrue(seen.add(TileIcons.fileName(id, TileIcons.Kind.PNG)), id);
        for (String f : seen) assertFalse(f.contains("/") || f.contains(":"), f);
    }

    @Test void 꼴이_틀린_짝은_읽지_않는다() {
        assertEquals("ubuntu=png", TileIcons.of("ubuntu=png,a b=png,UP=png,a=bmp,=png,b").save());
        assertTrue(TileIcons.valid(""));
        assertTrue(TileIcons.valid("fav:1=gif,ubuntu=jpg"));
        assertFalse(TileIcons.valid("ubuntu=png,a b=png"));
        assertFalse(TileIcons.valid("ubuntu=svg"));
        assertNull(TileIcons.of("").with("a b", TileIcons.Kind.PNG));
        assertEquals("..+x.png", TileIcons.fileName("../x", TileIcons.Kind.PNG), "id 의 / 는 파일 이름에 남지 않아 폴더를 벗어나지 않는다");
    }

    @Test void 짝_수에_한도가_있다() {
        TileIcons t = TileIcons.of("");
        for (int i = 0; i < 200; i++) t = t.with("fav:" + i, TileIcons.Kind.PNG);
        assertNull(t.with("fav:200", TileIcons.Kind.PNG));
        assertEquals(t, t.with("fav:7", TileIcons.Kind.PNG), "이미 있는 타일은 바꿀 수 있다");
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 201; i++) many.add("fav:" + i + "=png");
        assertFalse(TileIcons.valid(String.join(",", many)));
    }

    @Test void 설정_가져오기_규칙과_설정_파일() {
        assertEquals(String.class, ImportRule.RULE.type("pocketop", PocketopSettings.TILE_ICONS));
        assertTrue(ImportRule.RULE.valid("pocketop", PocketopSettings.TILE_ICONS, "fav:1=gif"));
        assertFalse(ImportRule.RULE.valid("pocketop", PocketopSettings.TILE_ICONS, "fav:1=exe"));
        assertTrue(SettingsFile.deviceOnly("pocketop", PocketopSettings.TILE_ICONS), "그림 파일은 이 폰에만 있어 설정 파일로는 옮기지 않는다");
    }

    @Test void 움직이는_그림은_5MB_까지() {
        assertEquals(5 * 1024 * 1024, TileIcons.MAX_BYTES);
        assertTrue(TileIcons.Kind.GIF.mayMove());
        assertTrue(TileIcons.Kind.WEBP.mayMove());
        assertFalse(TileIcons.Kind.PNG.mayMove());
        assertFalse(TileIcons.Kind.JPEG.mayMove());
    }

    @Test void 정지_그림은_타일의_두_배쯤으로_줄인다() {
        assertEquals(800, TileIcons.stillSide(400));
        assertEquals(768, TileIcons.stillSide(0), "타일 크기를 아직 모른다");
        assertEquals(1024, TileIcons.stillSide(2000));
        assertEquals(256, TileIcons.stillSide(50));
        assertArrayEquals(new int[] {800, 600}, TileIcons.fit(4000, 3000, 800));
        assertArrayEquals(new int[] {450, 800}, TileIcons.fit(2250, 4000, 800));
        assertArrayEquals(new int[] {300, 200}, TileIcons.fit(300, 200, 800), "작은 것은 키우지 않는다");
    }

    @Test void 파일_머리로_종류를_가른다() {
        assertEquals(TileIcons.Kind.GIF, TileIcons.Kind.sniff(ascii("GIF89a....")));
        assertEquals(TileIcons.Kind.WEBP, TileIcons.Kind.sniff(ascii("RIFF\0\0\0\0WEBPVP8X")));
        assertEquals(TileIcons.Kind.PNG, TileIcons.Kind.sniff(new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10}));
        assertEquals(TileIcons.Kind.JPEG, TileIcons.Kind.sniff(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0}));
        assertNull(TileIcons.Kind.sniff(ascii("\0\0\0\u0018ftypheic")), "HEIF 는 안드로이드가 읽어 정지 그림으로");
        assertNull(TileIcons.Kind.sniff(new byte[] {'G', 'I'}));
        assertNull(TileIcons.Kind.sniff(ascii("RIFF\0\0\0\0WAVE")));
    }

    @Test void 치우면_파일이_없는_짝과_사라진_타일의_짝을_빼고_짝_없는_파일을_지운다() {
        TileIcons t = TileIcons.of("fav:1=gif,fav:2=png,ubuntu=jpg,weather/now=png");
        TileIcons.Tidy tidy = t.tidy(List.of("fav=1.gif", "fav=2.png", "weather+now.png", "ubuntu.png", "icon42.part"), id -> id.equals("fav:2"));
        assertEquals("fav:1=gif,weather/now=png", tidy.kept().save(), "ubuntu 는 파일이 없고 fav:2 는 지운 즐겨찾기다. 지금 없는 확장의 타일은 남는다");
        assertEquals(List.of("fav=2.png", "icon42.part", "ubuntu.png"), tidy.delete());
        assertEquals(List.of(), tidy.kept().tidy(List.of("fav=1.gif", "weather+now.png"), id -> false).delete());
    }

    private static byte[] ascii(String s) { return s.getBytes(StandardCharsets.ISO_8859_1); }
}
