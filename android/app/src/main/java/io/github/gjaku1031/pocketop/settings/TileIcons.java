package io.github.gjaku1031.pocketop.settings;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * 폰 홈 타일의 아이콘 이미지 (사용자 12-15): 타일 id → 앱 폴더 {@link #DIR} 안의 그림 파일. 사람이 고른 그림은 그리로 사본을 만들고
 * 원본의 주소는 쥐지 않는다 (고른 앱이 준 권한은 곧 사라진다).
 * 저장하는 글({@link PocketopSettings#TILE_ICONS})은 "id=확장자" 를 쉼표로 이은 것이다. 파일 이름은 id 에서 나온다 ({@link #fileName}).
 * 값은 바꾸지 않고 새로 만든다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class TileIcons {
    /** filesDir 아래의 폴더. 백업에 든다 ({@code backup.BackupEntries}) */
    public static final String DIR = "tile-icons";
    /**
     * 받는 움직이는 그림의 크기 한도. 움직이는 것은 받은 그대로 두므로 이것이 저장되는 크기다.
     * 정지 그림은 줄여 다시 쓰므로 ({@link #stillSide}) 원본 크기를 보지 않는다: 폰 사진은 이보다 크기 쉽다
     */
    public static final int MAX_BYTES = 5 << 20;
    /** 짝 수의 한도 (손으로 고친 글 막기). 홈의 칸 수 한도({@link HomeSlots})보다 적어도 된다: 짝은 사람이 하나씩 만든다 */
    private static final int MAX = 200;
    /** 쓰다 만 사본의 이름 끝. 다 쓰면 이름을 바꾼다: 그새 앱이 죽어도 반쪽짜리 그림을 그리지 않는다 */
    public static final String PART = ".part";

    /** 저장하는 그림의 종류. 확장자로 파일 이름에 남는다 */
    public enum Kind {
        PNG("png"), JPEG("jpg"), GIF("gif"), WEBP("webp");

        public final String ext;
        Kind(String ext) { this.ext = ext; }

        /**
         * 움직일 수 있는 종류인지: 움직이면 받은 그대로 둔다.
         *
         * @return GIF·WebP 면 true
         */
        public boolean mayMove() { return this == GIF || this == WEBP; }

        static Kind of(String ext) {
            for (Kind k : values()) if (k.ext.equals(ext)) return k;
            return null;
        }

        /**
         * 파일 머리로 가른다.
         *
         * @param head 파일의 첫 바이트들 ({@link #HEAD} 바이트면 넉넉하다)
         * @return 종류. 여기 없는 것(HEIF 등)은 null: 안드로이드가 읽을 수 있으면 정지 그림으로 다시 쓴다
         */
        public static Kind sniff(byte[] head) {
            if (starts(head, 0, "GIF8")) return GIF;
            if (starts(head, 0, "RIFF") && starts(head, 8, "WEBP")) return WEBP;
            if (head.length >= 4 && (head[0] & 0xff) == 0x89 && starts(head, 1, "PNG")) return PNG;
            if (head.length >= 3 && (head[0] & 0xff) == 0xff && (head[1] & 0xff) == 0xd8 && (head[2] & 0xff) == 0xff) return JPEG;
            return null;
        }

        private static boolean starts(byte[] head, int at, String text) {
            byte[] t = text.getBytes(StandardCharsets.US_ASCII);
            if (head.length < at + t.length) return false;
            for (int i = 0; i < t.length; i++) if (head[at + i] != t[i]) return false;
            return true;
        }
    }

    /** 가르는 데 읽는 머리의 길이 ({@link Kind#sniff}) */
    public static final int HEAD = 12;

    /**
     * 정지 그림을 줄여 저장할 긴 변 (px). 타일 한 변의 두 배쯤: 손가락으로 끌어 크게 그릴 때(1.12배)와 밀도가 높은 폰에서도 뭉개지지 않고,
     * 폰 사진을 그대로 두지 않는다. 타일 크기를 아직 모르면(0) 흔한 폰의 크기로
     *
     * @param tilePx 타일 한 변 (px, 모르면 0)
     * @return 긴 변 (px, 256~1024)
     */
    public static int stillSide(int tilePx) {
        int side = tilePx > 0 ? tilePx * 2 : 768;
        return Math.max(256, Math.min(1024, side));
    }

    /**
     * 이 크기의 그림을 긴 변이 side 를 넘지 않게 비율대로 줄인 크기.
     *
     * @param w    너비 (px)
     * @param h    높이 (px)
     * @param side 긴 변의 한도 (px)
     * @return {너비, 높이} (각 1 이상). 이미 작으면 그대로
     */
    public static int[] fit(int w, int h, int side) {
        int longest = Math.max(w, h);
        if (longest <= side) return new int[] {w, h};
        return new int[] {Math.max(1, (int) ((long) w * side / longest)), Math.max(1, (int) ((long) h * side / longest))};
    }

    private final Map<String, Kind> pairs;

    private TileIcons(Map<String, Kind> pairs) { this.pairs = pairs; }

    /**
     * 저장된 글을 읽는다. 꼴이 틀린 짝은 버린다.
     *
     * @param saved "id=확장자" 를 쉼표로 이은 글 (null·빈 글이면 빈 것)
     * @return 읽은 짝 (200 개까지)
     */
    public static TileIcons of(String saved) {
        Map<String, Kind> out = new LinkedHashMap<>();
        if (saved == null || saved.isEmpty()) return new TileIcons(out);
        for (String part : saved.split(",", -1)) {
            int eq = part.lastIndexOf('=');
            if (eq <= 0 || out.size() >= MAX) continue;
            String id = part.substring(0, eq);
            Kind k = Kind.of(part.substring(eq + 1));
            if (k != null && id(id)) out.put(id, k);
        }
        return new TileIcons(out);
    }

    /**
     * 저장할 수 있는 꼴인지 (설정 가져오기).
     *
     * @param saved 저장할 글
     * @return 모든 짝이 읽히고 한도 안이면 true (빈 글도 true)
     */
    public static boolean valid(String saved) {
        if (saved.isEmpty()) return true;
        String[] parts = saved.split(",", -1);
        return parts.length <= MAX && of(saved).pairs.size() == parts.length;
    }

    private static boolean id(String id) { return !id.isEmpty() && id.matches(HomeSlots.ID); }

    /**
     * 그 타일의 그림 파일 이름. id 의 ':' 와 '/' 는 파일 이름에 쓰기 나빠 id 에 없는 '=' 와 '+' 로 바꾼다: 서로 다른 id 가 같은 이름이 되지 않는다.
     *
     * @param id 타일 id
     * @param k  그림 종류
     * @return {@link #DIR} 안의 파일 이름 (예: "fav=1.png")
     */
    public static String fileName(String id, Kind k) { return id.replace(':', '=').replace('/', '+') + "." + k.ext; }

    /**
     * 저장할 글.
     *
     * @return "id=확장자" 를 쉼표로 이은 글 (짝이 없으면 빈 글)
     */
    public String save() {
        List<String> out = new ArrayList<>();
        pairs.forEach((id, k) -> out.add(id + "=" + k.ext));
        return String.join(",", out);
    }

    /**
     * 짝이 하나도 없는지.
     *
     * @return 없으면 true
     */
    public boolean isEmpty() { return pairs.isEmpty(); }

    /**
     * 그 타일의 그림 파일 이름.
     *
     * @param id 타일 id
     * @return {@link #DIR} 안의 이름. 짝이 없으면 null
     */
    public String file(String id) {
        Kind k = pairs.get(id);
        return k == null ? null : fileName(id, k);
    }

    /**
     * 그 타일의 그림을 이것으로 바꾼 새 표.
     *
     * @param id 타일 id
     * @param k  그림 종류
     * @return 새 표. id 꼴이 틀리거나 짝 수가 한도면 null
     */
    public TileIcons with(String id, Kind k) {
        if (!id(id) || !pairs.containsKey(id) && pairs.size() >= MAX) return null;
        Map<String, Kind> out = new LinkedHashMap<>(pairs);
        out.put(id, k);
        return new TileIcons(out);
    }

    /**
     * 그 타일의 짝을 뺀 새 표 (파일은 지우지 않는다).
     *
     * @param id 타일 id
     * @return 새 표 (짝이 없었으면 같은 내용)
     */
    public TileIcons without(String id) {
        Map<String, Kind> out = new LinkedHashMap<>(pairs);
        out.remove(id);
        return new TileIcons(out);
    }

    /**
     * 짝이 가리키는 파일 이름 모두.
     *
     * @return 이름 차례로 늘어선 집합
     */
    public Set<String> files() {
        Set<String> out = new TreeSet<>();
        pairs.forEach((id, k) -> out.add(fileName(id, k)));
        return out;
    }

    /**
     * 치운 뒤의 짝과 지울 파일.
     *
     * @param kept   남긴 짝
     * @param delete 지울 파일 이름 ({@link #DIR} 안, 이름 차례)
     */
    public record Tidy(TileIcons kept, List<String> delete) { }

    /**
     * 짝과 폴더를 맞춘다: 파일이 없는 짝과 사라진 타일의 짝은 빼고, 짝이 가리키지 않는 파일(쓰다 만 사본, 옛 백업을 복원해 짝이 없어진 그림)은 지운다.
     * @param present 폴더에 있는 파일 이름
     * @param gone    아주 사라진 타일인가 (지운 즐겨찾기, 없앤 타일 {@link HomeSlots#gone}). 지금 보이지 않을 뿐인 타일은 아니다: 자리처럼 돌아오면 그림도 돌아온다
     * @return 남긴 짝과 지울 파일 (아직 아무것도 지우지 않았다)
     */
    public Tidy tidy(Collection<String> present, Predicate<String> gone) {
        Map<String, Kind> out = new LinkedHashMap<>();
        pairs.forEach((id, k) -> { if (present.contains(fileName(id, k)) && !gone.test(id)) out.put(id, k); });
        TileIcons kept = new TileIcons(out);
        Set<String> keep = kept.files();
        List<String> delete = new ArrayList<>();
        for (String f : new TreeSet<>(present)) if (!keep.contains(f)) delete.add(f);
        return new Tidy(kept, delete);
    }

    @Override public boolean equals(Object o) { return o instanceof TileIcons t && t.pairs.equals(pairs); }
    @Override public int hashCode() { return pairs.hashCode(); }
    @Override public String toString() { return save(); }

    /**
     * 짝의 id 들 (시험과 로그).
     *
     * @return 넣은 차례
     */
    public List<String> ids() { return List.copyOf(pairs.keySet()); }
}
