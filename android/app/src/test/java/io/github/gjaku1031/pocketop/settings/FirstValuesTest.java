package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.SharedPreferences;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 사람마다 다른 처음 값 (#42·#41·#134): 쓰던 사람의 오른쪽 칸·홈 타일의 자리·게임 스트리밍은 업데이트 뒤에도 그대로, 처음 깐 사람은 시계·배터리만이고 게임 스트리밍은 깔리지 않았다 */
class FirstValuesTest {
    private static final String FIRST = "pocketop/clock,pocketop/battery", BEFORE = FIRST + ",pocketop/usage,pocketop/usage-detail";
    private final Map<String, Object> stored = new HashMap<>();

    private String decide(boolean updated) {
        ClassLoader l = getClass().getClassLoader();
        Object edit = Proxy.newProxyInstance(l, new Class<?>[]{SharedPreferences.Editor.class}, (self, m, a) -> {
            if (m.getName().equals("putString")) stored.put((String) a[0], a[1]);
            return m.getReturnType() == SharedPreferences.Editor.class ? self : null;
        });
        DeckSettings.firstValues((SharedPreferences) Proxy.newProxyInstance(l, new Class<?>[]{SharedPreferences.class}, (self, m, a) -> switch (m.getName()) {
            case "contains" -> stored.containsKey((String) a[0]);
            case "getAll" -> stored;
            case "getString" -> stored.getOrDefault((String) a[0], a[1]);
            case "edit" -> edit;
            default -> throw new UnsupportedOperationException(m.getName());
        }), () -> updated);
        return (String) stored.get(DeckSettings.WIDGETS);
    }

    @Test void 처음_깔면_시계와_배터리만() { assertEquals(FIRST, decide(false)); }

    @Test void 설정을_바꾼_적이_있으면_쓰던_사람() {
        stored.put(DeckSettings.LANGUAGE, "ko");
        assertEquals(BEFORE, decide(false));
    }

    @Test void 설정을_바꾼_적이_없어도_업데이트했으면_쓰던_사람() { assertEquals(BEFORE, decide(true)); }

    @Test void 한_번_정하면_그_뒤_업데이트해도_바뀌지_않는다() {
        decide(false);
        stored.put(DeckSettings.LANGUAGE, "ko");
        assertEquals(FIRST, decide(true));
    }

    @Test void 홈의_처음_배치는_처음_깐_사람에게만_바뀐다() {
        decide(false);
        assertEquals("", stored.get(DeckSettings.HOME_TILES), "처음 깐 사람은 지금의 처음 배치");
        decide(true);
        assertEquals("", stored.get(DeckSettings.HOME_TILES), "그 뒤 업데이트해도");
        stored.clear();
        decide(true);
        assertEquals(HomeSlots.HOME_WITH_MONITOR, stored.get(DeckSettings.HOME_TILES), "타일을 옮긴 적이 없어도 업데이트했으면 보던 자리 그대로");
        stored.put(DeckSettings.HOME_TILES, "ubuntu,phoneterm,monitor");
        decide(true);
        assertEquals("ubuntu,phoneterm,monitor", stored.get(DeckSettings.HOME_TILES), "옮긴 사람의 것은 건드리지 않는다");
    }

    @Test void 위젯은_정했고_홈은_정한_적이_없으면_쓰던_사람() {
        stored.put(DeckSettings.WIDGETS, FIRST);
        decide(false);
        assertEquals(FIRST, stored.get(DeckSettings.WIDGETS));
        assertEquals(HomeSlots.HOME_WITH_MONITOR, stored.get(DeckSettings.HOME_TILES));
    }

    private String streaming() { return (String) stored.get(DeckSettings.GAME_STREAMING); }

    @Test void 게임_스트리밍은_쓰던_사람에게_켜진_채_제자리에_있다() {
        decide(true);
        assertEquals("on", streaming());
        assertEquals("moonlight", HomeSlots.of((String) stored.get(DeckSettings.HOME_TILES)).cells(List.of("moonlight")).get(8));
    }

    @Test void 업데이트는_있던_설정을_건드리지_않는다() {
        stored.put(DeckSettings.LANGUAGE, "ko");
        stored.put(DeckSettings.CAMERA_ORIENTATION, "landscape");
        Map<String, Object> before = new HashMap<>(stored);
        decide(true);
        assertTrue(stored.entrySet().containsAll(before.entrySet()));
        java.util.Set<String> added = new java.util.TreeSet<>(stored.keySet());
        added.removeAll(before.keySet());
        assertEquals(new java.util.TreeSet<>(List.of(DeckSettings.WIDGETS, DeckSettings.GAME_STREAMING, DeckSettings.HOME_TILES)), added);
        assertEquals("on", streaming());
    }

    @Test void 오른쪽_칸을_끈_적이_있으면_그때의_자리에도_적는다() {
        stored.put(DeckSettings.HOME_TILES_WIDE, "ubuntu,phoneterm,notices,settings,deckquit,market,a/1");
        decide(true);
        assertEquals("ubuntu,phoneterm,notices,settings,deckquit,market,a/1,moonlight", stored.get(DeckSettings.HOME_TILES_WIDE));
    }

    @Test void 옮겨_둔_게임_스트리밍_타일은_그_자리다() {
        stored.put(DeckSettings.HOME_TILES, "moonlight,ubuntu,monitor,notices,market,settings,deckquit,,phoneterm");
        decide(true);
        assertEquals("moonlight,ubuntu,monitor,notices,market,settings,deckquit,,phoneterm", stored.get(DeckSettings.HOME_TILES));
    }

    @Test void 위젯이_먼저_생긴_판을_쓰던_사람도_게임_스트리밍이_켜져_있다() {
        stored.put(DeckSettings.WIDGETS, FIRST);
        assertEquals(FIRST, decide(false));
        assertEquals("on", streaming());
    }

    @Test void 처음_깐_사람에게는_게임_스트리밍이_깔려_있지_않고_업데이트해도_그대로다() {
        decide(false);
        assertEquals("off", streaming());
        assertEquals("", stored.get(DeckSettings.HOME_TILES));
        decide(true);
        assertEquals("off", streaming());
    }

    @Test void 설정_가져오기는_켬과_끔만_받는다() {
        for (String key : List.of(DeckSettings.GAME_STREAMING, DeckSettings.SIDE_COLUMN)) {
            assertEquals(String.class, DeckSettings.IMPORT_RULE.type("deck", key));
            assertTrue(DeckSettings.IMPORT_RULE.valid("deck", key, "off"));
            assertFalse(DeckSettings.IMPORT_RULE.valid("deck", key, "maybe"));
        }
    }

    @Test void 설정_가져오기는_읽을_수_있는_배치만_받는다() {
        assertEquals(String.class, DeckSettings.IMPORT_RULE.type("deck", DeckSettings.WIDGETS));
        assertTrue(DeckSettings.IMPORT_RULE.valid("deck", DeckSettings.WIDGETS, "-" + BEFORE));
        assertFalse(DeckSettings.IMPORT_RULE.valid("deck", DeckSettings.WIDGETS, "시계"));
    }
}
