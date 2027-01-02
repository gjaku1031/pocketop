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
    /** 폰이 풀어 준 그림. null 이면 깨진 그림이다 */
    Picture decoded = new Picture(252, 252, new int[252 * 252]);
    final List<String> phone = new ArrayList<>();
    final Notifier n = new Notifier(new Notifier.Phone() {
        @Override public boolean enabled() { return on; }
        @Override public Picture decode(byte[] png) { return decoded; }
        @Override public void show(String title, String text, String group, Picture icon) { phone.add(title + "|" + text + "|" + group); }
        @Override public void fold(int count, String title) { phone.add("묶음 " + count + "|" + title); }
    }, new NotifyFlood(() -> now));

    @Test void 제어_문자와_방향_바꿈_글자를_지우고_길면_자른다() {
        n.post("  제목\t\u202e뒤집기\u0007 ", "첫 줄\n둘째 줄\r", null, null);
        assertEquals("제목 뒤집기|첫 줄\n둘째 줄|null", phone.get(0));
        n.post("가".repeat(200), "나".repeat(1000), "ci", null);
        String[] p = phone.get(1).split("\\|");
        assertEquals(Notifier.TITLE, p[0].codePointCount(0, p[0].length()));
        assertTrue(p[0].endsWith("…"));
        assertEquals(Notifier.TEXT, p[1].codePointCount(0, p[1].length()));
        assertEquals("ci", p[2]);
    }

    @Test void 빈_제목과_긴_묶음_이름은_받지_않는다() {
        assertEquals("title", assertThrows(Notifier.BadInput.class, () -> n.post(" \u0007 ", "글", null, null)).field);
        assertEquals("group", assertThrows(Notifier.BadInput.class, () -> n.post("제목", null, "g".repeat(41), null)).field);
        assertTrue(phone.isEmpty());
    }

    @Test void 꺼_두면_폰에는_띄우지_않되_쏟아짐은_센다() {
        on = false;
        for (int i = 0; i < 30; i++) assertEquals(Notifier.Outcome.OFF, n.post("제목", null, null, null).outcome());
        assertEquals(Notifier.Outcome.TOO_OFTEN, n.post("제목", null, null, null).outcome());
        assertTrue(phone.isEmpty());
    }

    @Test void 쏟아지면_한_줄로_묶고_넘치면_거절한다() {
        for (int i = 0; i < 5; i++) assertEquals(Notifier.Outcome.SHOWN, n.post("일 " + i, null, null, null).outcome());
        Notifier.Result r = n.post("일 5", null, null, null);
        assertEquals(Notifier.Outcome.FOLDED, r.outcome());
        assertEquals(1, r.count());
        assertEquals("묶음 1|일 5", phone.get(5));
        for (int i = 6; i < 30; i++) n.post("일 " + i, null, null, null);
        Notifier.Result no = n.post("넘침", null, null, null);
        assertEquals(Notifier.Outcome.TOO_OFTEN, no.outcome());
        assertEquals(60, no.count());
        assertEquals(30, phone.size(), "거절한 것은 폰에 가지 않는다");
    }

    // ================= 폰 화면 오른쪽 칸 (SideAlerts) =================
    final SideAlerts side = new SideAlerts();
    long wall = 1_000_000;
    final Notifier withSide = new Notifier(new Notifier.Phone() {
        @Override public boolean enabled() { return on; }
        @Override public Picture decode(byte[] png) { return decoded; }
        @Override public void show(String title, String text, String group, Picture icon) { phone.add(title + (icon == null ? "" : " 그림 " + icon.width())); }
        @Override public void fold(int count, String title) { phone.add("묶음 " + count); }
    }, new NotifyFlood(() -> now), side, () -> wall);

    @Test void 띄운_알림은_오른쪽_칸에도_한_줄_같은_묶음은_덮는다() {
        withSide.post("빌드", "시작", "ci", null);
        wall += 5_000;
        withSide.post("빌드", "끝", "ci", null);
        withSide.post("메일", null, null, null);
        List<SideAlerts.Row> rows = side.rows();
        assertEquals(2, rows.size());
        assertEquals(new SideAlerts.Alert(Notifier.FROM, null, "메일", "", null), rows.get(0).alert());
        assertEquals(new SideAlerts.Alert(Notifier.FROM, "ci", "빌드", "끝", null), rows.get(1).alert());
        assertEquals(1_005_000, rows.get(1).at());
    }

    @Test void 폰의_채널을_꺼도_오른쪽_칸에는_쌓이고_거절한_알림은_넣지_않는다() {
        on = false;
        assertEquals(Notifier.Outcome.OFF, withSide.post("꺼짐", null, null, null).outcome());
        assertEquals("꺼짐", side.rows().get(0).alert().title());
        assertTrue(phone.isEmpty());
        on = true;
        for (int i = 1; i < 30; i++) withSide.post("일 " + i, null, null, null);
        assertEquals(SideAlerts.MAX, side.rows().size(), "묶인 것도 들어가고, 넘치면 오래된 줄이 빠진다");
        assertEquals("일 29", side.rows().get(0).alert().title());
        assertEquals(Notifier.Outcome.TOO_OFTEN, withSide.post("넘침", null, null, null).outcome());
        assertEquals("일 29", side.rows().get(0).alert().title());
    }

    @Test void 그림은_폰에는_받은_대로_오른쪽_칸에는_줄여_간다() {
        withSide.post("빌드", null, null, PictureTest.png(252, 252));
        assertEquals(List.of("빌드 그림 252"), phone);
        assertEquals(SideAlerts.ICON, side.rows().get(0).alert().icon().width());
    }

    @Test void 쓸_수_없는_그림이면_알리지_않고_쏟아짐에도_세지_않는다() {
        assertEquals("icon", assertThrows(Notifier.BadInput.class, () -> withSide.post("빌드", null, null, "~/a.png")).field);
        decoded = null;   // 머리는 맞는데 뒤가 깨졌다
        for (int i = 0; i < 40; i++) assertEquals("icon", assertThrows(Notifier.BadInput.class, () -> withSide.post("빌드", null, null, PictureTest.png(9, 9))).field);
        assertTrue(phone.isEmpty() && side.rows().isEmpty());
        assertEquals(Notifier.Outcome.SHOWN, withSide.post("빌드", null, null, null).outcome());
    }
}
