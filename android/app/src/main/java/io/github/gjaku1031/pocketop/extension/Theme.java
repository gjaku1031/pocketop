package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.PocketopColors;
import io.github.gjaku1031.pocketop.widget.Widget;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 깔린 확장이 선언한 테마 하나 (규격 3.7). 폰 화면에서 적지 않은 것은 null 이거나 비어 있다.
 *
 * @param ext       확장의 id
 * @param label     보일 이름
 * @param colors    규격의 색 이름 → 색
 * @param wallpaper 묶음의 그림 파일
 * @param widgets   자리 → 보일 위젯의 id, 차례대로. 깔려 있지 않은 것도 든다
 * @param desktop   데스크탑도 바꾼다
 */
public record Theme(String ext, String id, String version, String label, Map<String, Integer> colors, String font, File wallpaper,
                    Map<Widget.Slot, List<String>> widgets, boolean desktop) {
    /** 설정 화면과 기록이 테마를 가리키는 글 */
    public String key() { return ext + "/" + id; }

    /** 폰 화면도 바꾼다 */
    public boolean pocketop() { return !colors.isEmpty() || font != null || wallpaper != null || !widgets.isEmpty(); }

    /** 깔린 확장의 테마 모두 */
    public static List<Theme> of(Declared declared) { return of(declared.now(), declared.guestRoot()); }

    static List<Theme> of(List<Declared.Item> items, File guestRoot) {
        List<Theme> out = new ArrayList<>();
        for (Declared.Item i : items) out.addAll(of(i.manifest(), i.entry().folder(guestRoot)));
        return out;
    }

    /** @param folder 묶음의 파일이 있는 폴더 (폰의 경로) */
    static List<Theme> of(Manifest m, File folder) {
        List<Theme> out = new ArrayList<>();
        String language = Texts.locale().getLanguage();
        for (Map<String, Object> t : m.items("themes")) {
            Map<String, Object> pocketop = Manifest.map(t.get("pocketop"));
            Map<String, Integer> colors = new LinkedHashMap<>();
            Manifest.map(pocketop.get("colors")).forEach((name, hex) -> colors.put(name, PocketopColors.parse((String) hex)));
            Map<String, Object> places = Manifest.map(pocketop.get("widgets"));
            Map<Widget.Slot, List<String>> widgets = new LinkedHashMap<>();
            if (places.containsKey("phone-side")) widgets.put(Widget.Slot.PHONE_SIDE, Manifest.strings(places, "phone-side"));
            if (places.containsKey("phone-top")) widgets.put(Widget.Slot.PHONE_TOP, Manifest.strings(places, "phone-top"));
            String id = (String) t.get("id"), picture = (String) pocketop.get("wallpaper");
            out.add(new Theme(m.id(), id, m.version(), UntrustedText.name(Manifest.localized(t.get("name"), language), id), colors, (String) pocketop.get("font"),
                    picture == null ? null : new File(folder, picture), widgets, t.containsKey("desktop")));
        }
        return out;
    }
}
