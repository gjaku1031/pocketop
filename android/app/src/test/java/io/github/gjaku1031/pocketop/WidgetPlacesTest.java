package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.widget.BuiltinWidgets;
import io.github.gjaku1031.pocketop.widget.Widget;
import io.github.gjaku1031.pocketop.widget.WidgetEngine;
import io.github.gjaku1031.pocketop.widget.WidgetLayout;
import io.github.gjaku1031.pocketop.widget.WidgetValue;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 위젯 배치 화면에 보일 것 */
class WidgetPlacesTest {
    private static Widget ext(String id, Widget.Slot slot, String label) {
        return new Widget(id, slot, Widget.Shape.TEXT, label, new Widget.Command(List.of("x"), 5, Map.of()));
    }

    private static List<WidgetPlaces.Place> places(List<WidgetEngine.Shown> shown, Widget... more) { return places(true, shown, more); }

    private static List<WidgetPlaces.Place> places(boolean column, List<WidgetEngine.Shown> shown, Widget... more) {
        return WidgetPlaces.of(column, WidgetLayout.FIRST, BuiltinWidgets.offered(column, List.of(more)), shown, Map.of("example.a", "디스크 보기"));
    }

    @Test void 앱의_위젯은_모두_이름이_있고_끝에서는_더_못_옮긴다() {
        List<WidgetPlaces.Row> side = places(List.of()).get(0).rows();
        assertEquals(List.of("시계", "배터리", "폰 사용량 막대", "온도와 스트리밍", "패널 목록", "알림"), side.stream().map(WidgetPlaces.Row::name).toList());
        assertEquals(List.of(true, true, false, false, false, true), side.stream().map(WidgetPlaces.Row::on).toList());
        assertEquals(List.of(false, true, true, true, true, true), side.stream().map(WidgetPlaces.Row::up).toList());
        assertEquals(List.of(true, true, true, true, true, false), side.stream().map(WidgetPlaces.Row::down).toList());
        for (WidgetPlaces.Row r : side) assertNull(r.owner());
    }

    @Test void 빈_자리는_비었다고_알리고_위젯이_오면_사라진다() {
        assertNotNull(places(List.of()).get(1).empty());
        WidgetPlaces.Place top = places(List.of(), ext("example.a/one", Widget.Slot.DECK_TOP, null)).get(1);
        assertNull(top.empty());
        assertEquals(1, top.rows().size());
        assertNotNull(top.note());
    }

    @Test void 오른쪽_칸은_칸째로_끄고_끄면_머리줄에_시계와_배터리가_온다() {
        WidgetPlaces.Place side = places(List.of()).get(0);
        assertEquals("오른쪽 칸 보이기", side.toggle().name());
        assertTrue(side.toggle().on());
        assertNull(places(List.of()).get(1).toggle(), "머리줄은 끌 수 없다");
        List<WidgetPlaces.Place> off = places(false, List.of(), ext("example.a/disk", Widget.Slot.DECK_SIDE, null), ext("example.a/one", Widget.Slot.DECK_TOP, "하나"));
        assertFalse(off.get(0).toggle().on());
        assertNotEquals(side.toggle().sub(), off.get(0).toggle().sub());
        assertEquals(List.of(), off.get(0).rows());
        assertEquals(List.of("하나", "시계", "배터리"), off.get(1).rows().stream().map(WidgetPlaces.Row::name).toList());
        assertTrue(off.get(1).rows().stream().allMatch(WidgetPlaces.Row::on));
        assertNull(off.get(1).empty());
    }

    @Test void 데스크탑_막대에는_앱의_칩이_켜진_채_있고_확장의_칩이_끼어든다() {
        List<WidgetPlaces.Place> all = places(List.of());
        assertEquals(List.of("데스크탑 막대 앞쪽", "데스크탑 막대 뒤쪽"), all.subList(2, 4).stream().map(WidgetPlaces.Place::title).toList());
        assertEquals(List.of("연결"), all.get(2).rows().stream().map(WidgetPlaces.Row::name).toList());
        assertEquals(List.of("머신", "Claude 사용량", "카메라", "마이크", "시계"), all.get(3).rows().stream().map(WidgetPlaces.Row::name).toList());
        for (WidgetPlaces.Row r : all.get(3).rows()) { assertTrue(r.on()); assertNull(r.owner()); }
        assertEquals("하나", places(List.of(), ext("example.a/one", Widget.Slot.BAR_END, "하나")).get(3).rows().get(0).name());
    }

    @Test void 확장의_위젯은_누구_것인지_보인다() {
        List<WidgetPlaces.Row> side = places(List.of(), ext("example.a/disk", Widget.Slot.DECK_SIDE, "디스크"), ext("example.b/load", Widget.Slot.DECK_SIDE, null)).get(0).rows();
        WidgetPlaces.Row a = side.get(6), b = side.get(7);
        assertEquals("디스크", a.name());
        assertEquals("확장 디스크 보기", a.owner());
        assertEquals("load", b.name(), "이름을 적지 않았으면 id 로");
        assertEquals("확장 example.b", b.owner());
    }

    @Test void 멈춘_위젯만_까닭을_보인다() {
        Widget w = ext("example.a/one", Widget.Slot.DECK_SIDE, null);
        assertNull(places(List.of(new WidgetEngine.Shown(w, WidgetValue.NONE, List.of(), null)), w).get(0).rows().get(6).why());
        Set<String> whys = new HashSet<>();
        for (WidgetEngine.Failure f : WidgetEngine.Failure.values()) {
            List<WidgetPlaces.Row> rows = places(List.of(new WidgetEngine.Shown(w, WidgetValue.NONE, List.of(), f)), w).get(0).rows();
            whys.add(rows.get(6).why());
            assertNull(rows.get(0).why());
        }
        assertEquals(WidgetEngine.Failure.values().length, whys.size());
    }
}
