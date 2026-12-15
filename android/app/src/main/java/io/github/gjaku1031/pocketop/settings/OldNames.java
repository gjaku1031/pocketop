package io.github.gjaku1031.pocketop.settings;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 앱 0.5.4 에서 바꾼 이전 이름의 설정을 지금 이름으로 읽는다 (#201). 쓰던 폰의 설정 파일({@link PrefsRename}),
 * 이름을 바꾸기 전에 만든 Pocketop 백업과 설정 파일을 가져올 때 같은 규칙을 쓴다. 새 이름으로 쓴 것은 그대로 지나간다.
 * 0.6 에서 갈아타기 코드를 걷을 때 함께 지운다. 안드로이드 API 를 쓰지 않는다 (OldNamesTest).
 */
public final class OldNames {
    private OldNames() { }

    /** 설정 파일 이름: 이전의 "deck" 과 "deck-…" */
    private static final String OLD = "deck";

    /** 이전 이름의 설정 파일인가 */
    public static boolean oldStore(String store) { return store.equals(OLD) || store.startsWith(OLD + "-"); }

    /** 설정 파일 이름을 지금 것으로. 이전 이름이 아니면 그대로 */
    public static String store(String store) {
        if (store.equals(OLD)) return "pocketop";
        if (store.startsWith(OLD + "-")) return "pocketop-" + store.substring(OLD.length() + 1);
        return store;
    }

    /** 폰 화면의 모양 설정 (테마가 쓰는 값): 이전 이름 deckColors 등 */
    private static final Pattern PHONE_KEY = Pattern.compile("\\bdeck(Colors|Color|Font|Wallpapers|Wallpaper)\\b");

    /** 설정 키를 지금 것으로. store 는 지금 이름 */
    public static String key(String store, String key) {
        if (!store.equals("pocketop")) return key;
        Matcher m = PHONE_KEY.matcher(key);
        return m.matches() ? "phone" + m.group(1) : key;
    }

    /** 사람이 쓴 글이 든 설정: 이름을 바꾸지 않는다 (명령, 복사한 글, 그림 경로) */
    private static final Set<String> AS_TYPED = Set.of(PocketopSettings.FAVOURITES, PocketopSettings.CLIP_HISTORY, PocketopSettings.TILE_ICONS);

    /**
     * 설정 값을 지금 것으로. store 와 key 는 지금 이름. 홈 배치의 종료 타일, 위젯 자리와 앱 위젯의 id, 테마 기록에 적힌 키가 이전 이름이었다.
     * 문라이트의 박자 맞추기 값 하나도 이전 이름이었다
     */
    public static Object value(String store, String key, Object v) {
        if (store.equals("moonlight") && key.equals("pacing") && OLD.equals(v)) return "pocketop";
        if (!store.equals("pocketop") || AS_TYPED.contains(key)) return v;
        if (v instanceof String s) return text(s);
        if (v instanceof Set<?> set) {
            Set<String> out = new LinkedHashSet<>();
            for (Object o : set) out.add(o instanceof String s ? text(s) : String.valueOf(o));
            return out;
        }
        return v;
    }

    private static final Pattern WIDGET_OWNER = Pattern.compile("(?<![\\w./-])deck/");
    private static final Pattern QUIT_TILE = Pattern.compile("\\bdeckquit\\b");

    /** 설정 글 안의 이전 이름: 종료 타일 deckquit, 위젯 자리 deck-side·deck-top, 앱 위젯 deck/…, 폰 화면 모양 키 deckColors 등 */
    static String text(String s) {
        if (!s.contains(OLD)) return s;
        String out = QUIT_TILE.matcher(s).replaceAll("pocketopquit");
        out = out.replace(OLD + "-side", "phone-side").replace(OLD + "-top", "phone-top");
        out = WIDGET_OWNER.matcher(out).replaceAll("pocketop/");
        return PHONE_KEY.matcher(out).replaceAll("phone$1");
    }

    /** 설정 파일 하나의 값 전부를 지금 이름으로 (store 는 이전 이름이어도 된다). 새 이름의 같은 키가 있으면 뒤에 온 것이 이긴다: 부르는 쪽이 정한다 */
    public static void move(String store, Map<String, ?> from, Map<String, Object> to) {
        String now = store(store);
        for (Map.Entry<String, ?> e : from.entrySet()) {
            String k = key(now, e.getKey());
            to.put(k, value(now, k, e.getValue()));
        }
    }
}
