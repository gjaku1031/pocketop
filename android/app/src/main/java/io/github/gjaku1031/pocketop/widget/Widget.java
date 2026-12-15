package io.github.gjaku1031.pocketop.widget;

import java.util.List;
import java.util.Map;

/**
 * 위젯 선언 하나 (확장 규격 3.6): 어느 자리에 어떤 모양으로 무슨 값을 보이는가. 앱의 기본 위젯({@link BuiltinWidgets})과
 * 확장이 선언한 위젯이 같은 꼴이라 엔진과 화면은 누구 것인지 모른다.
 *
 * @param id     {@code <확장 id>/<위젯 id>}. 앱의 것은 {@code pocketop/…}
 * @param label  모양 옆에 붙는 이름 (기기 언어). 없으면 null
 */
public record Widget(String id, Slot slot, Shape shape, String label, Source source) {
    /** 앱이 그리는 자리 (규격 3.6) */
    public enum Slot {
        /** 폰 화면 오른쪽 칸 */
        PHONE_SIDE,
        /** 폰 화면 머리줄의 오른쪽 끝 */
        PHONE_TOP,
        /** 데스크탑 막대의 앞쪽: 시작 메뉴 다음 */
        BAR_START,
        /** 데스크탑 막대의 뒤쪽: 앱의 머신·사용량·카메라·마이크·시계 칩이 있는 곳 */
        BAR_END,
        /** 데스크탑 바탕 위. 앱의 막대 위젯을 바탕에도 놓았을 때 보인다 */
        DESKTOP;

        public boolean bar() { return this == BAR_START || this == BAR_END; }
    }

    public enum Shape {
        TEXT, BAR, ICON, GRAPH, CHIP,
        /** 한 줄에 막대 여럿 */
        BARS,
        /** 여러 줄 */
        LIST,
        /** 배터리 그림 안에 숫자. 앱의 배터리 위젯만 쓴다: 확장의 manifest 에는 없는 모양이다 */
        BATTERY
    }

    public sealed interface Source permits Builtin, Command { }

    /** 앱에 든 원천. 앱이 모르는 이름이면 위젯은 "—" 로 보인다 */
    public record Builtin(String name) implements Source { }

    /**
     * 게스트 명령. 셸을 거치지 않는다.
     *
     * @param everySec 다시 돌리는 간격 (초). {@link #MIN_EVERY_SEC} 보다 짧으면 그것으로 친다
     * @param env      더 얹을 환경 변수 (확장의 것, 규격 4.2)
     */
    public record Command(List<String> argv, int everySec, Map<String, String> env) implements Source {
        public Command {
            argv = List.copyOf(argv);
            env = Map.copyOf(env);
            everySec = Math.max(MIN_EVERY_SEC, everySec);
        }
    }

    /** 가장 짧은 간격 (결정 38) */
    public static final int MIN_EVERY_SEC = 5;
}
