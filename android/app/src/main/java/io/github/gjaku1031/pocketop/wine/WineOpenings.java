package io.github.gjaku1031.pocketop.wine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 윈도우 프로그램을 여는 동안의 '여는 중' 알림을 무엇으로 둘지 정한다 (ADR-0071).
 * 게스트의 {@code opening.py} 가 창이 늦게 뜨는 프로그램마다 파일 {@code <프로세스 번호>} 를 두고(내용은 프로그램의 이름), 창이 뜨거나 끝나면 지운다.
 * 이 클래스는 그 폴더를 읽은 결과를 받아 새로 알릴 것과 거둘 것을 낸다. 파일을 읽고 알림을 띄우는 일은 {@link AndroidWineOpenings} 가 한다.
 */
public final class WineOpenings {
    /** 이름의 최대 길이. 게스트가 준 글이라 알림을 넘치게 두지 않는다 */
    static final int NAME_MAX = 80;
    /** 한 번에 알릴 수의 상한. 넘는 것은 알리지 않는다 */
    static final int MOST = 8;

    /**
     * 알리거나 거둘 하나.
     *
     * @param id   게스트 폴더의 파일 이름(프로세스 번호). 알림을 가르는 열쇠
     * @param name 알림에 둘 프로그램 이름 (다듬은 것, 비지 않음)
     * @param show true 면 띄우고 false 면 거둔다
     */
    public record Change(String id, String name, boolean show) {}

    /** 지금 알리고 있는 것: 파일 이름 → 이름 */
    private final Map<String, String> shown = new LinkedHashMap<>();

    /**
     * 폴더를 다시 읽었다. 알릴 것과 거둘 것을 낸다
     * @param files 파일 이름 → 내용. 숫자가 아닌 이름(쓰는 중인 {@code .<번호>.new} 등)은 버린다
     * @return 바뀐 것. 같으면 빈 목록
     */
    public synchronized List<Change> update(Map<String, String> files) {
        Map<String, String> now = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : files.entrySet()) {
            if (now.size() >= MOST) break;
            if (!e.getKey().matches("[1-9][0-9]{0,9}")) continue;
            now.put(e.getKey(), name(e.getValue()));
        }
        List<Change> out = new ArrayList<>();
        for (String id : new ArrayList<>(shown.keySet())) {
            if (!now.containsKey(id)) {
                out.add(new Change(id, shown.remove(id), false));
            }
        }
        for (Map.Entry<String, String> e : now.entrySet()) {
            if (!e.getValue().equals(shown.get(e.getKey()))) {
                shown.put(e.getKey(), e.getValue());
                out.add(new Change(e.getKey(), e.getValue(), true));
            }
        }
        return out;
    }

    /**
     * 알림에 둘 이름: 첫 줄만, 제어 문자를 빼고, 길면 자른다. 비면 "Wine"
     * @param raw 파일의 내용
     * @return 다듬은 이름
     */
    static String name(String raw) {
        String line = raw == null ? "" : raw.split("\n", 2)[0];
        StringBuilder b = new StringBuilder();
        line.codePoints().filter(c -> !Character.isISOControl(c)).forEach(b::appendCodePoint);
        String s = b.toString().strip();
        if (s.codePointCount(0, s.length()) > NAME_MAX) s = s.substring(0, s.offsetByCodePoints(0, NAME_MAX)) + "…";
        return s.isEmpty() ? "Wine" : s;
    }
}
