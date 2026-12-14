package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 앱에 든 기능(규격 3.5 의 {@code builtin})이 켜졌는지 정하는 한 곳 (ADR-0054). 타일, 마켓, 모니터 앱, 명령이 모두 여기에 묻는다.
 * <p>
 * 기능은 그것을 가리키는 확장이 하나라도 깔려 있으면 켜진다. 앱에 실려 나오는 확장({@link Feature} 마다 하나)은 우분투 없이도 깔려야 해서
 * 그 '깔림' 을 게스트의 엔진이 아니라 앱의 설정이 쥔다. 게스트에 무엇을 까는 길은 {@link Extensions} 하나다: 여기는 스위치뿐이다.
 * 안드로이드 화면을 쓰지 않는다 (단위 시험).
 */
public final class AppFeatures {
    public enum Feature {
        /** PC 화면을 모니터로 ({@code moonlight} 패키지) */
        GAME_STREAMING("game-streaming", "\uf11b", R.string.feature_streaming, R.string.feature_streaming_summary, R.string.feature_streaming_about, R.string.feature_streaming_needs, R.string.feature_streaming_data),
        /** 모니터의 검색창 ({@code search} 패키지, ADR-0061). 이것만 켜는 실린 확장은 없다: 런처 확장이 깔려 있는 동안 켜진다 */
        SEARCH_BOX("search-box", "\uf002", R.string.feature_search, R.string.feature_search_summary, R.string.feature_search_about, R.string.feature_search_needs, R.string.feature_search_data);

        /** manifest 의 {@code builtin} 에 적는 이름. 앱에 실려 나오는 확장의 id 도 이것이다 */
        public final String id;
        /** 앱의 아이콘 글꼴의 글자 */
        final String icon;
        @StringRes private final int title, summary, about, needs, data;

        Feature(String id, String icon, @StringRes int title, @StringRes int summary, @StringRes int about, @StringRes int needs, @StringRes int data) { this.id = id; this.icon = icon; this.title = title; this.summary = summary; this.about = about; this.needs = needs; this.data = data; }

        /** 앱에 이것만의 확장이 실려 나와 마켓에서 깔고 지운다 */
        public boolean carried() { return this == GAME_STREAMING; }

        /** 공식 목록의 확장만 켤 수 있다: 켜져 있는 동안 모니터의 키를 가로채고, 우분투 밖의 화면 위에 그린다 */
        boolean official() { return this == SEARCH_BOX; }

        public String title() { return Texts.get(title); }
        /** 목록의 한 줄 */
        public String summary() { return Texts.get(summary); }
        /** 상세의 설명 */
        public String about() { return Texts.get(about); }
        /** 앱과 폰 말고 필요한 것 */
        public String needs() { return Texts.get(needs); }
        /** '같이 지우기' 가 지우는 것 */
        public String data() { return Texts.get(data); }

        /** 앱에 없는 기능이면 null */
        public static Feature of(String builtin) {
            for (Feature f : values()) if (f.id.equals(builtin)) return f;
            return null;
        }

        /** id 가 앱에 실려 나오는 확장의 것이면 그 기능, 아니면 null */
        public static Feature carried(String id) {
            Feature f = of(id);
            return f != null && f.carried() ? f : null;
        }

        /** 앱에 든 기능의 이름 모두 ({@link Fit.Device#builtins}) */
        static Set<String> ids() { return Stream.of(values()).map(f -> f.id).collect(Collectors.toSet()); }
    }

    /** 폰의 것. {@link #switched} 와 {@link #users} 는 아무 스레드에서, 나머지는 메인 스레드에서 부른다 */
    public interface Port {
        /** 앱에 실려 나오는 확장이 깔려 있다 */
        boolean switched(Feature f);
        /** 저장하고, 바뀐 것을 앱에 알린다. 돌아오면 하던 일은 멈춰 있다 */
        void turn(Feature f, boolean on);
        /** 그 기능을 가리키는 깔린 확장의 이름 (앱에 실려 나오는 것 말고) */
        List<String> users(Feature f);
        /** 그 기능이 폰에 둔 데이터를 지운다 */
        void erase(Feature f);
    }

    /** 게스트에 아무것도 두지 않고 앱이 대신 지킬 약속도 없는 항목. 새 항목이 생기면 여기에 적기 전에는 받지 않는다 */
    private static final Set<String> HARMLESS = Set.of("$schema", "apiVersion", "id", "name", "summary", "description", "icon", "author", "homepage",
            "version", "license", "minAppVersion", "platforms", "needs", "permissions", "tiles", "settings");

    private final Port port;

    public AppFeatures(Port port) { this.port = port; }

    /** 기능이 켜져 있다. 아무 스레드에서 */
    public boolean on(Feature f) { return port.switched(f) || !port.users(f).isEmpty(); }

