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

    @Test void 꺼_두면_띄우지_않고_세지도_않는다() {
        on = false;
        for (int i = 0; i < 40; i++) assertEquals(Notifier.Outcome.OFF, n.post("제목", null, null).outcome());
        on = true;
        assertEquals(Notifier.Outcome.SHOWN, n.post("제목", null, null).outcome());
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
}
