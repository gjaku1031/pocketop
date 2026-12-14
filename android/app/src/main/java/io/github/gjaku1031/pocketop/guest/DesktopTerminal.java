package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 바탕에 깔린 터미널이 떠 있나 (#160): 늘 바탕 전체를 덮고 작업 표시줄에는 없어서, 바탕 위 위젯이 가려진 것을 데스크탑 안에서는 알 수 없다.
 * 앱의 옛 손질(guest/rootfs 의 deck-desktop-term)만 이렇게 띄운다. 확장 {@code desktop-terminal} 은 보통 창이라 여기서 세지 않는다 (#169)
 */
public final class DesktopTerminal {
    static final String ARG = "--class=deck.desktop-term";

    private DesktopTerminal() { }

    /** 파일을 읽는다: 메인 스레드 밖에서 */
    public static boolean running() { return running(new File("/proc")); }

    static boolean running(File proc) {
        File[] all = proc.listFiles((d, name) -> Character.isDigit(name.charAt(0)));
        if (all != null) for (File p : all) {
            try {
                for (String a : new String(Files.readAllBytes(new File(p, "cmdline").toPath()), StandardCharsets.UTF_8).split("\0")) if (a.equals(ARG)) return true;
            } catch (IOException e) {
                // 그사이 끝났거나 남의 것
            }
        }
        return false;
    }
}
