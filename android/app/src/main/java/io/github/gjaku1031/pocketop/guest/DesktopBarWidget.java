package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 데스크탑의 막대와 바탕에 우리 위젯이 놓여 있나 (#144, 바탕 #160). 머신 CPU·RAM 과 Claude 사용량은 그 위젯만 보이므로, 없으면 뒤에서 머신에 로그인하거나
 * 사용량을 묻지 않는다. 확장 starter 가 놓은 막대든 사용자가 손으로 단 것이든 KDE 의 배치 파일에 적힌 위젯 이름으로 안다.
 * 안드로이드 API 를 쓰지 않는다 (DesktopBarWidgetTest).
 */
public final class DesktopBarWidget {
    /** 위젯 이름 (guest/rootfs/usr/share/plasma/plasmoids 의 폴더) */
    static final String ID = "io.github.gjaku1031.pocketop.bar";
    static final String LAYOUT = ".config/plasma-org.kde.plasma.desktop-appletsrc";

    private DesktopBarWidget() { }

    /** 어디에 놓였나 */
    public record Where(boolean bar, boolean desk) { static final Where NONE = new Where(false, false); }

    private static final Pattern CONTAINMENT = Pattern.compile("\\[Containments]\\[(\\d+)]"), APPLET = Pattern.compile("\\[Containments]\\[(\\d+)]\\[Applets]\\[\\d+]");

    /** 파일을 읽는다: 메인 스레드 밖에서 */
    public static Where where() { return LinuxRuntime.available() ? where(new File(LinuxRuntime.hostHome())) : Where.NONE; }

    /** 막대에 놓였다: 머신 값과 Claude 사용량은 막대에만 보인다 */
    public static boolean placed() { return where().bar; }

    static Where where(File home) {
        File layout = new File(home, LAYOUT);
        if (!layout.isFile()) return Where.NONE;
        Set<String> planar = new HashSet<>(), ours = new HashSet<>();   // 바탕인 containment 와, 우리 위젯이 든 containment
        try {
            String containment = null, applet = null;
            for (String raw : new String(Files.readAllBytes(layout.toPath()), StandardCharsets.UTF_8).split("\n")) {
                String line = raw.trim();
                if (line.startsWith("[")) {
                    Matcher c = CONTAINMENT.matcher(line), a = APPLET.matcher(line);
                    containment = c.matches() ? c.group(1) : null;
                    applet = a.matches() ? a.group(1) : null;
                } else if (containment != null && line.equals("formfactor=0")) planar.add(containment);   // Plasma::Types::Planar
                else if (applet != null && line.equals("plugin=" + ID)) ours.add(applet);
            }
        } catch (IOException e) {
            return Where.NONE;   // KDE 가 바꿔 쓰는 순간: 다음 박자에 다시 본다
        }
        return new Where(!planar.containsAll(ours), ours.stream().anyMatch(planar::contains));
    }
}
