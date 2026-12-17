package io.github.gjaku1031.pocketop.widget;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 위젯 배치: 켜고 끄기와 차례 */
class WidgetLayoutTest {
    /** 알림 목록(#195) 앞의 앱 위젯: 아래의 시험들은 그것이 없던 때의 배치 규칙을 본다. 알림 목록은 {@link #알림_목록은_처음부터_켜져_있다} */
    private static final List<Widget> OLD = BuiltinWidgets.ALL.stream().filter(w -> !w.equals(BuiltinWidgets.SIDE_ALERTS)).toList();

    private static List<Widget> offered(boolean side, List<Widget> more) {
        List<Widget> all = BuiltinWidgets.offered(side, more);
        all.remove(BuiltinWidgets.SIDE_ALERTS);
        return all;
    }

    @Test void 알림_목록은_처음부터_켜져_있다() {
        assertEquals(List.of("pocketop/clock", "pocketop/battery", "pocketop/alerts"), side(WidgetLayout.FIRST, BuiltinWidgets.ALL), "새로 깐 사람");
        assertEquals(List.of("pocketop/clock", "pocketop/battery", "pocketop/usage", "pocketop/usage-detail", "pocketop/alerts"),
                side(WidgetLayout.BEFORE_WIDGETS, BuiltinWidgets.ALL), "업데이트한 사람: 끝에 붙는다");
        assertEquals(List.of("pocketop/clock", "pocketop/battery"), side(WidgetLayout.FIRST.with(BuiltinWidgets.ALL).turn("pocketop/alerts", false), BuiltinWidgets.ALL), "끄면 꺼진 채");
        assertFalse(BuiltinWidgets.offered(false, List.of()).contains(BuiltinWidgets.SIDE_ALERTS), "모니터 막대에는 없다");
    }

    private static Widget ext(String id, Widget.Slot slot) { return new Widget(id, slot, Widget.Shape.TEXT, null, new Widget.Builtin("clock")); }

    private static List<Widget> with(Widget... more) {
        List<Widget> all = new ArrayList<>(OLD);
        all.addAll(List.of(more));
        return all;
    }

    private static List<String> side(WidgetLayout l, List<Widget> all) { return l.shown(Widget.Slot.PHONE_SIDE, all).stream().map(Widget::id).toList(); }

    @Test void 처음_설치는_시계와_배터리만() {
        assertEquals(List.of("pocketop/clock", "pocketop/battery"), side(WidgetLayout.FIRST, OLD));
        assertEquals(List.of(), WidgetLayout.FIRST.shown(Widget.Slot.PHONE_TOP, OLD));
    }

    @Test void 쓰던_사람은_앱의_위젯_넷을_그때_차례로() {
        assertEquals(List.of("pocketop/clock", "pocketop/battery", "pocketop/usage", "pocketop/usage-detail"), side(WidgetLayout.BEFORE_WIDGETS, OLD));
    }

    private static List<String> top(WidgetLayout l, List<Widget> all) { return l.shown(Widget.Slot.PHONE_TOP, all).stream().map(Widget::id).toList(); }

    @Test void 오른쪽_칸을_끄면_그_칸의_위젯은_놓이지_않고_머리줄에_시계와_배터리가_온다() {
        Widget a = ext("example.a/one", Widget.Slot.PHONE_SIDE), chip = ext("example.a/two", Widget.Slot.PHONE_TOP);
        List<Widget> on = offered(true, List.of(a, chip)), off = offered(false, List.of(a, chip));
        WidgetLayout l = WidgetLayout.of("pocketop/battery,example.a/one,-pocketop/clock,pocketop/usage");
        assertEquals(List.of(), side(l, off));
        assertEquals(List.of("example.a/two", "pocketop/top-clock", "pocketop/top-battery"), top(l, off));
        assertEquals(List.of("example.a/two"), top(l, on), "칸이 보이면 시계가 둘이 되지 않는다");
        // 끈 동안 머리줄의 것을 끄고 옮겨도, 다시 켜면 칸은 앞과 같다
        WidgetLayout changed = WidgetLayout.of(l.with(off).turn("pocketop/top-clock", false).move("pocketop/top-battery", -1, off).save());
        assertEquals(List.of("example.a/two", "pocketop/top-battery"), top(changed, off));
        assertEquals(side(l, on), side(changed, on));
        assertEquals(List.of("pocketop/battery", "example.a/one", "pocketop/usage"), side(changed, on));
    }

