package io.github.gjaku1031.pocketop.wine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WineOpeningsTest {
    private final WineOpenings openings = new WineOpenings();

    private static Map<String, String> files(String... pairs) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return m;
    }

    @Test void 새_파일은_알리고_사라지면_거둔다() {
        assertEquals(List.of(new WineOpenings.Change("4242", "가상메신저", true)), openings.update(files("4242", "가상메신저")));
        assertEquals(List.of(), openings.update(files("4242", "가상메신저")), "같으면 다시 알리지 않는다");
        assertEquals(List.of(new WineOpenings.Change("4242", "가상메신저", false)), openings.update(files()));
        assertEquals(List.of(), openings.update(files()));
    }

    @Test void 여럿을_따로_알리고_따로_거둔다() {
        openings.update(files("10", "하나", "20", "둘"));
        assertEquals(List.of(new WineOpenings.Change("10", "하나", false), new WineOpenings.Change("30", "셋", true)),
                openings.update(files("20", "둘", "30", "셋")));
    }

    @Test void 이름이_바뀌면_다시_알린다() {
        openings.update(files("10", "setup"));
        assertEquals(List.of(new WineOpenings.Change("10", "Example", true)), openings.update(files("10", "Example")));
    }

    @Test void 숫자가_아닌_파일은_버린다() {
        assertEquals(List.of(), openings.update(files(".10.new", "쓰는 중", "abc", "x", "0", "영", "-1", "음수", "12345678901", "너무 긺")));
    }

    @Test void 이름을_다듬는다() {
        assertEquals("Example", WineOpenings.name("  Example  \n둘째 줄"));
        assertEquals("ab", WineOpenings.name("a\u0007b"));
        assertEquals("Wine", WineOpenings.name(""));
        assertEquals("Wine", WineOpenings.name(null));
        String longName = "가".repeat(200);
        assertEquals("가".repeat(WineOpenings.NAME_MAX) + "…", WineOpenings.name(longName));
    }

    @Test void 한꺼번에_알리는_수에_상한() {
        Map<String, String> many = new LinkedHashMap<>();
        for (int i = 1; i <= 20; i++) many.put(String.valueOf(i), "p" + i);
        assertEquals(WineOpenings.MOST, openings.update(many).size());
    }
}
