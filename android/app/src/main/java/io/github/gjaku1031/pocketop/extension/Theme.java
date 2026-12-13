package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.DeckColors;
import io.github.gjaku1031.pocketop.widget.Widget;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 깔린 확장이 선언한 테마 하나 (규격 3.7). 폰 덱에서 적지 않은 것은 null 이거나 비어 있다.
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

    /** 폰 덱도 바꾼다 */
    public boolean deck() { return !colors.isEmpty() || font != null || wallpaper != null || !widgets.isEmpty(); }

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
            Map<String, Object> deck = Manifest.map(t.get("deck"));
            Map<String, Integer> colors = new LinkedHashMap<>();
            Manifest.map(deck.get("colors")).forEach((name, hex) -> colors.put(name, DeckColors.parse((String) hex)));
            Map<String, Object> places = Manifest.map(deck.get("widgets"));
            Map<Widget.Slot, List<String>> widgets = new LinkedHashMap<>();
            if (places.containsKey("deck-side")) widgets.put(Widget.Slot.DECK_SIDE, Manifest.strings(places, "deck-side"));
            if (places.containsKey("deck-top")) widgets.put(Widget.Slot.DECK_TOP, Manifest.strings(places, "deck-top"));
            String id = (String) t.get("id"), picture = (String) deck.get("wallpaper");
            out.add(new Theme(m.id(), id, m.version(), UntrustedText.name(Manifest.localized(t.get("name"), language), id), colors, (String) deck.get("font"),
                    picture == null ? null : new File(folder, picture), widgets, t.containsKey("desktop")));
        }
        return out;
    }
}
