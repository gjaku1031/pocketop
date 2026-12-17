package io.github.gjaku1031.pocketop.widget;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 위젯 배치: 어느 위젯을 켜고 어떤 차례로 보이는가. 자리({@link Widget.Slot})는 위젯이 정하므로 여기에 없다.
 * <ul>
 * <li>배치에 없는 확장의 위젯은 켜진 채 맨 끝에 붙는다 (규격 3.6). 배치에 없는 앱의 위젯은 꺼진 것이다: 업데이트가 새 위젯을 멋대로 켜지 않는다.
 *     오른쪽 칸을 끈 대신 나오는 것({@link BuiltinWidgets#WITHOUT_SIDE})과 데스크탑의 것({@link BuiltinWidgets#BAR}, {@link BuiltinWidgets#DESK})은 켜진 것이다.</li>
 * <li>데스크탑 막대에서는 앱의 칩이 바깥쪽에 선다: 새 확장의 칩은 앞쪽에서는 연결 칩 뒤, 뒤쪽에서는 앱의 칩들 앞에 붙는다.</li>
 * <li>지금 없는 위젯(지운 확장)도 배치에 남는다. 다시 깔면 그 차례로 돌아온다. 홈 타일의 자리와 같은 규칙이다.</li>
 * </ul>
 * 저장하는 글은 차례대로 id 를 쉼표로 이은 것이고 꺼진 것은 앞에 {@code -} 가 붙는다. 값은 바꾸지 않고 새로 만든다.
 */
public final class WidgetLayout {
    /**
     * 앱에서 뺀 위젯. 저장된 배치·테마·위젯 묶음의 기록에 남아 있어도 읽을 때 버린다: 다시 쓸 때 글에서도 빠진다.
     * 오른쪽 칸과 바탕의 패널 목록은 0.5.4 에, 막대의 연결·머신 칩은 0.5.5 에 뺐다 (#187)
     */
    // 아래 FIRST 보다 먼저 있어야 한다: of 가 쓴다
    static final java.util.Set<String> RETIRED = java.util.Set.of("pocketop/panes", "pocketop/desk-panes", "pocketop/bar-usage",
            "pocketop/bar-connect", "pocketop/bar-machine");

    /** 처음 설치 (결정 23) */
    public static final WidgetLayout FIRST = of("pocketop/clock,pocketop/battery");
    /** 위젯이 생기기 전부터 쓰던 사람: 그때의 오른쪽 칸 그대로 */
    public static final WidgetLayout BEFORE_WIDGETS = of("pocketop/clock,pocketop/battery,pocketop/usage,pocketop/usage-detail");

    /** 읽을 수 있는 수의 한도 (손으로 고친 글 막기) */
    private static final int MAX = 400;

    /** 차례대로 id → 켜짐 */
    private final Map<String, Boolean> order;

    private WidgetLayout(Map<String, Boolean> order) { this.order = order; }

    /** 저장된 글. 꼴이 틀리면 처음 설치의 배치. 앱에서 뺀 위젯({@link #RETIRED})은 버린다 */
    public static WidgetLayout of(String saved) {
        if (!valid(saved)) return FIRST;
        Map<String, Boolean> m = new LinkedHashMap<>();
        if (!saved.isEmpty()) for (String s : saved.split(",", -1)) m.put(s.startsWith("-") ? s.substring(1) : s, !s.startsWith("-"));
        m.keySet().removeAll(RETIRED);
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

    /**
     * 그 자리마다 적은 위젯만 적은 차례로 켠 배치 (테마, 규격 3.7). 지금 없거나 그 자리의 것이 아닌 위젯은 건너뛴다. 적지 않은 자리는 그대로다.
     * 막대에서 테마가 적지 않은 앱의 칩은 끄지 않고 바깥쪽에 남긴다: 확장의 칩만 고른 테마가 시계를 없애지 않게
     *
     * @param places 자리 → 위젯의 id
     */
    public WidgetLayout only(Map<Widget.Slot, List<String>> places, Collection<Widget> all) {
        Map<String, Boolean> m = new LinkedHashMap<>(order);
        for (Widget w : all) if (places.containsKey(w.slot())) m.remove(w.id());
        places.forEach((slot, ids) -> {
            List<Item> chips = items(slot, all);
            chips.removeIf(i -> !BuiltinWidgets.BAR.contains(i.widget) || ids.contains(i.widget.id()));
            if (slot == Widget.Slot.BAR_START) for (Item i : chips) m.put(i.widget.id(), i.on);
            for (String id : ids) for (Widget w : all) if (w.id().equals(id) && w.slot() == slot) m.put(id, true);
            if (slot != Widget.Slot.BAR_START) for (Item i : chips) m.put(i.widget.id(), i.on);
        });
        for (Widget w : all) if (places.containsKey(w.slot())) m.putIfAbsent(w.id(), false);
        return new WidgetLayout(m);
    }

    /** before 에서 하나도 바꾸지 않고 그 뒤에 더하기만 한 배치인가 */
    public boolean extendsFrom(WidgetLayout before) {
        // 막대의 새 칩은 중간에 끼어든다 (with): 앞의 것이 차례대로 다 있으면 된다
        Iterator<Map.Entry<String, Boolean>> first = before.order.entrySet().iterator();
        Map.Entry<String, Boolean> want = first.hasNext() ? first.next() : null;
        for (Map.Entry<String, Boolean> e : order.entrySet()) if (e.equals(want)) want = first.hasNext() ? first.next() : null;
        return want == null;
    }

    /** 그 자리의 것만, 배치에 없던 위젯까지 적은 배치 */
    public WidgetLayout part(Widget.Slot slot, Collection<Widget> all) {
        Map<String, Boolean> m = new LinkedHashMap<>();
        for (Item i : items(slot, all)) m.put(i.widget.id(), i.on);
        return new WidgetLayout(m);
    }

    /** 그 자리의 ids 를 켜서 적은 차례로 맨 앞에 세운 배치 (위젯 묶음, 규격 3.6). 지금 없거나 그 자리의 것이 아닌 것은 건너뛰고, 적지 않은 위젯은 그대로 그 뒤에 선다 */
    public WidgetLayout front(Widget.Slot slot, List<String> ids, Collection<Widget> all) {
        List<String> was = new ArrayList<>(part(slot, all).order.keySet()), now = new ArrayList<>(ids);
        now.retainAll(was);
        Map<String, Boolean> m = with(all).order;
        for (String id : now) m.put(id, true);
        for (String id : was) if (!now.contains(id)) now.add(id);
        return new WidgetLayout(placed(m, was, now));
    }

    /**
     * was 를 set 으로 바꾼 일을 무른 배치. 그 뒤에 바뀐 것은 지킨다: 켬·끔은 set 그대로인 위젯만, 차례는 set 의 위젯끼리 하나도 옮기지 않았을 때만 되돌린다.
     * 그 사이에 생긴 위젯은 제 차례를 지킨다
     *
     * @param was  바꾸기 전의 {@link #part}
     * @param set  바꾼 뒤의 {@link #part}. was 와 같은 위젯들이다
     * @param hold 끄지 않을 위젯
     */
    public WidgetLayout undo(WidgetLayout was, WidgetLayout set, Collection<String> hold) {
        Map<String, Boolean> m = new LinkedHashMap<>(order);
        set.order.forEach((id, on) -> {
            Boolean before = was.order.get(id);
            if (before != null && !before.equals(on) && on.equals(m.get(id)) && !hold.contains(id)) m.put(id, before);
        });
        List<String> now = new ArrayList<>(m.keySet()), put = new ArrayList<>(set.order.keySet());
        now.retainAll(put);
        return new WidgetLayout(now.equals(put) ? placed(m, put, new ArrayList<>(was.order.keySet())) : m);
    }

    /** from 의 위젯들이 서 있던 자리에 같은 위젯들을 to 의 차례로 세운다. 나머지는 움직이지 않는다 */
    private static Map<String, Boolean> placed(Map<String, Boolean> m, List<String> from, List<String> to) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        Iterator<String> next = to.iterator();
        for (String k : m.keySet()) {
            String id = from.contains(k) ? next.next() : k;
            out.put(id, m.get(id));
        }
        return out;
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

    /** 배치 화면의 한 칸 */
    public record Item(Widget widget, boolean on) { }

    /** 배치에 없던 위젯까지 적은 배치. 바꾸기 전에 거친다: 보이던 차례에서 하나만 바뀌게 */
    public WidgetLayout with(Collection<Widget> all) {
        Map<String, Boolean> m = new LinkedHashMap<>(order);
        for (Widget w : all) {
            if (m.containsKey(w.id())) continue;
            String next = next(m, w, all);
            Map<String, Boolean> after = new LinkedHashMap<>();
            if (next != null) {
                boolean past = false;
                for (Map.Entry<String, Boolean> e : List.copyOf(m.entrySet())) {
                    past |= e.getKey().equals(next);
                    if (past) { after.put(e.getKey(), e.getValue()); m.remove(e.getKey()); }
                }
            }
            m.put(w.id(), !w.id().startsWith(BuiltinWidgets.OWNER) || BuiltinWidgets.onAtFirst(w));
            m.putAll(after);
        }
        return new WidgetLayout(m);
    }

    /** 배치에 없던 w 가 바로 앞에 설 위젯의 id. 맨 끝에 붙으면 null */
    private static String next(Map<String, Boolean> m, Widget w, Collection<Widget> all) {
        boolean own = BuiltinWidgets.BAR.contains(w);
        if (w.slot() != (own ? Widget.Slot.BAR_START : Widget.Slot.BAR_END)) return null;
        for (String id : m.keySet())
            for (Widget o : all) if (o.id().equals(id) && o.slot() == w.slot() && BuiltinWidgets.BAR.contains(o) != own) return id;
        return null;
    }

    /** 데스크탑 막대에 보일 것을 앞쪽부터 차례대로 */
    public List<Widget> bar(Collection<Widget> all) {
        List<Widget> out = shown(Widget.Slot.BAR_START, all);
        out.addAll(shown(Widget.Slot.BAR_END, all));
        return out;
    }

    /** 그 자리의 위젯을 꺼진 것까지 차례대로 */
    public List<Item> items(Widget.Slot slot, Collection<Widget> all) {
        List<Item> out = new ArrayList<>();
        with(all).order.forEach((id, on) -> {
            for (Widget w : all) if (w.id().equals(id) && w.slot() == slot) out.add(new Item(w, on));
        });
        return out;
    }

    /** 그 자리에 보일 위젯을 차례대로 */
    public List<Widget> shown(Widget.Slot slot, Collection<Widget> all) {
        List<Widget> out = new ArrayList<>();
        for (Item i : items(slot, all)) if (i.on) out.add(i.widget);
        return out;
    }

    /**
     * 같은 자리의 앞이나 뒤의 위젯과 차례를 바꾼 배치. 다른 자리의 것과 지금 없는 위젯은 제 차례를 지킨다. 끝이면 그대로
     *
     * @param dir -1 앞으로, 1 뒤로
     */
    public WidgetLayout move(String id, int dir, Collection<Widget> all) {
        Widget.Slot slot = null;
        for (Widget w : all) if (w.id().equals(id)) slot = w.slot();
        if (slot == null) return this;
        List<String> there = new ArrayList<>();
        for (Item i : items(slot, all)) there.add(i.widget.id());
        int to = there.indexOf(id) + dir;
        if (to < 0 || to >= there.size()) return this;
        String other = there.get(to);
        Map<String, Boolean> before = with(all).order, m = new LinkedHashMap<>();
        for (String k : before.keySet()) {
            String now = k.equals(id) ? other : k.equals(other) ? id : k;
            m.put(now, before.get(now));
        }
        return new WidgetLayout(m);
    }
}