    @Test void 새로_깐_확장의_위젯은_제_자리_끝에_켜진_채_붙는다() {
        Widget a = ext("example.a/one", Widget.Slot.PHONE_SIDE), top = ext("example.a/two", Widget.Slot.PHONE_TOP);
        assertEquals(List.of("pocketop/clock", "pocketop/battery", "example.a/one"), side(WidgetLayout.FIRST, with(a, top)));
        assertEquals(List.of(top), WidgetLayout.FIRST.shown(Widget.Slot.PHONE_TOP, with(a, top)));
    }

    @Test void 끈_것은_꺼진_채로_남고_지운_확장은_돌아오면_그_차례로() {
        Widget a = ext("example.a/one", Widget.Slot.PHONE_SIDE);
        WidgetLayout off = WidgetLayout.of(WidgetLayout.FIRST.turn(a.id(), false).save());
        assertEquals(List.of("pocketop/clock", "pocketop/battery"), side(off, with(a)));
        WidgetLayout first = WidgetLayout.of("example.a/one,pocketop/clock");
        assertEquals(List.of("pocketop/clock"), side(first, OLD));
        assertEquals(List.of("example.a/one", "pocketop/clock"), side(first, with(a)));
    }

    private static List<String> items(WidgetLayout l, Widget.Slot slot, List<Widget> all) {
        return l.items(slot, all).stream().map(i -> (i.on() ? "" : "-") + i.widget().id()).toList();
    }

    @Test void 배치_화면은_꺼진_것과_새것도_보인다() {
        Widget a = ext("example.a/one", Widget.Slot.PHONE_SIDE), top = ext("example.a/two", Widget.Slot.PHONE_TOP);
        assertEquals(List.of("pocketop/clock", "pocketop/battery", "-pocketop/usage", "-pocketop/usage-detail", "example.a/one"), items(WidgetLayout.FIRST, Widget.Slot.PHONE_SIDE, with(a, top)));
        assertEquals(List.of("example.a/two"), items(WidgetLayout.FIRST, Widget.Slot.PHONE_TOP, with(a, top)));
    }

    @Test void 껐다_켜도_제_차례() {
        Widget a = ext("example.a/one", Widget.Slot.PHONE_SIDE), b = ext("example.b/two", Widget.Slot.PHONE_SIDE);
        List<Widget> all = with(a, b);
        // 배치에 없던 둘 가운데 뒤의 것을 꺼도 앞의 것을 앞지르지 않는다
        WidgetLayout off = WidgetLayout.of(WidgetLayout.FIRST.with(all).turn(b.id(), false).save());
        assertEquals(List.of("pocketop/clock", "pocketop/battery", "-pocketop/usage", "-pocketop/usage-detail", "example.a/one", "-example.b/two"), items(off, Widget.Slot.PHONE_SIDE, all));
        assertEquals(items(WidgetLayout.FIRST, Widget.Slot.PHONE_SIDE, all), items(off.turn(b.id(), true), Widget.Slot.PHONE_SIDE, all));
    }

    @Test void 차례는_같은_자리의_이웃과_바꾸고_나머지는_그대로() {
        Widget a = ext("example.a/one", Widget.Slot.PHONE_SIDE), top = ext("example.a/two", Widget.Slot.PHONE_TOP), top2 = ext("example.b/two", Widget.Slot.PHONE_TOP);
        // 사이에 다른 자리의 것과 지운 확장의 것이 있다
        WidgetLayout l = WidgetLayout.of("pocketop/clock,example.a/two,-gone.ext/x,example.a/one,pocketop/battery,example.b/two,-pocketop/usage,-pocketop/usage-detail");
        List<Widget> all = with(a, top, top2);
        assertEquals("example.a/one,example.a/two,-gone.ext/x,pocketop/clock,pocketop/battery,example.b/two,-pocketop/usage,-pocketop/usage-detail", l.move(a.id(), -1, all).save());
        assertEquals(List.of("example.b/two", "example.a/two"), items(l.move(top.id(), 1, all), Widget.Slot.PHONE_TOP, all));
        // 꺼진 것을 지나가도 켜짐은 제 주인을 따라간다
        assertEquals(List.of("pocketop/clock", "example.a/one", "-pocketop/usage", "pocketop/battery", "-pocketop/usage-detail"), items(l.move("pocketop/battery", 1, all), Widget.Slot.PHONE_SIDE, all));
        assertEquals(l.save(), l.move(a.id(), 1, all).move(a.id(), -1, all).save());
    }

