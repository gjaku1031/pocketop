package io.github.gjaku1031.pocketop.extension;

import static io.github.gjaku1031.pocketop.extension.Manifest.localized;
import static io.github.gjaku1031.pocketop.extension.Manifest.map;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 깔린 확장이 홈에 붙인 타일 하나 (규격 3.5). 화면이 그리고 누름을 가르는 데 드는 것만 있다. 명령(argv)은 담지 않는다: 도는 것은
 * 사람이 허용한 때의 것이어야 하고, 그것은 엔진의 기록에 있다. 설치 폴더의 manifest 는 깔린 뒤에 확장이 고칠 수 있다.
 *
 * @param ext       확장의 id
 * @param from      보일 꼴로 다듬은 확장의 이름
 * @param id        타일의 id (확장 안에서)
 * @param glyph     아이콘 글리프, 그림이면 null
 * @param picture   아이콘 그림의 게스트 경로, 글리프면 null
 * @param sub       부제 (없으면 null)
 * @param press     누르면 할 일
 * @param desktop   데스크탑까지 깔려 있어야 움직인다 (아니면 우분투만)
 * @param phone     확장이 폰에만 있다 ({@link Records.Entry#onPhone}): 우분투가 있어도 명령은 돌지 않는다
 */
public record ExtensionTile(String ext, String from, String id, String glyph, String picture, String label, String sub, ExtensionPress press, boolean desktop, boolean phone) {
    public ExtensionTile(String ext, String from, String id, String glyph, String picture, String label, String sub, ExtensionPress press, boolean desktop) {
        this(ext, from, id, glyph, picture, label, sub, press, desktop, false);
    }

    /** 폰에만 있는 확장의 것으로. 그림은 게스트의 설치 폴더에서 읽으므로 기본 아이콘을 쓴다 */
    ExtensionTile onPhone() { return new ExtensionTile(ext, from, id, glyph, null, label, sub, press, desktop, true); }

    /** 깔린 확장이 홈에 붙일 타일 모두. 앱에 든 기능을 켜는 것은 뺀다: 그 기능의 타일은 앱의 것 하나다. 글은 기기 언어로 옮기므로 언어가 바뀌면 다시 부른다 */
    public static List<ExtensionTile> all(Declared declared) {
        List<ExtensionTile> out = new ArrayList<>();
        for (Declared.Item i : declared.now()) for (ExtensionTile t : of(i.manifest(), i.name(), i.entry().dir())) if (t.press.how() != ExtensionPress.How.BUILTIN) out.add(i.entry().onPhone() ? t.onPhone() : t);
        return List.copyOf(out);
    }

    /** 홈에서의 이름: 자리({@code HomeSlots})에 이것으로 남는다 */
    public String home() { return ext + "/" + id; }

    /** 우분투가 있어야 움직인다 (규격 3.2). 앱에 든 기능은 확장이 바라는 단계가 아니면 우분투 없이도 된다 */
    public boolean ubuntu() { return desktop || press.how() != ExtensionPress.How.BUILTIN; }

    /**
     * @param from 다듬은 확장의 이름
     * @param dir  설치 폴더 (게스트 경로)
     */
    static List<ExtensionTile> of(Manifest m, String from, String dir) {
        String language = Texts.locale().getLanguage();
        List<ExtensionTile> out = new ArrayList<>();
        for (Map<String, Object> t : m.items("tiles")) {
            String id = (String) t.get("id"), icon = (String) t.get("icon");
            boolean picture = icon != null && !icon.startsWith("nf:");
            String sub = t.containsKey("sub") ? UntrustedText.name(localized(t.get("sub"), language), "") : "";
            String label = UntrustedText.name(localized(t.get("label"), language), id);
            out.add(new ExtensionTile(m.id(), from, id, icon == null || picture ? null : glyph(icon), picture ? dir + "/" + icon : null, label, sub.isEmpty() ? null : sub,
                    ExtensionPress.of(m.id(), ExtensionRun.Kind.TILE, id, label, map(t.get("action"))), m.ubuntu().equals("desktop")));
        }
        return List.copyOf(out);
    }

    /** {@code nf:f040} 의 글자. 아이콘 글꼴의 자리(사용자 영역)가 아니면 null: 글자로 그리면 아이콘인 척하는 글이 된다 */
    static String glyph(String icon) {
        int c = Integer.parseInt(icon.substring(3), 16);
        return Character.getType(c) == Character.PRIVATE_USE ? Character.toString(c) : null;
    }

    /** 움직일 수 없는 까닭, 움직이면 null */
    public String resting(boolean hasUbuntu, boolean hasDesktop) {
        if (ubuntu() && !hasUbuntu) return Texts.get(R.string.ext_fit_ubuntu);
        if (ubuntu() && phone) return Texts.get(R.string.home_extension_unmoved);
        return desktop && !hasDesktop ? Texts.get(R.string.ext_fit_desktop) : null;
    }
}
