package io.github.gjaku1031.pocketop.settings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 폰 덱 타일의 자리 (#27, 결정 58·84): 칸 번호 → 타일 id. 홈과 타일이 정해진 페이지({@link Area})가
 * 같은 규칙을 쓴다 (#129). 칸은 왼쪽 위부터 한 줄에 {@link #COLUMNS} 개씩 센다. 빈칸도 자리라서, 타일 하나가 생기거나 빠져도 나머지는 움직이지 않는다.
 * <ul>
 * <li>지금 없는 타일(아직 없는 마켓, 지운 확장, 새 판이 더한 것을 옛 판이 읽을 때)도 자리를 쥐고 있고 화면에는 빈칸으로 보인다.
 *     돌아오면 그 자리에 다시 선다. 그 칸에 다른 타일을 놓으면 없는 타일의 자리는 놓은 타일이 있던 칸으로 간다.</li>
 * <li>처음 보는 타일은 셋째 줄부터 첫 빈칸에 선다 (확장 규격 3.5).</li>
 * </ul>
 * 저장하는 글({@link Area#key})은 칸 차례로 id 를 쉼표로 이은 것이고 빈칸은 빈 글이다. 값은 바꾸지 않고 새로 만든다.
 * 확장 타일(#40)은 깔 때 {@link #with} 한 것을 저장해야 한다: 저장하지 않으면 앞서 붙은 확장을 지울 때 뒤의 것이 당겨진다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class HomeSlots {
    /** 한 줄의 타일 수 (결정 58). 타일이 있는 페이지는 목록이어도 모두 이 수다 (#129) */
    public static final int COLUMNS = 4;
    /** 타일이 적어도 보이는 줄 수: 끌어다 놓을 빈칸이 늘 있게 */
    public static final int ROWS = 3;
    /** 처음 보는 타일이 설 수 있는 첫 칸 (셋째 줄) */
    private static final int FREE = 2 * COLUMNS;
    /** 읽을 수 있는 칸 수의 한도 (손으로 고친 글 막기) */
    private static final int MAX = 400;

    /** 처음 배치 (결정 58). 저장된 글에 남는 이름이라 id 를 바꾸면 자리가 끊긴다 */
    private static final List<String> FIRST = List.of(
            "phoneterm", "ubuntu", "notices", "settings",
            "deckquit", "market", "", "");
    /** 모니터 타일이 있던 때의 처음 배치 (#134). 그때부터 쓰던 사람의 타일은 움직이지 않고 그 자리는 빈칸이 된다 ({@link DeckSettings#firstValues}) */
    static final String HOME_WITH_MONITOR = "phoneterm,ubuntu,monitor,notices,market,settings,deckquit,,moonlight";

    /** 타일이 정해진 페이지: 자리를 저장하는 설정과 처음 배치. 개수가 바뀌는 목록(마이크·카메라)은 자리를 기억하지 않아 여기에 없다 */
    public enum Area {
        HOME(DeckSettings.HOME_TILES, FIRST),
        DESKTOP(DeckSettings.DESKTOP_PAGE_TILES, List.of("home", "mouse", "keyboard", "audio", "mic", "camera", "desktopquit"));

        public final String key;
        private final List<String> first;

        Area(String key, List<String> first) { this.key = key; this.first = first; }
    }

    private final Area area;
    private final List<String> slots;

    private HomeSlots(Area area, List<String> slots) { this.area = area; this.slots = slots; }

    /** 홈의 자리 */
    public static HomeSlots of(String saved) { return of(Area.HOME, saved); }

    /** 저장된 글의 자리. 비었거나 꼴이 틀리면 처음 배치. 저장한 뒤에 앱에 생긴 타일은 처음 배치의 칸이 비었으면 거기에 선다 */
    public static HomeSlots of(Area area, String saved) {
        if (saved == null || saved.isEmpty() || !valid(saved)) return new HomeSlots(area, area.first);
        List<String> s = new ArrayList<>(Arrays.asList(saved.split(",", -1)));
        // 글에 없는 타일은 그 글을 저장하던 때의 처음 자리에 서야 업데이트로 움직이지 않는다
        List<String> first = area == Area.HOME && s.contains("monitor") ? Arrays.asList(HOME_WITH_MONITOR.split(",", -1)) : area.first;
        for (int i = 0; i < first.size(); i++) {
            String id = first.get(i);
            if (id.isEmpty() || s.contains(id)) continue;
            if (i < s.size() && !s.get(i).isEmpty()) add(s, id);
            else put(s, i, id);
        }
        return new HomeSlots(area, s);
    }

    /** 저장할 수 있는 꼴: 칸이 한도 안이고 id 가 겹치지 않는다 */
    public static boolean valid(String saved) {
        String[] ids = saved.split(",", -1);
        if (ids.length > MAX) return false;
        Set<String> seen = new HashSet<>();
        for (String id : ids) if (!id.matches("[a-z0-9._:/-]{0,128}") || !id.isEmpty() && !seen.add(id)) return false;
        return true;
    }

    public String save() { return String.join(",", slots); }

    /** 이 타일들이 모두 자리를 가진 배치. 이미 자리가 있는 것은 그대로다 */
    public HomeSlots with(Collection<String> ids) {
        List<String> s = new ArrayList<>(slots);
        for (String id : ids) if (!s.contains(id)) add(s, id);
        return new HomeSlots(area, s);
    }

    /** 타일을 그 칸으로 옮긴다. 그 칸에 있던 것과 자리를 맞바꾼다 (나머지가 밀리지 않게) */
    public HomeSlots move(String id, int to) {
        int from = slots.indexOf(id);
        if (from < 0 || to < 0 || to >= MAX) return this;
        List<String> s = new ArrayList<>(slots);
        String there = to < s.size() ? s.get(to) : "";
        put(s, to, id);
        s.set(from, there);
        return new HomeSlots(area, s);
    }

    /** 화면에 보일 칸: 지금 있는 타일의 id, 없으면 빈 글. 줄을 꽉 채우고 적어도 {@link #ROWS} 줄이다. ids 는 모두 자리가 있어야 한다 ({@link #with}) */
    public List<String> cells(Collection<String> ids) {
        List<String> out = new ArrayList<>();
        int last = ROWS * COLUMNS - 1;
        for (int i = 0; i < slots.size(); i++) if (ids.contains(slots.get(i))) last = Math.max(last, i);
        for (int i = 0; i < (last / COLUMNS + 1) * COLUMNS; i++) {
            String id = i < slots.size() ? slots.get(i) : "";
            out.add(ids.contains(id) ? id : "");
        }
        return out;
    }

    private static void add(List<String> s, String id) {
        int i = FREE;
        while (i < s.size() && !s.get(i).isEmpty()) i++;
        put(s, i, id);
    }

    private static void put(List<String> s, int i, String id) {
        while (s.size() <= i) s.add("");
        s.set(i, id);
    }
}
