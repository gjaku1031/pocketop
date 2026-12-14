package io.github.gjaku1031.pocketop.connect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.widget.WidgetValue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 패널 목록 위젯의 줄 (#160) */
class PaneRowsTest {
    private static AgentList.Agent agent(String name, String status, String title, String space) {
        return new AgentList.Agent("w1:p1", "claude", status, "w1", space, 1, name, title, false, 1, "", false, name);
    }

    private static List<String> rows(WidgetValue v) {
        return v.lines().stream().map(l -> l.label() + "|" + l.value() + "|" + l.note() + "|" + l.valueTone()).toList();
    }

    @Test void 사람을_기다리는_것이_위로_오고_나머지는_차례_그대로() {
        assertEquals(List.of("셋|확인 필요|앱|WARN", "둘|끝남|앱|OK", "하나|일하는 중||NORMAL", "다섯|일하는 중|앱|NORMAL", "넷|쉼|앱|MUTED", "여섯|paused|앱|MUTED"),
                rows(PaneRows.of(List.of(agent("하나", "working", "", ""), agent("둘", "done", "", "앱"), agent("셋", "blocked", "", "앱"),
                        agent("넷", "idle", "", "앱"), agent("다섯", "working", "", "앱"), agent("여섯", "paused", "", "앱")))));
    }

    @Test void 이름이_없으면_herdr_처럼_에이전트이고_길면_자른다() {
        List<WidgetValue.Line> l = PaneRows.of(List.of(agent("", "idle", "세션 저장", ""), new AgentList.Agent("w1:p9", "", "idle", "w1", "", 1, "memo", "", false, 1, "", false, ""), agent("가".repeat(30), "idle", "", ""))).lines();
        assertEquals("claude", l.get(0).label());
        assertEquals("w1:p9", l.get(1).label(), "폴더에서 지어낸 이름(memo)은 herdr 화면에 없다");
        assertEquals("가".repeat(PaneRows.NAME_MAX - 1) + "…", l.get(2).label());
    }

    @Test void 여덟_줄을_넘지_않는다() {
        List<AgentList.Agent> many = new ArrayList<>();
        for (int i = 0; i < 8; i++) many.add(agent("p" + i, "idle", "", ""));
        assertEquals(8, PaneRows.of(many).lines().size());
        many.add(agent("막힘", "blocked", "", ""));
        List<String> l = rows(PaneRows.of(many));
        assertEquals(8, l.size());
        assertTrue(l.get(0).startsWith("막힘"));
        assertEquals("|2개 더||MUTED", l.get(7));
    }

    /** 막대의 마스코트가 움직이는 동안 (#179). 앞의 여덟 줄에 들지 못한 것도 센다 */
    @Test void 일하는_에이전트가_하나라도_있나() {
        List<AgentList.Agent> many = new ArrayList<>();
        for (int i = 0; i < 9; i++) many.add(agent("p" + i, i % 2 == 0 ? "blocked" : "done", "", ""));
        assertFalse(PaneRows.of(many).busy());
        many.add(agent("일", "working", "", ""));
        assertTrue(PaneRows.of(many).busy());
        for (WidgetValue v : List.of(PaneRows.of(List.of()), PaneRows.detached(), PaneRows.unread())) assertFalse(v.busy());
    }

    @Test void 보일_것이_없으면_까닭_한_줄() {
        assertEquals(List.of("|에이전트 패널이 없어요||MUTED"), rows(PaneRows.of(List.of())));
        assertEquals(List.of("|붙은 머신이 없어요||MUTED"), rows(PaneRows.detached()));
        assertEquals(List.of("|패널을 읽지 못했어요||MUTED"), rows(PaneRows.unread()));
    }
}