    @Test void 끝에서나_없는_위젯은_옮겨지지_않는다() {
        WidgetLayout l = WidgetLayout.BEFORE_WIDGETS;
        assertEquals(l.save(), l.move("pocketop/clock", -1, OLD).save());
        assertEquals(l.with(OLD).save(), l.with(OLD).move("pocketop/panes", 1, OLD).save());
        assertEquals(l.save(), l.move("gone.ext/x", -1, OLD).save());
    }

    @Test void 모두_끄면_비고_처음으로_돌아가지_않는다() {
        WidgetLayout none = WidgetLayout.of(WidgetLayout.FIRST.turn("pocketop/clock", false).turn("pocketop/battery", false).save());
        assertEquals(List.of(), side(none, OLD));
        assertEquals(List.of(), side(WidgetLayout.of(""), OLD));
    }

    @Test void 꼴이_틀린_글은_처음_설치의_배치() {
        for (String s : new String[]{null, "a", "pocketop/clock,", "pocketop/clock,-pocketop/clock", "A/b", "--a/b", "a/b/c", "a/b c"}) {
            assertFalse(WidgetLayout.valid(s), s);
            assertEquals(WidgetLayout.FIRST.save(), WidgetLayout.of(s).save());
        }
        assertTrue(WidgetLayout.valid("-example.hello-widgets/up-time,pocketop/clock"));
    }

    @Test void 테마의_배치는_적은_위젯만_적은_차례로_켠다() {
        WidgetLayout was = WidgetLayout.of("pocketop/clock,gone/x,-pocketop/usage");
        WidgetLayout now = was.only(java.util.Map.of(Widget.Slot.PHONE_SIDE, java.util.List.of("pocketop/usage", "not/here", "pocketop/clock")), OLD);
        assertEquals("gone/x,pocketop/usage,pocketop/clock,-pocketop/battery,-pocketop/usage-detail", now.save());
        assertEquals(was.save(), was.only(java.util.Map.of(), OLD).save());
        assertTrue(WidgetLayout.of("a/b,-c/d,e/f").extendsFrom(WidgetLayout.of("a/b,-c/d")));
        assertFalse(WidgetLayout.of("a/b,c/d,e/f").extendsFrom(WidgetLayout.of("a/b,-c/d")));
    }

    private static final List<String> PACK = List.of("pocketop/clock", "pocketop/battery", "pocketop/usage", "not/here", "pocketop/bar-mic", "pocketop/panes");

    @Test void 묶음은_적은_것만_켜서_앞에_세우고_나머지는_그대로_둔다() {
        Widget a = ext("example.a/one", Widget.Slot.PHONE_SIDE), top = ext("example.a/two", Widget.Slot.PHONE_TOP);
        List<Widget> all = offered(true, List.of(a, top));
        WidgetLayout was = WidgetLayout.of("example.a/one,example.a/two,-gone/x,-pocketop/clock,pocketop/battery").with(all);
        WidgetLayout now = was.front(Widget.Slot.PHONE_SIDE, PACK, all);
        assertEquals(List.of("pocketop/clock", "pocketop/battery", "pocketop/usage", "example.a/one", "-pocketop/usage-detail"), items(now, Widget.Slot.PHONE_SIDE, all));
        for (Widget.Slot s : List.of(Widget.Slot.PHONE_TOP, Widget.Slot.BAR_START, Widget.Slot.BAR_END, Widget.Slot.DESKTOP)) assertEquals(items(was, s, all), items(now, s, all), "다른 자리");
        assertTrue(now.save().contains("-gone/x"));
        assertEquals(was.save(), now.undo(was.part(Widget.Slot.PHONE_SIDE, all), now.part(Widget.Slot.PHONE_SIDE, all), List.of()).save(), "무르면 글까지 같다");
    }

