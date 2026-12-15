package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 폰 화면의 배경을 테마와 확장들이 바꾸고 빠질 때 (#40, 규격 6장) */
class WallpaperTurnsTest {
    private final FakePocketop phone = new FakePocketop();
    private final WallpaperTurns turns = new WallpaperTurns(phone);

    private void choose(String who, String image) throws IOException { turns.set(who, "/" + image, new File(image), true, Map.of()); }
    private void again(String who, String image) throws IOException { turns.set(who, "/" + image, new File(image), false, Map.of()); }
    private void leave(String who) throws IOException { turns.set(who, "", null, false, Map.of()); }
    private String seen() { return phone.get(PocketopSettings.PHONE_WALLPAPER); }

    @Test void 나중에_고른_것이_보이고_빠지면_바로_앞의_것이_보인다() throws Exception {
        choose(WallpaperTurns.THEME, "theme.png");
        choose("a.b", "one.png");
        choose("c.d", "two.png");
        assertEquals("kept-two.png", seen());
        leave("c.d");
        assertEquals("kept-one.png", seen());
        leave("a.b");
        assertEquals("kept-theme.png", seen());
        leave(WallpaperTurns.THEME);
        assertEquals(Map.of(), phone.saved, "아무도 없으면 처음과 같다");
        assertEquals(Set.of(), phone.pictures);
    }

    @Test void 먼저_고른_쪽이_먼저_빠져도_보이는_것은_그대로다() throws Exception {
        choose(WallpaperTurns.THEME, "theme.png");
        choose("a.b", "one.png");
        leave(WallpaperTurns.THEME);
        assertEquals("kept-one.png", seen());
        leave("a.b");
        assertNull(seen(), "해제한 테마의 배경으로 돌아가지 않는다");
    }

    @Test void 다시_고르면_맨_뒤로_가고_사람이_고르지_않은_바뀜은_제자리다() throws Exception {
        choose("a.b", "one.png");
        choose(WallpaperTurns.THEME, "theme.png");
        again("a.b", "new.png");
        assertEquals("kept-theme.png", seen(), "우분투와 함께 돌아온 값이 보이던 것을 가리지 않는다");
        again("c.d", "two.png");
        assertEquals("kept-theme.png", seen(), "차례에 없던 쪽은 맨 앞으로");
        choose("a.b", "one.png");
        assertEquals("kept-one.png", seen());
        assertEquals(Map.of("a.b", "/one.png", "c.d", "/two.png", WallpaperTurns.THEME, "/theme.png"), turns.sources());
        assertEquals(Set.of("kept-one.png", "kept-two.png", "kept-theme.png"), phone.pictures, "쓰지 않는 그림만 치운다");
        again("a.b", "newer.png");
        assertEquals("kept-newer.png", seen(), "보이던 쪽이 새 판으로 바뀌면 그것이 보인다");
    }

    @Test void 읽지_못하는_그림이면_아무것도_바꾸지_않는다() throws Exception {
        choose("a.b", "one.png");
        Map<String, String> before = new TreeMap<>(phone.saved);
        assertThrows(IOException.class, () -> turns.set("a.b", "/broken.png", new File("broken.png"), true, Map.of(PocketopSettings.PHONE_FONT, "mono")));
        assertThrows(IOException.class, () -> turns.look(new File("broken.png")));
        assertEquals(before, phone.saved);
    }

    @Test void 함께_적을_값과_한_번에_적고_깨진_차례는_버린다() throws Exception {
        for (String bad : new String[] {"x", "{}", "[1]", "[[\"a.b\"]]"}) {
            phone.saved.put(PocketopSettings.PHONE_WALLPAPERS, bad);
            assertEquals(Map.of(), turns.sources(), bad);
        }
        turns.set("a.b", "/one.png", new File("one.png"), true, Map.of(PocketopSettings.PHONE_FONT, "mono"));
        assertEquals("mono", phone.get(PocketopSettings.PHONE_FONT));
        assertEquals("kept-one.png", seen());
    }
}
