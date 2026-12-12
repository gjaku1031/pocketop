package io.github.gjaku1031.pocketop.widget;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 위젯 배치: 어느 위젯을 켜고 어떤 차례로 보이는가. 자리({@link Widget.Slot})는 위젯이 정하므로 여기에 없다.
 * <ul>
 * <li>배치에 없는 확장의 위젯은 켜진 채 맨 끝에 붙는다 (규격 3.6). 배치에 없는 앱의 위젯은 꺼진 것이다: 업데이트가 새 위젯을 멋대로 켜지 않는다.</li>
 * <li>지금 없는 위젯(지운 확장)도 배치에 남는다. 다시 깔면 그 차례로 돌아온다. 홈 타일의 자리와 같은 규칙이다.</li>
 * </ul>
 * 저장하는 글은 차례대로 id 를 쉼표로 이은 것이고 꺼진 것은 앞에 {@code -} 가 붙는다. 값은 바꾸지 않고 새로 만든다.
 */
public final class WidgetLayout {
    /** 처음 설치 (결정 23) */
    public static final WidgetLayout FIRST = of("pocketop/clock,pocketop/battery");
    /** 위젯이 생기기 전부터 쓰던 사람: 그때의 오른쪽 칸 그대로 */
    public static final WidgetLayout BEFORE_WIDGETS = of("pocketop/clock,pocketop/battery,pocketop/usage,pocketop/usage-detail");

    /** 읽을 수 있는 수의 한도 (손으로 고친 글 막기) */
    private static final int MAX = 400;

    /** 차례대로 id → 켜짐 */
    private final Map<String, Boolean> order;

    private WidgetLayout(Map<String, Boolean> order) { this.order = order; }

    /** 저장된 글. 꼴이 틀리면 처음 설치의 배치 */
    public static WidgetLayout of(String saved) {
        if (!valid(saved)) return FIRST;
        Map<String, Boolean> m = new LinkedHashMap<>();
        if (!saved.isEmpty()) for (String s : saved.split(",", -1)) m.put(s.startsWith("-") ? s.substring(1) : s, !s.startsWith("-"));
        return new WidgetLayout(m);
    }

    /** 저장할 수 있는 꼴. 빈 글은 '아무것도 켜지 않음' 이다 */
    public static boolean valid(String saved) {
        if (saved == null) return false;
        if (saved.isEmpty()) return true;
        String[] ids = saved.split(",", -1);
        if (ids.length > MAX) return false;
        Set<String> seen = new HashSet<>();
        for (String s : ids) {
            String id = s.startsWith("-") ? s.substring(1) : s;
            if (!id.matches("[a-z0-9][a-z0-9.-]{0,127}/[a-z0-9][a-z0-9-]{0,63}") || !seen.add(id)) return false;
        }
        return true;
    }

    public String save() {
        List<String> out = new ArrayList<>();
        order.forEach((id, on) -> out.add(on ? id : "-" + id));
        return String.join(",", out);
    }

    /** 켜거나 끈 배치. 처음 보는 것은 맨 끝에 선다 */
    public WidgetLayout turn(String id, boolean on) {
        Map<String, Boolean> m = new LinkedHashMap<>(order);
        m.put(id, on);
        return new WidgetLayout(m);
    }

    /** 그 자리에 보일 위젯을 차례대로 */
    public List<Widget> shown(Widget.Slot slot, Collection<Widget> all) {
        List<Widget> out = new ArrayList<>();
        order.forEach((id, on) -> {
            if (on) for (Widget w : all) if (w.id().equals(id) && w.slot() == slot) out.add(w);
        });
        for (Widget w : all) if (w.slot() == slot && !order.containsKey(w.id()) && !w.id().startsWith(BuiltinWidgets.OWNER)) out.add(w);
        return out;
    }
}
