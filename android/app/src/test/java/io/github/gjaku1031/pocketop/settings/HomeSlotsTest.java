package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 홈 타일의 자리 (#27, 결정 58·84) */
class HomeSlotsTest {
    private static final List<String> NOW = List.of("phoneterm", "ubuntu", "notices", "settings", "pocketopquit", "moonlight");

    private static List<String> with(List<String> ids, String... more) {
        List<String> out = new ArrayList<>(ids);
        out.addAll(List.of(more));
        return out;
    }

    /** 저장된 글로 화면에 보일 칸. 뒤의 빈칸은 화면처럼 세 줄까지 채운다 */
    private static List<String> cells(String saved, List<String> ids) {
        List<String> out = new ArrayList<>(HomeSlots.of(saved).with(ids).cells(ids));
        while (out.size() < HomeSlots.ROWS * HomeSlots.COLUMNS) out.add("");
        return out;
    }

    @Test void 처음_배치는_둘째_줄에_종료만() {
        assertEquals(List.of("phoneterm", "ubuntu", "notices", "settings",
                "pocketopquit", "", "", "",
                "moonlight", "", "", ""), cells("", NOW));
    }

    @Test void 옮기면_두_칸만_맞바뀌고_저장한_글로_그대로_돌아온다() {
        String saved = HomeSlots.of("").move("phoneterm", 3).save();
        assertEquals(List.of("settings", "ubuntu", "notices", "phoneterm",
                "pocketopquit", "", "", "",
                "moonlight", "", "", ""), cells(saved, NOW));
        assertTrue(HomeSlots.valid(saved));
    }

    @Test void 빈칸으로_옮기면_있던_칸이_빈칸이_된다() {
        List<String> c = cells(HomeSlots.of("").move("notices", 11).save(), NOW);
        assertEquals("notices", c.get(11));
        assertEquals("", c.get(2));
        assertEquals("settings", c.get(3), "나머지는 그대로");
    }

    @Test void 없는_타일의_칸에_놓으면_그_타일의_자리는_있던_칸으로_간다() {
        String saved = "phoneterm,ubuntu,notices,settings,pocketopquit,later,,,moonlight";   // later: 새 판이 더한 타일을 옛 판이 읽는다
        String moved = HomeSlots.of(saved).move("pocketopquit", 5).save();
        assertEquals(List.of("", "pocketopquit"), cells(moved, NOW).subList(4, 6));
        assertEquals(List.of("later", "pocketopquit"), cells(moved, with(NOW, "later")).subList(4, 6));
    }

    @Test void 없앤_타일은_마켓_확장_옛_모니터와_무선_디버깅이고_즐겨찾기는_아니다() {
        for (String id : List.of("market", "monitor", "wireless", "ssh/machines", "a/1")) assertTrue(HomeSlots.gone(id), id);
        for (String id : List.of("fav:1", "desktopquit", "moonlight", "pocketopquit", "later", "")) assertFalse(HomeSlots.gone(id), id);
    }

    @Test void 저장된_배치의_없앤_타일은_읽을_때마다_빈칸이라_다른_타일이_선다() {
        String saved = "phoneterm,ubuntu,notices,settings,pocketopquit,market,,,moonlight,ssh/machines,term/desk";
        List<String> c = cells(saved, with(NOW, "fav:1"));
        assertEquals("", c.get(5), "마켓의 칸");
        assertEquals(List.of("moonlight", "fav:1", "", ""), c.subList(8, 12), "확장이 쥐던 칸에 새 타일이 선다");
        assertFalse(HomeSlots.of(saved).save().contains("market"));
        assertFalse(HomeSlots.of(saved).save().contains("/"));
        assertEquals(c, cells(saved, with(NOW, "fav:1")), "몇 번 읽어도 같다");
    }

    @Test void 즐겨찾기의_자리는_건드리지_않는다() {
        String saved = "phoneterm,ubuntu,notices,settings,pocketopquit,fav:2,,,moonlight,fav:1";
        assertEquals(saved, HomeSlots.of(saved).save());
        assertEquals(List.of("fav:2", "fav:1"), List.of(cells(saved, with(NOW, "fav:1", "fav:2")).get(5), cells(saved, with(NOW, "fav:1", "fav:2")).get(9)));
    }

    @Test void 옛_판의_모니터_마켓_무선_디버깅_칸을_돌려준다() {
        String old = "phoneterm,ubuntu,monitor,notices,market,settings,pocketopquit,wireless,moonlight";
        assertEquals("phoneterm,ubuntu,,notices,,settings,pocketopquit,,moonlight", HomeSlots.of(old).with(NOW).save());
        String moved = HomeSlots.of(old).move("moonlight", 4).save();
        assertEquals("moonlight", cells(moved, NOW).get(4), "돌려준 칸에 끌어 놓을 수 있다");
    }

    @Test void 아직_없는_앱의_타일이_쥔_자리는_내주지_않는다() {
        String saved = "phoneterm,ubuntu,notices,settings,pocketopquit,,,,moonlight,later";
        assertEquals("fav:1", cells(HomeSlots.of(saved).with(List.of("fav:1")).save(), with(NOW, "fav:1")).get(10));
    }

    @Test void 마지막_타일_뒤의_없는_타일은_칸이_되지_않는다() {
        List<String> many = with(NOW, "fav:1", "fav:2", "fav:3", "fav:4");
        String saved = HomeSlots.of("").with(many).save();
        assertEquals(13, HomeSlots.of(saved).cells(many).size());
        assertEquals(9, HomeSlots.of(saved).cells(NOW).size());
    }

    // ================= 오른쪽 칸을 껐을 때 (#140) =================
    private static List<String> wide(String saved, List<String> ids) { return HomeSlots.of(HomeSlots.Area.HOME_WIDE, saved).with(ids).cells(ids); }

    @Test void 처음_끄면_지금_차례대로_빈칸_없이_채운다() {
        assertEquals(NOW, wide(HomeSlots.filled(HomeSlots.Area.HOME_WIDE, NOW).save(), NOW));
        assertEquals(with(NOW, "fav:1"), wide("", with(NOW, "fav:1")), "저장된 것이 없으면 앱의 처음 차례");
    }

    @Test void 껐을_때_처음_보는_타일은_앱의_타일_뒤_첫_빈칸에_선다() {
        List<String> all = with(NOW, "fav:9", "fav:1");
        String saved = HomeSlots.filled(HomeSlots.Area.HOME_WIDE, with(NOW, "fav:9")).save();
        assertEquals("fav:1", wide(saved, all).get(7));
        String moved = HomeSlots.of(HomeSlots.Area.HOME_WIDE, saved).move("ubuntu", 20).save();
        assertEquals("", wide(moved, all).get(1), "앞쪽에 비워 둔 칸은 그대로 둔다");
        assertEquals("fav:1", wide(moved, all).get(7));
        assertEquals("ubuntu", wide(moved, all).get(20));
    }

    @Test void 자리는_칸을_켰을_때와_껐을_때_다른_열쇠에_둔다() {
        assertEquals(4, java.util.Arrays.stream(HomeSlots.Area.values()).map(a -> a.key).distinct().count());
        for (HomeSlots.Area a : HomeSlots.Area.values()) {
            assertEquals(a, a.when(true).when(a == a.when(true)));
            assertTrue(a.when(true) != a.when(false));
        }
        assertEquals(HomeSlots.Area.DESKTOP_WIDE, HomeSlots.Area.DESKTOP.when(false));
    }

    @Test void 저장한_뒤에_앱에_생긴_타일은_처음_배치의_칸이_비었으면_거기에() {
        // 설정 타일이 없던 글
        assertEquals("settings", cells("phoneterm,ubuntu,notices,,pocketopquit", NOW).get(3));
        assertEquals("settings", cells("phoneterm,ubuntu,notices,moonlight,pocketopquit", NOW).get(8), "찼으면 셋째 줄부터");
        assertEquals("phoneterm", cells("ubuntu", NOW).get(8));
    }

    @Test void 업데이트_전에_저장한_홈의_배치는_그대로다() {
        // v0.1.0 이 저장한 글 (#129: 페이지의 자리는 다른 열쇠에 둔다)
        String old = "ubuntu,phoneterm,monitor,,market,settings,pocketopquit,notices,,moonlight";
        assertEquals("homeTiles", HomeSlots.Area.HOME.key);
        assertEquals("ubuntu,phoneterm,,,,settings,pocketopquit,notices,,moonlight", HomeSlots.of(HomeSlots.Area.HOME, old).with(NOW).save(), "없앤 모니터·마켓의 칸만 빈다");
        assertEquals(List.of("ubuntu", "phoneterm", "", "", "", "settings", "pocketopquit", "notices", "", "moonlight", "", ""), cells(old, NOW));
    }

    @Test void 모니터_타일이_빠진_자리는_빈칸이고_나머지는_그대로다() {
        // #134: 타일을 옮긴 적이 없는 사람은 PocketopSettings 가 이 글을 적어 준다
        assertEquals(List.of("phoneterm", "ubuntu", "", "notices",
                "", "settings", "pocketopquit", "",
                "moonlight", "", "", ""), cells(HomeSlots.HOME_WITH_MONITOR, NOW));
        assertEquals("notices", cells("phoneterm,ubuntu,monitor,,market,settings", NOW).get(3), "그때의 글에 없던 타일은 그때의 처음 자리에");
    }

    @Test void 꼴이_틀린_글은_처음_배치로() {
        for (String bad : new String[]{"ubuntu,ubuntu", "한글", "a b", ",".repeat(1000)}) {
            assertFalse(HomeSlots.valid(bad), bad);
            assertEquals(cells("", NOW), cells(bad, NOW));
        }
        assertEquals(cells("", NOW), cells(null, NOW));
    }

    @Test void 모르는_타일이나_칸_밖으로는_옮기지_않는다() {
        String first = HomeSlots.of("").save();
        assertEquals(first, HomeSlots.of("").move("nope", 3).save());
        assertEquals(first, HomeSlots.of("").move("ubuntu", -1).save());
        assertEquals(first, HomeSlots.of("").move("ubuntu", 1).save());
    }

    @Test void 지운_타일의_칸은_빈칸이_되고_나머지는_그대로다() {
        HomeSlots s = HomeSlots.of("").with(List.of("fav:1", "fav:2")).move("fav:1", 7);
        assertEquals("phoneterm,ubuntu,notices,settings,pocketopquit,,,fav:1,,fav:2", s.save());
        assertEquals("phoneterm,ubuntu,notices,settings,pocketopquit,,,,,fav:2", s.without("fav:1").save());
        assertEquals(s.save(), s.without("nope").save());
        assertTrue(HomeSlots.valid(s.save()));
    }
}
