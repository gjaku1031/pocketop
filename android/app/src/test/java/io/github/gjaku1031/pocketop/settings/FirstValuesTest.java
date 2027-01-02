package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.SharedPreferences;

import io.github.gjaku1031.pocketop.backup.ImportRule;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 사람마다 다른 처음 값 (#134): 쓰던 사람의 홈 타일 자리는 업데이트 뒤에도 그대로, 처음 깐 사람은 지금의 처음 배치다 */
class FirstValuesTest {
    private final Map<String, Object> stored = new HashMap<>();
    @TempDir File files;

    /**
     * @param left 앞 판이 남긴 폴더가 있다
     * @return 정한 홈 타일의 자리
     */
    private String decide(boolean left) {
        File run = new File(files, ".wayland-rt");
        assertTrue(left ? run.isDirectory() || run.mkdir() : !run.exists() || run.delete());
        ClassLoader l = getClass().getClassLoader();
        Object edit = Proxy.newProxyInstance(l, new Class<?>[]{SharedPreferences.Editor.class}, (self, m, a) -> {
            if (m.getName().equals("putString")) stored.put((String) a[0], a[1]);
            return m.getReturnType() == SharedPreferences.Editor.class ? self : null;
        });
        SharedPreferences p = (SharedPreferences) Proxy.newProxyInstance(l, new Class<?>[]{SharedPreferences.class}, (self, m, a) -> switch (m.getName()) {
            case "contains" -> stored.containsKey((String) a[0]);
            case "getAll" -> stored;
            case "getString" -> stored.getOrDefault((String) a[0], a[1]);
            case "edit" -> edit;
            default -> throw new UnsupportedOperationException(m.getName());
        });
        PocketopSettings.firstValues(p, files);
        PocketopSettings.carryPhoneColor(p);
        return (String) stored.get(PocketopSettings.HOME_TILES);
    }

    @Test void 처음_깔면_지금의_처음_배치() { assertEquals("", decide(false)); }

    @Test void 설정을_바꾼_적이_있으면_쓰던_사람() {
        stored.put(PocketopSettings.LANGUAGE, "ko");
        assertEquals(HomeSlots.HOME_WITH_MONITOR, decide(false));
    }

    /** v0.1.0 앞의 판은 설정에 아무것도 적지 않았다 */
    @Test void 저장된_설정이_없어도_앞_판의_폴더가_있으면_쓰던_사람() { assertEquals(HomeSlots.HOME_WITH_MONITOR, decide(true)); }

    @Test void 정한_것은_다시_정하지_않는다() {
        for (String tiles : List.of("", HomeSlots.HOME_WITH_MONITOR)) {
            stored.clear();
            stored.put(PocketopSettings.HOME_TILES, tiles);
            Map<String, Object> before = new HashMap<>(stored);
            decide(true);
            assertEquals(before, stored);
        }
    }

    @Test void 앱_데이터를_지우면_처음_깐_사람() {
        decide(true);
        stored.clear();
        assertEquals("", decide(false));
        Map<String, Object> decided = new HashMap<>(stored);
        decide(true);   // 이 앱이 폴더를 만든 뒤 다시 켠다
        assertEquals(decided, stored);
    }

    @Test void 홈의_처음_배치는_처음_깐_사람에게만_바뀐다() {
        decide(false);
        stored.put(PocketopSettings.LANGUAGE, "ko");
        assertEquals("", decide(true), "그 뒤 업데이트해도");
        stored.clear();
        assertEquals(HomeSlots.HOME_WITH_MONITOR, decide(true), "타일을 옮긴 적이 없어도 업데이트했으면 보던 자리 그대로");
        stored.put(PocketopSettings.HOME_TILES, "ubuntu,phoneterm,monitor");
        assertEquals("ubuntu,phoneterm,monitor", decide(true), "옮긴 사람의 것은 건드리지 않는다");
    }

    @Test void 업데이트는_있던_설정을_건드리지_않는다() {
        stored.put(PocketopSettings.LANGUAGE, "ko");
        stored.put(PocketopSettings.CAMERA_ORIENTATION, "landscape");
        Map<String, Object> before = new HashMap<>(stored);
        decide(true);
        java.util.Map<String, Object> expected = new HashMap<>(before);
        expected.put(PocketopSettings.HOME_TILES, HomeSlots.HOME_WITH_MONITOR);
        assertEquals(expected, stored);
    }

    @Test void 폰_터미널을_꾸며_둔_값은_옮겨지지_않는다() {
        // 결정 142. 바로 앞 판의 셋과 0.6.0 에서 없앤 것들 (결정 114)
        Map<String, Object> dressed = Map.of(PocketopSettings.LANGUAGE, "ko", PocketopSettings.HOME_TILES, "", "phoneTextSize", 40, "termFont", "d2coding",
                "termTheme", "Dracula", "termThemes", "[]", "lineHeight", 1.2f, "cellWidth", 1.1f, "cursorShape", "bar");
        Map<String, Object> plain = Map.of(PocketopSettings.LANGUAGE, "ko", PocketopSettings.HOME_TILES, "");
        assertEquals(plain, PocketopSettings.portable(dressed), "설정 파일과 백업");
    }

    @Test void 옮길_값에는_없앤_열쇠와_배경_사진이_없다() {
        Map<String, Object> all = new HashMap<>(Map.of(PocketopSettings.LANGUAGE, "ko", "phoneWallpaper", "a.png", "extensionsMuted", "example.a"));
        assertEquals(Map.of(PocketopSettings.LANGUAGE, "ko"), PocketopSettings.portable(all));
    }

    @Test void 확장_테마를_담은_옛_백업은_기본_모습이_되고_배경색은_남는다() {
        Map<String, Object> themed = Map.of(PocketopSettings.LANGUAGE, "ko", PocketopSettings.HOME_TILES, "", PocketopSettings.PHONE_COLOR, "#203040",
                "phoneColors", "card=#ffffff text=#1d1d1f", "phoneFont", "mono");
        Map<String, Object> plain = Map.of(PocketopSettings.LANGUAGE, "ko", PocketopSettings.HOME_TILES, "", PocketopSettings.PHONE_COLOR, "#203040");
        assertEquals(plain, PocketopSettings.portable(themed));
    }

    @Test void 없앤_미리_둔_배경색은_같은_색의_직접_고른_색으로_잇는다() {
        stored.put(PocketopSettings.LANGUAGE, "ko");
        for (String[] old : new String[][]{{"graphite", "#161618"}, {"forest", "#0c1712"}, {"plum", "#1a0f1b"}}) {
            stored.put(PocketopSettings.PHONE_COLOR, old[0]);
            decide(true);
            assertEquals(old[1], stored.get(PocketopSettings.PHONE_COLOR), old[0]);
            assertEquals(old[1], PocketopSettings.portable(Map.of(PocketopSettings.PHONE_COLOR, old[0])).get(PocketopSettings.PHONE_COLOR), "옛 설정 파일에서 가져와도 " + old[0]);
        }
        for (String keep : new String[]{"black", "navy", "#203040"}) {
            stored.put(PocketopSettings.PHONE_COLOR, keep);
            decide(true);
            assertEquals(keep, stored.get(PocketopSettings.PHONE_COLOR), "그대로 " + keep);
        }
        stored.put(PocketopSettings.PHONE_COLOR, "#FFFFFF");
        decide(true);
        assertEquals(BackgroundColor.pick("#ffffff"), stored.get(PocketopSettings.PHONE_COLOR), "글이 안 보이는 색은 읽히게 맞춘다");
    }

    @Test void 설정_가져오기는_켬과_끔만_받는다() {
        for (String key : List.of(PocketopSettings.SIDE_COLUMN)) {
            assertEquals(String.class, ImportRule.RULE.type("pocketop", key));
            assertTrue(ImportRule.RULE.valid("pocketop", key, "off"));
            assertFalse(ImportRule.RULE.valid("pocketop", key, "maybe"));
        }
    }

    @Test void 없앤_열쇠는_가져오지_않는다() {
        for (String key : PocketopSettings.RETIRED) assertEquals(null, ImportRule.RULE.type("pocketop", key), key);
    }
}
