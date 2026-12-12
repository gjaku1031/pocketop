package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.SharedPreferences;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

/** 위젯 배치를 처음 정하기 (#42): 쓰던 사람의 오른쪽 칸은 업데이트 뒤에도 그대로, 처음 깐 사람은 시계·배터리만 */
class FirstWidgetsTest {
    private static final String FIRST = "pocketop/clock,pocketop/battery", BEFORE = FIRST + ",pocketop/usage,pocketop/usage-detail";
    private final Map<String, Object> stored = new HashMap<>();

    private String decide(boolean updated) {
        ClassLoader l = getClass().getClassLoader();
        Object edit = Proxy.newProxyInstance(l, new Class<?>[]{SharedPreferences.Editor.class}, (self, m, a) -> {
            if (m.getName().equals("putString")) stored.put((String) a[0], a[1]);
            return m.getReturnType() == SharedPreferences.Editor.class ? self : null;
        });
        DeckSettings.firstWidgets((SharedPreferences) Proxy.newProxyInstance(l, new Class<?>[]{SharedPreferences.class}, (self, m, a) -> switch (m.getName()) {
            case "contains" -> stored.containsKey((String) a[0]);
            case "getAll" -> stored;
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

    @Test void 설정_가져오기는_읽을_수_있는_배치만_받는다() {
        assertEquals(String.class, DeckSettings.IMPORT_RULE.type("deck", DeckSettings.WIDGETS));
        assertTrue(DeckSettings.IMPORT_RULE.valid("deck", DeckSettings.WIDGETS, "-" + BEFORE));
        assertFalse(DeckSettings.IMPORT_RULE.valid("deck", DeckSettings.WIDGETS, "시계"));
    }
}