    @Test void 무를_때_사람이_바꾼_것은_지킨다() {
        Widget a = ext("example.a/one", Widget.Slot.PHONE_SIDE), b = ext("example.b/new", Widget.Slot.PHONE_SIDE);
        List<Widget> all = offered(true, List.of(a)), more = offered(true, List.of(a, b));
        WidgetLayout was = WidgetLayout.FIRST.with(all), now = was.front(Widget.Slot.PHONE_SIDE, List.of("pocketop/usage", "pocketop/clock", "pocketop/panes"), all);
        WidgetLayout p = was.part(Widget.Slot.PHONE_SIDE, all), q = now.part(Widget.Slot.PHONE_SIDE, all);
        // 묶음이 켠 것을 끄고, 묶음과 상관없는 것을 껐다: 둘 다 그대로, 차례는 깔기 전으로
        assertEquals(List.of("pocketop/clock", "pocketop/battery", "-pocketop/usage", "-pocketop/usage-detail", "-example.a/one"),
                items(now.turn("pocketop/usage", false).turn(a.id(), false).undo(p, q, List.of()), Widget.Slot.PHONE_SIDE, all));
        // 차례를 바꿨다: 차례는 사람의 것이고 켜고 끈 것만 무른다
        assertEquals(List.of("pocketop/clock", "-pocketop/usage", "pocketop/battery", "-pocketop/usage-detail", "example.a/one"),
                items(now.move("pocketop/clock", -1, all).undo(p, q, List.of()), Widget.Slot.PHONE_SIDE, all));
        // 그 사이에 깐 확장의 위젯은 제자리에
        assertEquals(List.of("pocketop/clock", "pocketop/battery", "-pocketop/usage", "-pocketop/usage-detail", "example.a/one", "example.b/new"),
                items(now.with(more).undo(p, q, List.of()), Widget.Slot.PHONE_SIDE, more));
        assertTrue(items(now.undo(p, q, List.of("pocketop/usage")), Widget.Slot.PHONE_SIDE, all).contains("pocketop/usage"), "남은 묶음이 적은 것은 끄지 않는다");
    }

    @Test void 뺀_패널_목록은_저장된_배치에서도_빠진다() {
        // 오른쪽 칸과 바탕의 패널 목록은 0.5.4 에 뺐다. 켜 둔 것도 꺼 둔 것도 읽을 때 버린다
        assertTrue(WidgetLayout.valid("pocketop/clock,pocketop/panes,-pocketop/battery"), "예전 글도 꼴은 맞다");
        assertEquals("pocketop/clock,-pocketop/battery,pocketop/desk-usage", WidgetLayout.of("pocketop/clock,pocketop/panes,-pocketop/battery,-pocketop/desk-panes,pocketop/desk-usage").save());
        assertEquals("pocketop/clock", WidgetLayout.of("-pocketop/panes,pocketop/clock").save());
        assertEquals("", WidgetLayout.of("pocketop/panes").save(), "그것만 켰으면 빈 배치");
        assertFalse(BuiltinWidgets.ids(BuiltinWidgets.own()).contains("pocketop/panes"));
        assertTrue(BuiltinWidgets.ids(BuiltinWidgets.own()).contains("pocketop/alerts"), "알림 목록은 남는다");
        assertFalse(items(WidgetLayout.of("pocketop/panes,pocketop/clock"), Widget.Slot.PHONE_SIDE, offered(true, List.of())).contains("pocketop/panes"));
        assertFalse(BuiltinWidgets.ids(BuiltinWidgets.own()).contains("pocketop/desk-panes"));
        assertEquals(List.of("pocketop/desk-usage"), items(WidgetLayout.of("pocketop/desk-panes"), Widget.Slot.DESKTOP, offered(true, List.of())));
    }

