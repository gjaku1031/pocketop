package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 데스크탑에 우리 위 막대 위젯이 놓여 있나 (#144). 머신 CPU·RAM 과 Claude 사용량은 그 위젯만 보이므로, 없으면 뒤에서 머신에 로그인하거나
 * 사용량을 묻지 않는다. 손질로 깔린 막대든 사용자가 손으로 단 것이든 KDE 의 배치 파일에 적힌 위젯 이름으로 안다.
 * 안드로이드 API 를 쓰지 않는다 (DesktopBarWidgetTest).
 */
public final class DesktopBarWidget {
    /** 위젯 이름 (guest/rootfs/usr/share/plasma/plasmoids 의 폴더) */
    static final String ID = "io.github.gjaku1031.pocketop.bar";
    static final String LAYOUT = ".config/plasma-org.kde.plasma.desktop-appletsrc";

    private DesktopBarWidget() { }

    /** 파일을 읽는다: 메인 스레드 밖에서 */
    public static boolean placed() { return LinuxRuntime.available() && placed(new File(LinuxRuntime.hostHome())); }

    static boolean placed(File home) {
        File layout = new File(home, LAYOUT);
        if (!layout.isFile()) return false;
        try {
            for (String line : new String(Files.readAllBytes(layout.toPath()), StandardCharsets.UTF_8).split("\n"))
                if (line.trim().equals("plugin=" + ID)) return true;
        } catch (IOException e) {
            return false;   // KDE 가 바꿔 쓰는 순간: 다음 박자에 다시 본다
        }
        return false;
    }
}
