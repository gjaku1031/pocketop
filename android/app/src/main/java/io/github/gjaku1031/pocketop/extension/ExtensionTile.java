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
 * @param picture   아이콘 그림의 묶음 경로, 글리프면 null
 * @param sub       부제 (없으면 null)
 * @param action    누르면 할 일의 꼴
 * @param builtin   {@link Action#BUILTIN} 의 기능 이름, 아니면 null
 * @param inDesktop {@link Action#MONITOR} 인데 데스크탑이 떠 있으면 대신 돌 명령이 있다
 * @param desktop   데스크탑까지 깔려 있어야 움직인다 (아니면 우분투만)
 */
public record ExtensionTile(String ext, String from, String id, String glyph, String picture, String label, String sub, Action action, String builtin, boolean inDesktop,
                            boolean desktop) {
    public enum Action { /** 화면 없이 도는 게스트 명령 */ GUEST, /** 폰 터미널 */ TERMINAL, /** 모니터를 채우는 프로그램 하나 */ MONITOR, /** 앱에 든 기능 */ BUILTIN }

    /** 홈에서의 이름: 자리({@code HomeSlots})에 이것으로 남는다 */
    public String home() { return ext + "/" + id; }

    /** 우분투가 있어야 움직인다 (규격 3.2). 앱에 든 기능은 확장이 바라는 단계가 아니면 우분투 없이도 된다 */
    public boolean ubuntu() { return desktop || action != Action.BUILTIN; }

    /** @param from 다듬은 확장의 이름 */
    static List<ExtensionTile> of(Manifest m, String from) {
        String language = Texts.locale().getLanguage();
        List<ExtensionTile> out = new ArrayList<>();
        for (Map<String, Object> t : m.items("tiles")) {
            String id = (String) t.get("id"), icon = (String) t.get("icon");
            boolean picture = icon != null && !icon.startsWith("nf:");
            Map<String, Object> action = map(t.get("action")), monitor = map(action.get("monitor"));
            String sub = t.containsKey("sub") ? UntrustedText.name(localized(t.get("sub"), language), "") : "";
            out.add(new ExtensionTile(m.id(), from, id, icon == null || picture ? null : glyph(icon), picture ? icon : null,
                    UntrustedText.name(localized(t.get("label"), language), id), sub.isEmpty() ? null : sub,
                    action.containsKey("guest") ? Action.GUEST : action.containsKey("terminal") ? Action.TERMINAL : action.containsKey("monitor") ? Action.MONITOR : Action.BUILTIN,
                    (String) action.get("builtin"), monitor.containsKey("desktop"), m.ubuntu().equals("desktop")));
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
        return desktop && !hasDesktop ? Texts.get(R.string.ext_fit_desktop) : null;
    }
}
