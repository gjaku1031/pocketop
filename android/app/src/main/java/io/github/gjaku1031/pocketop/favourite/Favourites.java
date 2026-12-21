package io.github.gjaku1031.pocketop.favourite;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 즐겨찾기 타일의 목록과 저장하는 글 ({@code PocketopSettings.FAVOURITES}, ADR-0058). 자리는 여기에 없다: 다른 타일과 같이 {@code settings.HomeSlots} 가 쥔다.
 * 값은 바꾸지 않고 새로 만든다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class Favourites {
    /** 홈의 칸 수보다 넉넉하게. 손으로 고친 글과 남의 백업을 막는 값이다 */
    static final int MAX = 100;

    private final List<Favourite> all;

    private Favourites(List<Favourite> all) { this.all = List.copyOf(all); }

    /**
     * 저장된 글의 목록. 읽을 수 없는 것은 빈 목록
     *
     * @param saved 설정에 저장된 JSON 글 (null·빈 글이면 빈 목록)
     * @return 목록
     */
    public static Favourites of(String saved) {
        List<Favourite> read = read(saved);
        return new Favourites(read == null ? List.of() : read);
    }

    /**
     * 저장할 수 있는 글: 모두 읽히고 번호가 겹치지 않는다
     *
     * @param saved 저장하려는 JSON 글 (가져온 백업 포함)
     * @return 저장할 수 있으면 참
     */
    public static boolean valid(String saved) { return read(saved) != null; }

    private static List<Favourite> read(String saved) {
        if (saved == null || saved.isEmpty()) return List.of();
        List<Favourite> out = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        try {
            JSONArray a = new JSONArray(saved);
            if (a.length() > MAX) return null;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Favourite.Kind kind = Favourite.Kind.of(o.getString("kind"));
                if (kind == null) return null;
                Favourite f = new Favourite(o.getInt("no"), kind, o.getString("name"), o.getString("value"), o.optString("icon", ""), o.optString("picture", ""));
                if (!f.valid() || !seen.add(f.no())) return null;
                out.add(f);
            }
        } catch (JSONException e) {
            return null;
        }
        return out;
    }

    /**
     * 설정에 저장할 JSON 글로 바꾼다.
     *
     * @return JSON 배열 글
     */
    public String save() {
        JSONArray a = new JSONArray();
        try {
            for (Favourite f : all) {
                JSONObject o = new JSONObject().put("no", f.no()).put("kind", f.kind().word).put("name", f.name()).put("value", f.value());
                if (!f.icon().isEmpty()) o.put("icon", f.icon());
                if (!f.picture().isEmpty()) o.put("picture", f.picture());
                a.put(o);
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);   // 글과 정수뿐이라 오지 않는다
        }
        return a.toString();
    }

    /**
     * 모든 타일.
     *
     * @return 바꿀 수 없는 목록
     */
    public List<Favourite> all() { return all; }

    /**
     * 더 만들 수 없는지.
     *
     * @return {@value #MAX} 개가 찼으면 참
     */
    public boolean full() { return all.size() >= MAX; }

    /**
     * 그 타일. 그새 지워졌으면 null
     *
     * @param id 타일 id
     * @return 그 타일 또는 null
     */
    public Favourite find(String id) {
        for (Favourite f : all) if (f.id().equals(id)) return f;
        return null;
    }

    /**
     * 새 타일에 줄 번호
     *
     * @return 지금 가장 큰 번호 + 1 (비었으면 1)
     */
    public int next() { return all.stream().mapToInt(Favourite::no).max().orElse(0) + 1; }

    /**
     * 타일 하나를 더한 목록을 만든다.
     *
     * @param f 더할 타일 (번호는 {@link #next} 로 받은 것)
     * @return 새 목록
     */
    public Favourites with(Favourite f) {
        List<Favourite> s = new ArrayList<>(all);
        s.add(f);
        return new Favourites(s);
    }

    /**
     * 이름·값·아이콘을 바꾼 것으로 갈아 끼운다. 그새 지워졌으면 그대로
     *
     * @param f 바꾼 타일 (같은 번호의 것을 갈아 끼운다)
     * @return 새 목록
     */
    public Favourites replaced(Favourite f) {
        List<Favourite> s = new ArrayList<>(all);
        s.replaceAll(x -> x.no() == f.no() ? f : x);
        return new Favourites(s);
    }

    /**
     * 타일 하나를 뺀 목록을 만든다.
     *
     * @param id 뺄 타일 id (없으면 그대로)
     * @return 새 목록
     */
    public Favourites without(String id) {
        List<Favourite> s = new ArrayList<>(all);
        s.removeIf(f -> f.id().equals(id));
        return new Favourites(s);
    }
}
