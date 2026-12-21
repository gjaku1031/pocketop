package io.github.gjaku1031.pocketop.widget;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 앱에 든 원천을 엔진 여럿이 함께 쓰게 나눈다: 폰 화면이 둘 겹쳐 있어도 배터리·폰 사용량을 두 번 재지 않는다.
 * 처음 여는 쪽이 원천을 열고, 마지막으로 닫는 쪽이 닫는다. 나중에 온 쪽은 마지막 값을 바로 받는다. 한 스레드에서만 부른다
 */
public final class SharedSources {
    private SharedSources() { }

    /**
     * 원천마다 나눠 쓰는 꺼풀을 씌운다.
     *
     * @param sources 앱에 든 원천의 이름 → 원천
     * @return 같은 이름 → 나눠 쓰는 원천 (바꿀 수 없는 표)
     */
    public static Map<String, WidgetEngine.Source> of(Map<String, WidgetEngine.Source> sources) {
        Map<String, WidgetEngine.Source> out = new HashMap<>();
        sources.forEach((name, s) -> out.put(name, new Shared(s)));
        return Map.copyOf(out);
    }

    private static final class Shared implements WidgetEngine.Source {
        private final WidgetEngine.Source source;
        private final List<Consumer<WidgetValue>> outs = new ArrayList<>();
        private WidgetValue last;
        private Runnable close;

        Shared(WidgetEngine.Source source) { this.source = source; }

        @Override public Runnable open(Consumer<WidgetValue> out) {
            Consumer<WidgetValue> mine = out::accept;   // 같은 곳이 두 번 열어도 따로 센다
            outs.add(mine);
            if (outs.size() == 1) close = source.open(v -> {
                last = v;
                for (Consumer<WidgetValue> o : List.copyOf(outs)) o.accept(v);
            });
            else if (last != null) mine.accept(last);
            return () -> {
                if (!outs.remove(mine) || !outs.isEmpty()) return;
                last = null;
                close.run();
            };
        }
    }
}
