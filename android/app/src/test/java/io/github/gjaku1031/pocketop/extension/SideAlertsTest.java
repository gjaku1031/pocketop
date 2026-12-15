package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 오른쪽 칸의 알림 목록 (#195) */
class SideAlertsTest {
    private final List<String> posted = new ArrayList<>(), cancelled = new ArrayList<>();
    private final SideAlerts list = new SideAlerts(new SideAlerts.Phone() {
        @Override public void post(String key, ExtensionAlerts.Alert a) { posted.add(key); }
        @Override public void cancel(String key) { cancelled.add(key); }
    });

    private static ExtensionAlerts.Alert alert(String tag, String text) { return new ExtensionAlerts.Alert("example.a", "Alpha", tag, "", text, true); }

    private static ExtensionAlerts.Alert agent(String tag) {
        return new ExtensionAlerts.Alert("ssh", "Servers", tag, "worker", "Done · dev", true, "claude", List.of("pocketop-ssh", "focus", "dev", "w1:p2"));
    }

    private List<String> texts() { return list.rows().stream().map(r -> r.alert().text()).toList(); }

    @Test void 아홉째가_오면_가장_오래된_것이_빠진다() {
        for (int i = 1; i <= SideAlerts.MAX + 1; i++) list.add(alert(null, "" + i), i);
        assertEquals(List.of("9", "8", "7", "6", "5", "4", "3", "2"), texts(), "최근 것이 위");
    }

    @Test void 같은_묶음은_한_줄로_덮고_위로_온다() {
        list.add(alert("a", "1"), 1);
        list.add(alert("b", "2"), 2);
        list.add(alert("a", "3"), 3);
        assertEquals(List.of("3", "2"), texts());
        list.add(new ExtensionAlerts.Alert("example.b", "Beta", "a", "", "4", true), 4);
        assertEquals(List.of("4", "3", "2"), texts(), "묶음은 확장마다 따로");
    }

    @Test void clear_는_제_묶음만_거둔다() {
        list.add(alert("a", "1"), 1);
        list.add(alert("b", "2"), 2);
        assertFalse(list.clear("example.b", "a"), "남의 묶음");
        assertTrue(list.clear("example.a", "a"));
        assertEquals(List.of("2"), texts());
        assertFalse(list.clear("example.a", "a"), "이미 빠졌다");
    }

    @Test void 누른_줄은_빠지고_갈_곳을_준다() {
        list.add(agent("dev w1:p2"), 1);
        SideAlerts.Row r = list.take(list.rows().get(0).key());
        assertEquals(List.of("pocketop-ssh", "focus", "dev", "w1:p2"), r.alert().open());
        assertEquals(List.of(), list.rows());
        assertNull(list.take(r.key()));
        assertEquals(List.of("run", "ssh", "open", "pocketop-ssh", "focus", "dev", "w1:p2"), ExtensionRun.open("ssh", r.alert().open()).args());
        assertEquals("open:ssh/pocketop-ssh", ExtensionRun.open("ssh", r.alert().open()).mark());
    }

    // ================= 폰의 알림창 =================
    @Test void 폰_화면이_떠_있으면_알림창에_가지_않는다() {
        list.shown(true);
        list.add(agent("dev w1:p2"), 1);
        assertEquals(List.of(), posted);
        assertEquals(1, list.rows().size());
    }

    @Test void 폰_화면이_없으면_에이전트의_알림만_알림창에도() {
        list.add(agent("dev w1:p2"), 1);
        list.add(alert("a", "plain"), 2);
        assertEquals(List.of("ssh/dev w1:p2"), posted);
    }

    @Test void 목록에서_빠지면_알림창의_줄도_지운다() {
        list.add(agent("p1"), 1);
        list.add(agent("p2"), 2);
        list.add(agent("p3"), 3);
        list.clear("ssh", "p1");
        list.take("ssh/p2");
        list.drop("ssh");
        assertEquals(List.of("ssh/p1", "ssh/p2", "ssh/p3"), cancelled);
        for (int i = 0; i <= SideAlerts.MAX; i++) list.add(agent("q" + i), 10 + i);
        assertEquals(List.of("ssh/q0"), cancelled.subList(3, cancelled.size()), "넘쳐 빠져도");
        list.shown(true);
        list.add(agent("q8"), 30);
        assertEquals("ssh/q8", cancelled.get(cancelled.size() - 1), "덮은 것이 알림창에 가지 않으면 앞의 것을 지운다");
    }
}
