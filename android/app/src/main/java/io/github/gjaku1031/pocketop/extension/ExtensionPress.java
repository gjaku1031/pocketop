package io.github.gjaku1031.pocketop.extension;

import static io.github.gjaku1031.pocketop.extension.Manifest.map;

import java.util.Map;

/**
 * 누르면 할 일 하나: 타일의 {@code action} 과 위젯의 {@code tap} 은 같은 꼴이다 (규격 3.5·3.6).
 *
 * @param id        타일이나 위젯의 id (확장 안에서)
 * @param label     뜨는 동안의 안내와 실패 글에 쓸 이름
 * @param builtin   {@link How#BUILTIN} 의 기능 이름, 아니면 null
 * @param inDesktop {@link How#MONITOR} 인데 데스크탑이 모니터에 떠 있으면 대신 돌 명령이 있다
 */
public record ExtensionPress(String ext, ExtensionRun.Kind kind, String id, String label, How how, String builtin, boolean inDesktop) {
    public enum How { /** 화면 없이 도는 게스트 명령 */ GUEST, /** 폰 터미널 */ TERMINAL, /** 모니터를 채우는 프로그램 하나 */ MONITOR, /** 앱에 든 기능 */ BUILTIN }

    static ExtensionPress of(String ext, ExtensionRun.Kind kind, String id, String label, Map<String, Object> action) {
        How how = action.containsKey("guest") ? How.GUEST : action.containsKey("terminal") ? How.TERMINAL : action.containsKey("monitor") ? How.MONITOR : How.BUILTIN;
        return new ExtensionPress(ext, kind, id, label, how, (String) action.get("builtin"), map(action.get("monitor")).containsKey("desktop"));
    }

    /** 위젯을 누르면 할 일. 위젯이 없거나 tap 을 적지 않았으면 null. 쉬는 확장의 것과, 폰에만 있는 확장의 명령도 null 이다 (규격 3.2) */
    public static ExtensionPress tap(Declared declared, String widget, String label) {
        for (Declared.Item i : declared.now()) if (!i.rests() && widget.startsWith(i.id() + "/")) for (Map<String, Object> w : i.manifest().items("widgets")) {
            if (widget.equals(i.id() + "/" + w.get("id")) && w.containsKey("tap")) {
                ExtensionPress p = of(i.id(), ExtensionRun.Kind.WIDGET, (String) w.get("id"), label, map(w.get("tap")));
                return i.entry().onPhone() && p.how() != How.BUILTIN ? null : p;
            }
        }
        return null;
    }

    public ExtensionRun run(ExtensionRun.How as) { return new ExtensionRun(ext, kind, id, as); }
}
