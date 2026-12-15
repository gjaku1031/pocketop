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

    @Test void 처음_배치에서_없는_마켓의_칸은_빈칸이다() {
        assertEquals(List.of("phoneterm", "ubuntu", "notices", "settings",
                "pocketopquit", "", "", "",
                "moonlight", "", "", ""), cells("", NOW));
        assertEquals("market", cells("", with(NOW, "market")).get(5), "마켓이 생기면 둘째 줄 끝에");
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
        String saved = HomeSlots.of("").move("pocketopquit", 5).save();   // 빈칸으로 보이는 마켓 자리
        assertEquals(List.of("", "pocketopquit"), cells(saved, NOW).subList(4, 6));
        assertEquals(List.of("market", "pocketopquit"), cells(saved, with(NOW, "market")).subList(4, 6));
    }

    @Test void 확장은_셋째_줄부터_첫_빈칸에_서고_빠져도_나머지가_밀리지_않는다() {
        List<String> three = with(NOW, "ssh/machines", "term/desk", "usage/day");
        String saved = HomeSlots.of("").with(three).save();
        assertEquals(List.of("moonlight", "ssh/machines", "term/desk", "usage/day"), cells(saved, three).subList(8, 12));
        assertEquals(List.of("moonlight", "ssh/machines", "", "usage/day"), cells(saved, with(NOW, "ssh/machines", "usage/day")).subList(8, 12));
        assertEquals("term/desk", cells(saved, three).get(10), "돌아오면 제자리");
        assertEquals("new/one", cells(saved, with(three, "new/one")).get(12));
    }

    @Test void 지운_확장의_자리는_빈칸이라_다음에_깐_것이_선다() {
        String saved = HomeSlots.of("").with(List.of("moonlight", "ssh/machines", "term/desk")).save();
        List<String> after = List.of("term/desk", "new/one");   // ssh 를 지우고 새것을 깔았다
        String next = HomeSlots.of(saved).with(after).save();
        assertEquals(List.of("moonlight", "new/one", "term/desk", ""), cells(next, with(NOW, "term/desk", "new/one")).subList(8, 12));
        // 깔고 지우기를 되풀이해도 아래 줄로 밀리지 않는다
        for (int i = 0; i < 20; i++) next = HomeSlots.of(next).with(List.of("term/desk", "ext" + i + "/tile")).save();
        assertEquals("ext19/tile", cells(next, with(NOW, "term/desk", "ext19/tile")).get(9));
    }

    @Test void 아직_없는_앱의_타일이_쥔_자리는_내주지_않는다() {
        String moved = HomeSlots.of("").with(List.of("moonlight")).move("market", 9).save();   // 마켓은 아직 화면에 없다
        assertEquals("a/1", cells(HomeSlots.of(moved).with(List.of("a/1")).save(), with(NOW, "a/1")).get(10));
    }

    @Test void 나중에_켠_게임_스트리밍이_깔린_확장의_자리를_빼앗지_않는다() {
        // 설정은 어느 확장이 깔려 있는지 모른다: 쥔 자리는 모두 지킨다
        String saved = HomeSlots.of("").with(List.of("a/1", "a/2")).and("moonlight").save();
        assertEquals(List.of("a/1", "a/2", "moonlight"), cells(saved, with(NOW, "a/1", "a/2", "moonlight")).subList(8, 11));
        assertEquals(saved, HomeSlots.of(saved).and("moonlight").save());
    }

    @Test void 마지막_타일_뒤의_없는_타일은_칸이_되지_않는다() {
        List<String> many = with(NOW, "a/1", "a/2", "a/3", "a/4");
        String saved = HomeSlots.of("").with(many).save();
        assertEquals(13, HomeSlots.of(saved).cells(many).size());
        assertEquals(9, HomeSlots.of(saved).cells(NOW).size());
    }

    // ================= 오른쪽 칸을 껐을 때 (#140) =================
    private static List<String> wide(String saved, List<String> ids) { return HomeSlots.of(HomeSlots.Area.HOME_WIDE, saved).with(ids).cells(ids); }

    @Test void 처음_끄면_지금_차례대로_빈칸_없이_채운다() {
        assertEquals(NOW, wide(HomeSlots.filled(HomeSlots.Area.HOME_WIDE, NOW).save(), NOW));
        assertEquals(List.of("phoneterm", "ubuntu", "notices", "settings", "pocketopquit", "market", "moonlight"), wide("", with(NOW, "market")), "저장된 것이 없으면 앱의 처음 차례");
    }

    @Test void 껐을_때_처음_보는_타일은_앱의_타일_뒤_첫_빈칸에_선다() {
        List<String> all = with(NOW, "market", "a/1");
        String saved = HomeSlots.filled(HomeSlots.Area.HOME_WIDE, with(NOW, "market")).save();
        assertEquals("a/1", wide(saved, all).get(7));
        String moved = HomeSlots.of(HomeSlots.Area.HOME_WIDE, saved).move("ubuntu", 20).save();
        assertEquals("", wide(moved, all).get(1), "앞쪽에 비워 둔 칸은 그대로 둔다");
        assertEquals("a/1", wide(moved, all).get(7));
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
        // 옛 판이 마켓을 모르고 저장한 글
        assertEquals("market", cells("phoneterm,ubuntu,monitor,notices,,settings,pocketopquit,,moonlight", with(NOW, "market")).get(4));
        assertEquals("market", cells("phoneterm,ubuntu,monitor,notices,moonlight,settings,pocketopquit", with(NOW, "market")).get(8), "찼으면 셋째 줄부터");
        assertEquals("phoneterm", cells("ubuntu", NOW).get(8));
    }

    @Test void 업데이트_전에_저장한_홈의_배치는_그대로다() {
        // v0.1.0 이 저장한 글 (#129: 페이지의 자리는 다른 열쇠에 둔다)
        String old = "ubuntu,phoneterm,monitor,,market,settings,pocketopquit,notices,,moonlight";
        assertEquals("homeTiles", HomeSlots.Area.HOME.key);
        assertEquals(old, HomeSlots.of(HomeSlots.Area.HOME, old).with(NOW).save());
        assertEquals(List.of("ubuntu", "phoneterm", "", "", "", "settings", "pocketopquit", "notices", "", "moonlight", "", ""), cells(old, NOW));
    }

    @Test void 모니터_타일이_빠진_자리는_빈칸이고_나머지는_그대로다() {
        // #134: 타일을 옮긴 적이 없는 사람은 PocketopSettings 가 이 글을 적어 준다
        assertEquals(List.of("phoneterm", "ubuntu", "", "notices",
                "", "settings", "pocketopquit", "",
                "moonlight", "", "", ""), cells(HomeSlots.HOME_WITH_MONITOR, NOW));
        assertEquals("market", cells(HomeSlots.HOME_WITH_MONITOR, with(NOW, "market")).get(4));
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
        assertEquals("phoneterm,ubuntu,notices,settings,pocketopquit,market,,fav:1,,fav:2", s.save());
        assertEquals("phoneterm,ubuntu,notices,settings,pocketopquit,market,,,,fav:2", s.without("fav:1").save());
        assertEquals(s.save(), s.without("nope").save());
        assertTrue(HomeSlots.valid(s.save()));
    }
}
