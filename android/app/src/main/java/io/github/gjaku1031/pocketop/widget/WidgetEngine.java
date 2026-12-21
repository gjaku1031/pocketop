package io.github.gjaku1031.pocketop.widget;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 위젯의 값을 언제 읽는가: 보이는 동안만 읽어 폰 화면이 가려진 뒤에 힘을 쓰지 않는다. 그리는 것은 {@link Screen} 이 한다.
 * <ul>
 * <li>보이는 동안({@link #start}~{@link #stop})만 원천을 열어 둔다.</li>
 * <li>앱에 든 원천은 값이 바뀔 때 스스로 알린다. 같은 원천을 여러 위젯이 써도 한 번만 연다.</li>
 * <li>앱이 모르는 원천의 위젯은 "—" 로 보인다.</li>
 * </ul>
 * 안드로이드 클래스를 쓰지 않는다. 모든 일은 한 스레드(앱에서는 메인)에서 한다.
 */
public final class WidgetEngine {
    /** 앱에 든 원천. 열면 지금 값부터 낸다. 돌려준 것을 부르면 그만 낸다 */
    public interface Source {
        /**
         * 원천을 연다. 지금 값을 바로 한 번 내고, 바뀔 때마다 낸다 (엔진의 스레드에서).
         *
         * @param out 값을 받는 곳
         * @return 부르면 그만 내는 것
         */
        Runnable open(Consumer<WidgetValue> out);
    }

    /** 그리는 쪽 */
    public interface Screen {
        /**
         * 위젯 하나를 다시 그린다.
         *
         * @param s 그 위젯과 값
         */
        void show(Shown s);
    }

    /**
     * 위젯 하나에 보일 것.
     *
     * @param widget 위젯
     * @param value  마지막으로 받은 값. 아직 없으면 {@link WidgetValue#NONE}
     */
    public record Shown(Widget widget, WidgetValue value) { }

    private final Map<String, Source> sources;
    private final Screen screen;
    private final Map<String, Shown> cells = new LinkedHashMap<>();
    /** 열어 둔 원천의 이름 → 닫기 */
    private final Map<String, Runnable> open = new HashMap<>();
    private boolean visible;

    /**
     * 화면 하나의 위젯 엔진을 만든다. 원천은 보일 때만 연다.
     *
     * @param sources 앱에 든 원천의 이름 → 원천
     * @param screen  그리는 쪽
     */
    public WidgetEngine(Map<String, Source> sources, Screen screen) {
        this.sources = Map.copyOf(sources);
        this.screen = screen;
    }

    /**
     * 보일 위젯을 바꾼다. 그대로인 위젯은 받은 값을 이어 간다.
     *
     * @param widgets 보일 위젯, 차례대로
     */
    public void set(Collection<Widget> widgets) {
        boolean was = visible;
        stop();
        Map<String, Shown> before = new HashMap<>(cells);
        cells.clear();
        for (Widget w : widgets) {
            Shown old = before.get(w.id());
            cells.put(w.id(), old != null && old.widget().equals(w) ? old : new Shown(w, WidgetValue.NONE));
        }
        for (Shown s : cells.values()) screen.show(s);
        if (was) start();
    }

    /** 보이기 시작한다: 놓인 위젯의 원천을 연다 */
    public void start() {
        if (visible) return;
        visible = true;
        for (Shown s : new ArrayList<>(cells.values())) open(s.widget().source());
    }

    /** 숨는다: 연 원천을 모두 닫는다 */
    public void stop() {
        if (!visible) return;
        visible = false;
        open.values().forEach(Runnable::run);
        open.clear();
    }

    /**
     * 지금 보이는 것 (디버그, 언어가 바뀐 뒤 다시 그리기).
     *
     * @return 놓인 차례대로
     */
    public List<Shown> shown() { return new ArrayList<>(cells.values()); }

    private void open(String name) {
        Source s = sources.get(name);
        if (s == null || open.containsKey(name)) return;
        open.put(name, () -> { });   // 여는 중에 값이 와도 두 번 열지 않게
        open.put(name, s.open(v -> {
            if (!visible) return;
            for (Shown c : new ArrayList<>(cells.values())) {
                if (!c.widget().source().equals(name)) continue;
                Shown now = new Shown(c.widget(), v);
                cells.put(c.widget().id(), now);
                screen.show(now);
            }
        }));
    }
}
