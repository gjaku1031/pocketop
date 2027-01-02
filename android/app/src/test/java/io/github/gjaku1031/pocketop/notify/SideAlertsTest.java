package io.github.gjaku1031.pocketop.notify;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 오른쪽 칸의 알림 목록 (#195) */
class SideAlertsTest {
    private final SideAlerts list = new SideAlerts();
    private int changed;

    SideAlertsTest() { list.addObserver(() -> changed++); }

    private static SideAlerts.Alert alert(String tag, String text) { return new SideAlerts.Alert("build", tag, "", text, null, null, 0); }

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
        list.add(new SideAlerts.Alert("backup", "a", "", "4", null, null, 0), 4);
        assertEquals(List.of("4", "3", "2"), texts(), "묶음은 보낸 쪽마다 따로");
    }

    @Test void clear_는_제_묶음만_거둔다() {
        list.add(alert("a", "1"), 1);
        list.add(alert("b", "2"), 2);
        assertFalse(list.clear("backup", "a"), "남의 묶음");
        assertTrue(list.clear("build", "a"));
        assertEquals(List.of("2"), texts());
        assertFalse(list.clear("build", "a"), "이미 빠졌다");
    }

    @Test void 누른_줄은_빠진다() {
        list.add(alert("a", "1"), 1);
        SideAlerts.Row r = list.take(list.rows().get(0).key());
        assertEquals("1", r.alert().text());
        assertEquals(List.of(), list.rows());
        assertNull(list.take(r.key()));
    }

    @Test void 바뀌면_알린다() {
        list.add(alert("a", "1"), 1);
        list.clear("build", "a");
        list.clear("build", "a");
        assertEquals(2, changed, "바뀌지 않은 거둠은 알리지 않는다");
    }

    @Test void 얼마_전() {
        assertEquals(0, SideAlerts.minutes(10_000, 50_000));
        assertEquals(2, SideAlerts.minutes(0, 150_000));
        assertEquals(0, SideAlerts.minutes(100, 0), "시계가 뒤로 가도 음수가 아니다");
    }
}
