package io.github.gjaku1031.pocketop.connect;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.widget.WidgetValue;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Line;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Tone;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 패널 목록 위젯의 줄 (#160, 기획서 9.3): 붙은 머신의 에이전트 패널마다 이름 · 상태 · 스페이스 한 줄. 사람을 기다리는 것이 위로 온다.
 * 패널을 얼마나 자주 읽는지는 {@code PaneSource}. 안드로이드 클래스를 쓰지 않는다
 */
public final class PaneRows {
    /** 줄 수의 끝. 넘치면 마지막 줄이 나머지의 수다: 오른쪽 칸의 다른 위젯을 밀어내지 않게 (예전 폰 화면의 패널 목록과 같은 수) */
    static final int MAX = 8;
    /** 이름의 길이. 그리는 쪽이 가장 긴 이름에 상태의 자리를 맞춘다 */
    static final int NAME_MAX = 18;

    private PaneRows() { }

    /** 붙은 머신이 없다 */
    public static WidgetValue detached() { return hint(R.string.panes_detached); }

    /** 머신의 패널을 읽지 못했다 */
    public static WidgetValue unread() { return hint(R.string.panes_unread); }

    private static WidgetValue hint(int text) { return WidgetValue.panel(List.of(), List.of(new Line("", Texts.get(text), Tone.MUTED, "", Tone.MUTED))); }

    public static WidgetValue of(List<AgentList.Agent> agents) {
        if (agents.isEmpty()) return hint(R.string.panes_none);
        List<AgentList.Agent> sorted = new ArrayList<>(agents);
        sorted.sort(Comparator.comparingInt(a -> State.of(a.status).ordinal()));   // 상태가 같으면 herdr 의 차례 그대로
        int shown = sorted.size() > MAX ? MAX - 1 : sorted.size();
        List<Line> rows = new ArrayList<>();
        for (AgentList.Agent a : sorted.subList(0, shown)) {
            State s = State.of(a.status);
            rows.add(new Line(cut(name(a)), s.text == 0 ? a.status : Texts.get(s.text), s.tone, a.workspace, Tone.MUTED));
        }
        if (shown < sorted.size()) rows.add(new Line("", Texts.get(R.string.panes_more, sorted.size() - shown), Tone.MUTED, "", Tone.MUTED));
        return WidgetValue.panel(List.of(), rows, agents.stream().anyMatch(a -> State.of(a.status) == State.WORKING));
    }

    /** 앞에 설 것부터 */
    private enum State {
        BLOCKED(R.string.agent_blocked, Tone.WARN), DONE(R.string.agent_done, Tone.OK), WORKING(R.string.panes_working, Tone.NORMAL),
        IDLE(R.string.panes_idle, Tone.MUTED),
        /** herdr 가 새로 만든 상태: 그 낱말을 그대로 보인다 */
        OTHER(0, Tone.MUTED);

        final int text;
        final Tone tone;

        State(int text, Tone tone) {
            this.text = text;
            this.tone = tone;
        }

        static State of(String status) {
            return switch (status) {
                case "blocked" -> BLOCKED;
                case "done" -> DONE;
                case "working" -> WORKING;
                case "idle" -> IDLE;
                default -> OTHER;
            };
        }
    }

    /** herdr 화면에 보이는 이름: 사용자가 붙인 이름, 없으면 에이전트 (codex). 폴더에서 지어낸 이름은 쓰지 않는다. 그것도 없으면 터미널 제목, herdr 의 번호 */
    private static String name(AgentList.Agent a) {
        for (String s : new String[]{a.given, a.agent, a.title}) if (!s.isEmpty()) return s;
        return a.paneId;
    }

    private static String cut(String s) {
        return s.codePointCount(0, s.length()) <= NAME_MAX ? s : s.substring(0, s.offsetByCodePoints(0, NAME_MAX - 1)) + "…";
    }
}
