package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.extension.ExtensionPress;
import io.github.gjaku1031.pocketop.extension.ExtensionRun;
import io.github.gjaku1031.pocketop.extension.ExtensionTile;
import io.github.gjaku1031.pocketop.settings.HomeSlots;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 확장 타일의 홈 자리 (#40, 규격 3.5) */
class ExtensionHomeTest {
    private static ExtensionTile tile(String ext) {
        return new ExtensionTile(ext, "예제", "t", null, null, "t", null, new ExtensionPress(ext, ExtensionRun.Kind.TILE, "t", "t", ExtensionPress.How.GUEST, null, false), false);
    }

    private final Map<HomeSlots.Area, String> saved = new EnumMap<>(HomeSlots.Area.class);

    /** 확장 목록이 바뀌었다. 저장한 배치의 수를 준다 */
    private int installed(String... exts) {
        Map<HomeSlots.Area, String> now = ExtensionHome.placed(a -> saved.getOrDefault(a, ""), Arrays.stream(exts).map(ExtensionHomeTest::tile).toList());
        saved.putAll(now);
        return now.size();
    }

    private int at(HomeSlots.Area a, String ext) { return HomeSlots.of(a, saved.get(a)).cells(List.of(ext + "/t")).indexOf(ext + "/t"); }

    @Test void 새로_붙은_것이_없으면_저장할_것도_없다() {
        assertEquals(0, installed());
        assertEquals(1, installed("a.b"));
        assertEquals(0, installed("a.b"));
    }

    @Test void 먼저_붙은_확장을_지워도_뒤의_것은_제자리다() {
        installed("b.b");
        installed("a.a", "b.b");
        int was = at(HomeSlots.Area.HOME, "a.a");
        assertEquals(0, installed("a.a"), "지운 것의 자리는 남는다");
        assertEquals(was, at(HomeSlots.Area.HOME, "a.a"));
    }

    @Test void 오른쪽_칸을_끈_적이_있으면_껐을_때의_자리도_적는다() {
        installed("b.b");
        assertEquals(Set.of(HomeSlots.Area.HOME), saved.keySet(), "끈 적이 없으면 처음 끌 때 생긴다");
        List<String> shown = List.of("phoneterm", "ubuntu", "notices", "settings", "pocketopquit", "b.b/t");
        saved.put(HomeSlots.Area.HOME_WIDE, HomeSlots.filled(HomeSlots.Area.HOME_WIDE, shown).save());
        assertEquals(2, installed("a.a", "b.b"));
        int was = at(HomeSlots.Area.HOME_WIDE, "a.a");
        assertEquals(0, installed("a.a"));
        assertEquals(was, at(HomeSlots.Area.HOME_WIDE, "a.a"), "먼저 깐 것을 지워도 당겨지지 않는다");
    }
}
