package io.github.gjaku1031.pocketop.panel;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code dumpsys SurfaceFlinger --displays} 에서 폰 패널의 전원을 읽는다. {@code setDisplayPowerMode} 는 답이 없어, 됐는지는 이 글로만 안다.
 * 안드로이드 14 부터는 화면마다 {@code connectionType=Internal} 줄이 있고, 13 은 머리 줄에 {@code (internal, …)} 이 있다.
 */
@NotShown("dumpsys 의 글")
final class PanelDump {
    private PanelDump() { }

    /** 패널의 전원 */
    enum Mode { ON, OFF }

    private static final Pattern HEAD = Pattern.compile("Display \\d+(?: \\((internal|external|virtual)\\b.*\\))?");
    private static final Pattern POWER = Pattern.compile("powerMode=(\\w+)");

    /**
     * 폰 패널의 전원.
     *
     * @param dump dumpsys 의 글
     * @return 폰 화면 칸의 전원. 폰 화면이나 그 줄을 찾지 못했거나 폰 화면이 둘(접는 폰)인데 서로 다르면 null
     */
    static Mode internal(String dump) {
        Mode found = null;
        boolean internal = false;
        String power = null;
        for (String raw : (dump + "\nDisplay 0").split("\n")) {
            String l = raw.trim();
            Matcher head = HEAD.matcher(l);
            if (head.matches()) {
                if (internal && power != null) {
                    Mode m = power.equals("OFF") ? Mode.OFF : Mode.ON;
                    // 접는 폰의 안 쓰는 패널은 늘 꺼져 있다: 하나라도 켜져 있으면 켜진 것
                    if (found == null || m == Mode.ON) found = m;
                }
                internal = "internal".equals(head.group(1));
                power = null;
                continue;
            }
            if (l.equals("connectionType=Internal")) internal = true;
            Matcher p = POWER.matcher(l);
            if (power == null && p.find()) power = p.group(1);
        }
        return found;
    }
}
