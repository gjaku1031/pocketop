package io.github.gjaku1031.pocketop.extension;

import static io.github.gjaku1031.pocketop.extension.Manifest.map;
import static io.github.gjaku1031.pocketop.extension.Manifest.strings;

import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.widget.Widget;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** 확장이 선언한 위젯을 위젯 엔진의 꼴로 (규격 3.6). 글은 기기 언어로 옮기므로 언어가 바뀌면 다시 부른다 */
public final class DeclaredWidgets {
    private static final Map<String, Widget.Slot> SLOTS = Map.of("phone-side", Widget.Slot.PHONE_SIDE, "phone-top", Widget.Slot.PHONE_TOP,
            "desktop-bar-start", Widget.Slot.BAR_START, "desktop-bar-end", Widget.Slot.BAR_END, "desktop", Widget.Slot.DESKTOP);
    /** every 를 적지 않았을 때 (초) */
    private static final long EVERY = 30;
    /** 앱에 없는 원천의 이름: 쉬는 확장의 위젯과 우분투 없이 깔린 확장의 명령 위젯은 명령을 돌리지 않고 "—" 로 남는다 */
    private static final Widget.Source RESTS = new Widget.Builtin("");

    /** 확장의 명령에만 있는 변수: 설치 폴더 (게스트 경로) */
    public static final String FOLDER = "POCKETOP_EXT_DIR";

    private DeclaredWidgets() { }

    /** 앱이 아는 자리의 것만 */
    public static List<Widget> of(Declared declared) { return of(declared.now()); }

    static List<Widget> of(List<Declared.Item> items) {
        List<Widget> out = new ArrayList<>();
        for (Declared.Item i : items) for (Map<String, Object> w : i.manifest().items("widgets")) {
            Widget.Slot slot = SLOTS.get((String) w.get("slot"));
            if (slot == null) continue;
            String id = (String) w.get("id");
            String label = w.containsKey("label") ? UntrustedText.name(Manifest.localized(w.get("label"), Texts.locale().getLanguage()), id) : null;
            out.add(new Widget(i.id() + "/" + id, slot, Widget.Shape.valueOf(((String) w.get("shape")).toUpperCase(Locale.ROOT)), label, i.rests() ? RESTS : source(i.entry(), w)));
        }
        return out;
    }

    /** 위젯 묶음 (규격 3.6 의 {@code widgetLayout}): 자리 → 켤 위젯의 id, 차례대로. 선언하지 않았으면 비었다 */
    static Map<Widget.Slot, List<String>> layout(Manifest m) {
        Map<String, Object> places = map(m.json().get("widgetLayout"));
        Map<Widget.Slot, List<String>> out = new TreeMap<>();
        for (String slot : places.keySet()) if (SLOTS.containsKey(slot)) out.put(SLOTS.get(slot), strings(places, slot));
        return out;
    }

    /** 확장의 id → 보일 이름 */
    public static Map<String, String> names(Declared declared) {
        Map<String, String> out = new TreeMap<>();
        for (Declared.Item i : declared.now()) out.put(i.id(), i.name());
        return out;
    }

    private static Widget.Source source(Records.Entry e, Map<String, Object> w) {
        Map<String, Object> source = map(w.get("source"));
        if (source.containsKey("builtin")) return new Widget.Builtin((String) source.get("builtin"));
        if (e.onPhone()) return RESTS;   // 명령은 우분투에서 돈다
        return new Widget.Command(strings(source, "cmd"), ((Long) w.getOrDefault("every", EVERY)).intValue(), env(e));
    }

    /**
     * 규격 4.2 의 환경 가운데 확장마다 다른 것. 서비스와 타일의 명령은 엔진이 이 환경을 만들어 띄우지만 (ADR-0046 결정 9),
     * 위젯은 5초마다 돌고 2초 안에 끝나야 해서 파이썬이 뜨는 시간(폰에서 1초쯤)을 쓸 수 없다. 값은 ext_engine.py 의 env() 와 같아야 한다
     */
    static Map<String, String> env(Records.Entry e) {
        String home = "/home/ubuntu";
        return Map.of("POCKETOP_EXT_ID", e.id(), "POCKETOP_EXT_VERSION", e.version(), FOLDER, e.dir(),
                "POCKETOP_EXT_CONFIG", home + "/.config/pocketop/ext/" + e.id(), "POCKETOP_EXT_STATE", home + "/.local/state/pocketop/ext/" + e.id(),
                "POCKETOP_API", String.valueOf(ManifestReader.API), "PATH", e.dir() + "/bin:/opt/pocketop/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
    }
}
