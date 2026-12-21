package io.github.gjaku1031.pocketop.notify;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 알림 글 다듬기, 꺼 둔 폰, 묶음 */
class NotifierTest {
    long now;
    boolean on = true;
    final List<String> phone = new ArrayList<>();
    final Notifier n = new Notifier(new Notifier.Phone() {
        @Override public boolean enabled() { return on; }
        @Override public void show(String title, String text, String group) { phone.add(title + "|" + text + "|" + group); }
        @Override public void fold(int count, String title) { phone.add("묶음 " + count + "|" + title); }
    }, new NotifyFlood(() -> now));

    @Test void 제어_문자와_방향_바꿈_글자를_지우고_길면_자른다() {
        n.post("  제목\t\u202e뒤집기\u0007 ", "첫 줄\n둘째 줄\r", null);
        assertEquals("제목 뒤집기|첫 줄\n둘째 줄|null", phone.get(0));
        n.post("가".repeat(200), "나".repeat(1000), "ci");
        String[] p = phone.get(1).split("\\|");
        assertEquals(Notifier.TITLE, p[0].codePointCount(0, p[0].length()));
        assertTrue(p[0].endsWith("…"));
        assertEquals(Notifier.TEXT, p[1].codePointCount(0, p[1].length()));
        assertEquals("ci", p[2]);
    }

    @Test void 빈_제목과_긴_묶음_이름은_받지_않는다() {
        assertEquals("title", assertThrows(Notifier.BadInput.class, () -> n.post(" \u0007 ", "글", null)).field);
        assertEquals("group", assertThrows(Notifier.BadInput.class, () -> n.post("제목", null, "g".repeat(41))).field);
        assertTrue(phone.isEmpty());
    }

    @Test void 꺼_두면_폰에는_띄우지_않되_쏟아짐은_센다() {
        on = false;
        for (int i = 0; i < 30; i++) assertEquals(Notifier.Outcome.OFF, n.post("제목", null, null).outcome());
        assertEquals(Notifier.Outcome.TOO_OFTEN, n.post("제목", null, null).outcome());
        assertTrue(phone.isEmpty());
    }

    @Test void 쏟아지면_한_줄로_묶고_넘치면_거절한다() {
        for (int i = 0; i < 5; i++) assertEquals(Notifier.Outcome.SHOWN, n.post("일 " + i, null, null).outcome());
        Notifier.Result r = n.post("일 5", null, null);
        assertEquals(Notifier.Outcome.FOLDED, r.outcome());
        assertEquals(1, r.count());
        assertEquals("묶음 1|일 5", phone.get(5));
        for (int i = 6; i < 30; i++) n.post("일 " + i, null, null);
        Notifier.Result no = n.post("넘침", null, null);
        assertEquals(Notifier.Outcome.TOO_OFTEN, no.outcome());
        assertEquals(60, no.count());
        assertEquals(30, phone.size(), "거절한 것은 폰에 가지 않는다");
    }

    // ================= 폰 화면 오른쪽 칸 (SideAlerts) =================
    final SideAlerts side = new SideAlerts();
    long wall = 1_000_000;
    final Notifier withSide = new Notifier(new Notifier.Phone() {
        @Override public boolean enabled() { return on; }
        @Override public void show(String title, String text, String group) { phone.add(title); }
        @Override public void fold(int count, String title) { phone.add("묶음 " + count); }
    }, new NotifyFlood(() -> now), side, () -> wall);

    @Test void 띄운_알림은_오른쪽_칸에도_한_줄_같은_묶음은_덮는다() {
        withSide.post("빌드", "시작", "ci");
        wall += 5_000;
        withSide.post("빌드", "끝", "ci");
        withSide.post("메일", null, null);
        List<SideAlerts.Row> rows = side.rows();
        assertEquals(2, rows.size());
        assertEquals(new SideAlerts.Alert(Notifier.FROM, null, "메일", ""), rows.get(0).alert());
        assertEquals(new SideAlerts.Alert(Notifier.FROM, "ci", "빌드", "끝"), rows.get(1).alert());
        assertEquals(1_005_000, rows.get(1).at());
    }

    @Test void 폰의_채널을_꺼도_오른쪽_칸에는_쌓이고_거절한_알림은_넣지_않는다() {
        on = false;
        assertEquals(Notifier.Outcome.OFF, withSide.post("꺼짐", null, null).outcome());
        assertEquals("꺼짐", side.rows().get(0).alert().title());
        assertTrue(phone.isEmpty());
        on = true;
        for (int i = 1; i < 30; i++) withSide.post("일 " + i, null, null);
        assertEquals(SideAlerts.MAX, side.rows().size(), "묶인 것도 들어가고, 넘치면 오래된 줄이 빠진다");
        assertEquals("일 29", side.rows().get(0).alert().title());
        assertEquals(Notifier.Outcome.TOO_OFTEN, withSide.post("넘침", null, null).outcome());
        assertEquals("일 29", side.rows().get(0).alert().title());
    }
}
