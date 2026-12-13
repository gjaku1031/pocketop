package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * 앱 안의 데스크탑 손질(맥 배치·위 막대·바탕 터미널·앱 토글)을 쓰던 우분투인가 (#145). 손질은 확장(extensions/starter-mac 등)으로 나가는 중이라
 * 새 우분투에는 그 파일을 넣지 않고, 쓰던 우분투에서만 그대로 이어 간다. 판정은 게스트 deck-desktop 의 tweaks_wanted 와 같다.
 * 안드로이드 API 를 쓰지 않는다 (TweakedHomeTest).
 */
public final class TweakedHome {
    /** 손질만 쓰는 게스트 파일 (rootfs 기준). '/' 로 끝나면 그 폴더 아래 모두 */
    static final List<String> FILES = List.of(
            "usr/local/bin/deck-desktop-tweaks",
            "usr/local/bin/deck-layout-dedupe",
            "usr/local/lib/deck/deck-desktop-term",
            "usr/local/share/deck/ghostty.conf",
            "usr/local/share/deck/desktop-tweaks/",
            "usr/share/kwin/scripts/deck-desktop-term/",
            "usr/share/plasma/desktoptheme/deck/",
            "usr/share/plasma/plasmoids/io.github.gjaku1031.pocketop.bar/");

    private TweakedHome() { }

    /** 깔린 데스크탑의 표시를 읽지 못하면 쓰던 것으로 본다: 쓰던 사람의 손질이 옛 파일로 굳지 않게 */
    public static boolean of(File root) {
        File home = new File(root, "home/" + LinuxRuntime.USER);
        if (new File(home, ".config/deck/desktop-tweaks").exists()
                || new File(home, ".local/share/applications/deck-toggle-browser.desktop").exists()) return true;
        File mark = new File(root, "var/lib/deck/desktop-installed");
        if (mark.length() == 0) return false;
        try {
            String text = new String(Files.readAllBytes(mark.toPath()), StandardCharsets.UTF_8);
            return !Arrays.asList(text.split("\n")).contains("look=ubuntu");
        } catch (IOException e) {
            return true;
        }
    }

    /** 손질을 쓰는 우분투에만 넣는 파일인가 */
    public static boolean only(String path) {
        return FILES.stream().anyMatch(f -> f.endsWith("/") ? path.startsWith(f) : path.equals(f));
    }
}
