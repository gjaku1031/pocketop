package io.github.gjaku1031.pocketop.settings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 폰 화면 타일의 자리 (결정 58·84): 칸 번호 → 타일 id. 홈과 타일이 정해진 페이지({@link Area})가
 * 같은 규칙을 쓴다. 칸은 왼쪽 위부터 센다. 한 줄에 몇인지는 폰 화면 오른쪽 칸을 보일 때 {@link #COLUMNS}, 끄면 화면 폭이 정하고({@code ui.TileLayout}),
 * 자리도 따로 기억한다 (폭에 따라 한 줄의 수가 달라 한 배치를 같이 쓸 수 없다). 빈칸도 자리라서, 타일 하나가 생기거나 빠져도 나머지는 움직이지 않는다.
 * <ul>
 * <li>지금 없는 타일(새 판이 더한 것을 옛 판이 읽을 때, 지금 쓸 수 없는 타일)도 자리를 쥐고 있고 화면에는 빈칸으로 보인다.
 *     돌아오면 그 자리에 다시 선다. 그 칸에 다른 타일을 놓으면 없는 타일의 자리는 놓은 타일이 있던 칸으로 간다.</li>
 * <li>아주 없앤 타일({@link #gone}: 마켓과 확장의 타일, ADR-0069, 이전 앱의 모니터·무선 디버깅 타일)은 읽을 때마다 빈칸으로 친다: 그 칸을 돌려준다.
 *     한 번 고쳐 적지 않는다: 옛 백업을 복원해도 같다.</li>
 * <li>처음 보는 타일은 셋째 줄부터 첫 빈칸에 선다. 오른쪽 칸을 껐으면 처음 배치의 타일 수만큼 지난 첫 빈칸이다.
 *     앱의 타일이 쥔 자리(지금 쓸 수 없는 타일)는 내주지 않는다.</li>
 * </ul>
 * 저장하는 글({@link Area#key})은 칸 차례로 id 를 쉼표로 이은 것이고 빈칸은 빈 글이다. 값은 바꾸지 않고 새로 만든다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class HomeSlots {
    /** 오른쪽 칸을 보일 때 한 줄의 타일 수 (결정 58). 타일이 있는 페이지는 목록이어도 모두 이 수다 */
    public static final int COLUMNS = 4;
    /** 타일이 적어도 보이는 줄 수: 끌어다 놓을 빈칸이 늘 있게 */
    public static final int ROWS = 3;
    /** 읽을 수 있는 칸 수의 한도 (손으로 고친 글 막기) */
    private static final int MAX = 400;
    /** 타일 id 의 꼴 (빈 글은 빈칸) */
    static final String ID = "[a-z0-9._:/-]{0,128}";

    /** 처음 배치 (결정 58). 저장된 글에 남는 이름이라 id 를 바꾸면 자리가 끊긴다 */
    private static final List<String> FIRST = List.of(
            "phoneterm", "ubuntu", "notices", "settings",
            "pocketopquit", "", "", "");
    /**
     * 모니터 타일이 있던 때의 처음 배치. 그때부터 쓰던 사람의 타일은 움직이지 않고 그 자리는 빈칸이 된다 ({@link PocketopSettings#firstValues}).
     * 마켓 타일의 칸은 비었다 (ADR-0069). {@code monitor} 는 이 배치를 알아보는 표시로 남는다: 그리지 않는다 ({@link #gone})
     */
    static final String HOME_WITH_MONITOR = "phoneterm,ubuntu,monitor,notices,,settings,pocketopquit,,moonlight";
    /** 아주 없앤 앱의 타일: 마켓 (ADR-0069), 이전 앱의 모니터·무선 디버깅 타일 */
    private static final Set<String> GONE = Set.of("market", "monitor", "wireless");

    /** 타일이 정해진 페이지: 자리를 저장하는 설정과 처음 배치. 개수가 바뀌는 목록(마이크·카메라)은 자리를 기억하지 않아 여기에 없다 */
    public enum Area {
        /** 오른쪽 칸을 보일 때의 홈 */
        HOME(PocketopSettings.HOME_TILES, FIRST, 2 * COLUMNS),
        /** 오른쪽 칸을 보일 때의 데스크탑 페이지 */
        DESKTOP(PocketopSettings.DESKTOP_PAGE_TILES, List.of("home", "mouse", "keyboard", "audio", "mic", "camera", "desktopquit"), 2 * COLUMNS),
        /** 오른쪽 칸을 껐을 때의 홈과 데스크탑 페이지. 저장된 것은 처음 끌 때 생긴다 ({@link #filled}) */
        HOME_WIDE(PocketopSettings.HOME_TILES_WIDE, HOME), DESKTOP_WIDE(PocketopSettings.DESKTOP_PAGE_TILES_WIDE, DESKTOP);

        public final String key;
        private final List<String> first;
        /** 처음 보는 타일이 설 수 있는 첫 칸 */
        private final int free;

        Area(String key, List<String> first, int free) { this.key = key; this.first = first; this.free = free; }

        /** 한 줄에 몇인지 모르므로 빈칸 없이 채우고, 처음 보는 타일은 앱의 타일들 뒤에 세운다 */
        Area(String key, Area side) {
            this.key = key;
            first = side.first.stream().filter(id -> !id.isEmpty()).collect(Collectors.toList());
            free = first.size();
        }

        /**
         * 홈이나 데스크탑 페이지의 지금 쓸 자리.
         *
         * @param side 오른쪽 칸을 보인다
         * @return 같은 페이지의, side 에 맞는 쪽 (HOME↔HOME_WIDE, DESKTOP↔DESKTOP_WIDE)
         */
        public Area when(boolean side) {
            boolean home = this == HOME || this == HOME_WIDE;
            return side ? home ? HOME : DESKTOP : home ? HOME_WIDE : DESKTOP_WIDE;
        }
    }

    private final Area area;
    private final List<String> slots;

    private HomeSlots(Area area, List<String> slots) { this.area = area; this.slots = slots; }

    /**
     * 홈의 자리 ({@link Area#HOME}).
     *
     * @param saved 저장된 글 (null·빈 글이면 처음 배치)
     * @return 읽은 자리
     */
    public static HomeSlots of(String saved) { return of(Area.HOME, saved); }

    /**
     * 저장된 글의 자리. 저장한 뒤에 앱에 생긴 타일은 처음 배치의 칸이 비었으면 거기에, 아니면 첫 빈칸에 선다. 없앤 타일은 빈칸.
     *
     * @param area  어느 페이지인지
     * @param saved 저장된 글 ({@link Area#key} 의 값). null·빈 글이거나 꼴이 틀리면({@link #valid}) 처음 배치
     * @return 읽은 자리
     */
    public static HomeSlots of(Area area, String saved) {
        if (saved == null || saved.isEmpty() || !valid(saved)) return new HomeSlots(area, area.first);
        List<String> s = new ArrayList<>(Arrays.asList(saved.split(",", -1)));
        // 글에 없는 타일은 그 글을 저장하던 때의 처음 자리에 서야 업데이트로 움직이지 않는다
        List<String> first = area == Area.HOME && s.contains("monitor") ? Arrays.asList(HOME_WITH_MONITOR.split(",", -1)) : area.first;
        s.replaceAll(id -> gone(id) ? "" : id);
        for (int i = 0; i < first.size(); i++) {
            String id = first.get(i);
            if (id.isEmpty() || gone(id) || s.contains(id)) continue;
            if (i < s.size() && !s.get(i).isEmpty()) add(s, id, area.free);
            else put(s, i, id);
        }
        return new HomeSlots(area, s);
    }

    /**
     * 이 차례대로 빈칸 없이 채운 배치 (오른쪽 칸을 처음 끌 때).
     *
     * @param area 어느 페이지인지 (보통 *_WIDE)
     * @param ids  칸 차례의 타일 id
     * @return 새 배치
     */
    public static HomeSlots filled(Area area, Collection<String> ids) { return new HomeSlots(area, List.copyOf(ids)); }

    /**
     * 저장할 수 있는 꼴인지 (설정 가져오기·손으로 고친 글 막기).
     *
     * @param saved 저장할 글
     * @return 칸이 400 이하이고, id 가 꼴에 맞으며 겹치지 않으면 true
     */
    public static boolean valid(String saved) {
        String[] ids = saved.split(",", -1);
        if (ids.length > MAX) return false;
        Set<String> seen = new HashSet<>();
        for (String id : ids) if (!id.matches(ID) || !id.isEmpty() && !seen.add(id)) return false;
        return true;
    }

    /**
     * 저장할 글.
     *
     * @return 칸 차례로 id 를 쉼표로 이은 것 (빈칸은 빈 글)
     */
    public String save() { return String.join(",", slots); }

    /**
     * 아주 없앤 타일인가: 저장된 글에 남아 있어도 읽을 때 빈칸으로 친다. 확장의 타일({@code <확장>/<타일>})은 모두다.
     * 즐겨찾기({@code fav:…})와 앱의 지금 타일은 아니다.
     *
     * @param id 타일 id
     * @return 없앤 타일이면 true
     */
    public static boolean gone(String id) { return GONE.contains(id) || id.indexOf('/') >= 0; }

    /**
     * 이 타일들이 모두 자리를 가진 배치. 이미 자리가 있는 것은 그대로, 없는 것은 처음 보는 타일의 첫 빈칸에.
     *
     * @param ids 지금 보일 타일 id
     * @return 새 배치 (이것은 그대로)
     */
    public HomeSlots with(Collection<String> ids) {
        List<String> s = new ArrayList<>(slots);
        for (String id : ids) if (!s.contains(id)) add(s, id, area.free);
        return new HomeSlots(area, s);
    }

    /**
     * 타일을 그 칸으로 옮긴다. 그 칸에 있던 것과 자리를 맞바꾼다 (나머지가 밀리지 않게).
     *
     * @param id 옮길 타일
     * @param to 갈 칸 번호 (0 부터, 끝보다 뒤면 늘린다)
     * @return 새 배치. id 가 자리에 없거나 to 가 범위 밖이면 이것 그대로
     */
    public HomeSlots move(String id, int to) {
        int from = slots.indexOf(id);
        if (from < 0 || to < 0 || to >= MAX) return this;
        List<String> s = new ArrayList<>(slots);
        String there = to < s.size() ? s.get(to) : "";
        put(s, to, id);
        s.set(from, there);
        return new HomeSlots(area, s);
    }

    /**
     * 아주 지운 타일의 자리를 빈칸으로. 나머지는 움직이지 않는다.
     *
     * @param id 지운 타일 (즐겨찾기 등)
     * @return 새 배치
     */
    public HomeSlots without(String id) {
        List<String> s = new ArrayList<>(slots);
        s.replaceAll(x -> x.equals(id) ? "" : x);
        return new HomeSlots(area, s);
    }

    /**
     * 화면에 보일 칸. 마지막 타일까지다: 그 뒤의 빈칸은 한 줄에 몇인지 아는 {@code ui.TileGrid} 가 채운다.
     *
     * @param ids 지금 있는 타일 id. 모두 자리가 있어야 한다 ({@link #with})
     * @return 칸마다 지금 있는 타일의 id, 없으면 빈 글
     */
    public List<String> cells(Collection<String> ids) {
        List<String> out = new ArrayList<>();
        for (String id : slots) out.add(ids.contains(id) ? id : "");
        while (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) out.remove(out.size() - 1);
        return out;
    }

    /** free 칸부터 첫 빈칸에 */
    private static void add(List<String> s, String id, int free) {
        int i = free;
        while (i < s.size() && !s.get(i).isEmpty()) i++;
        put(s, i, id);
    }

    private static void put(List<String> s, int i, String id) {
        while (s.size() <= i) s.add("");
        s.set(i, id);
    }
}