    /** 앱에 실려 나오는 확장이 깔려 있다. 깔려 있지 않아도 다른 확장이 쓰면 기능은 켜져 있다 ({@link #on}) */
    public boolean installed(Feature f) { return port.switched(f); }

    /** 이 기능을 쓰고 있어 {@link #remove} 를 막는 확장의 이름 */
    public List<String> users(Feature f) { return port.users(f); }

    /** 앱에 실려 나오는 확장을 깐다. 메인 스레드 */
    public void install(Feature f) {
        if (port.switched(f)) return;
        Log.i(Extensions.TAG, "앱 기능 켬: " + f.id);
        port.turn(f, true);
    }

    /**
     * 앱에 실려 나오는 확장을 지운다. 다른 확장이 쓰는 동안에는 지우지 않는다 (의존과 같은 규칙). 메인 스레드
     *
     * @param data 그 기능이 폰에 둔 데이터(PC 목록, 페어링 키)도 지운다. 이미 꺼져 있어도 지운다
     * @return 막은 확장의 이름. 비었으면 지웠다
     */
    public List<String> remove(Feature f, boolean data) {
        List<String> users = port.users(f);
        if (!users.isEmpty()) return users;
        if (port.switched(f)) {
            Log.i(Extensions.TAG, "앱 기능 끔: " + f.id);
            port.turn(f, false);
        }
        if (data) port.erase(f);
        return List.of();
    }

    /** 그 기능을 쓰던 다른 확장을 '같이 지우기' 로 모두 지웠다 ({@link Extensions#remove}). 앱에 실려 나오는 확장이 깔려 있으면 남긴다. 메인 스레드 */
    void usersErased(Feature f) { if (!port.switched(f)) port.erase(f); }

    /**
     * 깔린 확장 가운데 그 기능을 가리키는 것의 이름 ({@link Port#users}). 조건이 사라져 쉬는 확장도 깔려 있는 것이다
     *
     * @param debug debug 종류의 앱이다 ({@link #opens})
     */
    public static List<String> users(Declared declared, Feature f, boolean debug) {
        // 설치 폴더의 manifest 와 게스트의 기록은 깔린 뒤에 확장이 고칠 수 있다: 공식 확장만 켜는 기능은 폰의 장부와 남겨 둔 묶음까지 맞아야 한다 (MCP 와 같은 판단)
        return declared.now().stream().filter(i -> Fit.builtins(i.manifest()).contains(f.id) && (!f.official() || i.allowed().contains(f.id) && opens(i.entry().origin(), debug))).map(Declared.Item::name).collect(Collectors.toList());
    }

    /** 그 manifest 가 청하는, 공식 확장만 켜는 기능 */
    static Set<String> official(Manifest m) { return Fit.builtins(m).stream().filter(b -> Feature.of(b) != null && Feature.of(b).official()).collect(Collectors.toSet()); }

    /**
     * 여기서 온 확장이 {@link Feature#official} 인 기능을 켜나: 공식 목록의 것이거나, debug 종류의 앱에 파일로 깐 것.
     * 정식판도 개발자 옵션을 켜면 아무 파일이나 깔 수 있다 (#171). 그 파일이 모니터의 키를 가로채게 두지 않고, 만드는 사람은 debug 종류에서 본다
     *
     * @param origin 장부나 기록의 출처 ({@link Origin#text}). 모르면 null
     */
    static boolean opens(String origin, boolean debug) { return Origin.OFFICIAL_TEXT.equals(origin) || debug && Origin.FILE.text().equals(origin); }

    /**
     * 이 묶음이 앱에 실려 나오는 확장이면 그 기능. 공식 목록의 것이고, id 가 기능의 이름이고, 그 기능을 켜는 것 말고는 하는 일이 없을 때만이다.
     * 나머지는 null: {@link Extensions} 로 간다. 게스트에서 도는 것이 하나라도 있으면 스위치로 켜지지 않는다
     */
    static Feature carried(Manifest m, Origin from) {
        Feature f = from.kind() == Origin.Kind.OFFICIAL ? Feature.carried(m.id()) : null;
        if (f == null || !m.ubuntu().equals("none")) return null;
        for (Map.Entry<String, Object> e : m.json().entrySet()) if (!HARMLESS.contains(e.getKey()) && !empty(e.getValue())) return null;
        for (Object p : m.permissions().values()) if (!(p instanceof Boolean) && !empty(p)) return null;   // apt, scriptPackages, files
        for (Map<String, Object> t : m.items("tiles")) if (!Manifest.map(t.get("action")).equals(Map.of("builtin", f.id))) return null;
        for (Map<String, Object> s : m.items("settings")) if (!f.id.equals(s.get("builtin"))) return null;
        return f;
    }

    private static boolean empty(Object o) { return o instanceof Collection<?> c && c.isEmpty() || o instanceof Map<?, ?> m && m.isEmpty(); }
}