    @Test void 바탕의_앱_위젯은_처음부터_켜져_있다() {
        List<Widget> all = offered(true, List.of(ext("example.a/d", Widget.Slot.DESKTOP)));
        assertEquals(List.of("pocketop/desk-usage", "example.a/d"), items(WidgetLayout.FIRST, Widget.Slot.DESKTOP, all));
    }

    private static List<String> bar(WidgetLayout l, Widget... more) {
        return l.bar(offered(true, List.of(more))).stream().map(w -> w.id().replace("pocketop/bar-", "")).toList();
    }

    @Test void 막대의_칩은_처음부터_켜져_있고_확장의_칩은_그_안쪽에_선다() {
        Widget s1 = ext("example.a/s", Widget.Slot.BAR_START), e1 = ext("example.a/e", Widget.Slot.BAR_END), e2 = ext("example.b/e", Widget.Slot.BAR_END);
        assertEquals(List.of("camera", "mic", "clock"), bar(WidgetLayout.FIRST));
        List<String> want = List.of("example.a/s", "example.a/e", "example.b/e", "camera", "mic", "clock");
        assertEquals(want, bar(WidgetLayout.FIRST, s1, e1, e2));
        assertEquals(want, bar(WidgetLayout.of("example.a/s,pocketop/clock,example.a/e"), s1, e1, e2), "칩이 배치에 없던 판에서 올라왔다");
        WidgetLayout known = WidgetLayout.FIRST.with(offered(true, List.of(s1, e1)));
        assertEquals(want, bar(known, s1, e1, e2), "나중에 깐 것도 앱의 칩 앞");
    }

    @Test void 뺀_연결_머신_칩은_배치에서_버린다() {
        WidgetLayout l = WidgetLayout.of("pocketop/bar-connect,pocketop/bar-machine,pocketop/bar-clock");
        assertFalse(l.save().contains("bar-connect"), l.save());
        assertFalse(l.save().contains("bar-machine"), l.save());
        assertTrue(bar(l).contains("clock"));
        assertFalse(bar(l).contains("connect") || bar(l).contains("machine"), bar(l).toString());
    }

    @Test void 막대의_칩을_끄고_옮긴_것은_남는다() {
        Widget e = ext("example.a/e", Widget.Slot.BAR_END);
        List<Widget> all = offered(true, List.of(e));
        WidgetLayout l = WidgetLayout.FIRST.with(all).turn("pocketop/bar-camera", false).move("pocketop/bar-clock", -1, all).move("example.a/e", 1, all);
        assertEquals(List.of("example.a/e", "clock", "mic"), bar(WidgetLayout.of(l.save()), e));
    }

    @Test void 테마가_적지_않은_막대의_칩은_끄지_않는다() {
        Widget s = ext("example.a/s", Widget.Slot.BAR_START), e = ext("example.a/e", Widget.Slot.BAR_END), e2 = ext("example.b/e", Widget.Slot.BAR_END);
        List<Widget> all = offered(true, List.of(s, e, e2));
        WidgetLayout was = WidgetLayout.FIRST.with(all).turn("pocketop/bar-mic", false);
        WidgetLayout now = was.only(java.util.Map.of(Widget.Slot.BAR_START, List.of("example.a/s"), Widget.Slot.BAR_END, List.of("example.b/e", "pocketop/bar-clock")), all);
        assertEquals(List.of("example.a/s", "example.b/e", "clock", "camera"), bar(now, s, e, e2));
    }

    @Test void 새_칩이_끼어든_것은_사람이_바꾼_것이_아니다() {
        Widget e = ext("example.a/e", Widget.Slot.BAR_END);
        WidgetLayout put = WidgetLayout.FIRST.with(offered(true, List.of())), now = put.with(offered(true, List.of(e)));
        assertTrue(now.extendsFrom(put));
        assertFalse(now.turn("pocketop/bar-clock", false).extendsFrom(put));
        assertFalse(now.move("pocketop/bar-clock", -1, offered(true, List.of(e))).extendsFrom(put));
        assertFalse(put.extendsFrom(now));
    }
}
