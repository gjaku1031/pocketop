package io.github.gjaku1031.pocketop.gui;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 앞 데스크탑이 남긴 프로세스 찾기 (pocketop #47). 안드로이드가 자식 프로세스 한도로 {@code dbus-run-session} 을 죽이면 그 밑의
 * {@code startplasma-wayland}·KWin 은 부모 1 로 남아, 다시 띄운 데스크탑과 같은 화면·설정 파일을 함께 쓴다.
 * <p>
 * 고르는 것은 deck-desktop 이 낸 환경({@link #MARK})을 물려받은 <b>데스크탑 자체의 프로그램</b>({@link #PROGRAMS})뿐이다.
 * 데스크탑 터미널에서 사용자가 띄운 것도 그 환경을 물려받지만(뒤로 도는 작업 등) 대부분 이름이 달라 두고, 화면이 있는 프로그램은 KWin 이 내려가면 스스로 끝난다.
 * 이름이 같은 {@code dbus-run-session}·{@code dbus-daemon}({@link #BUS})은 세션 버스 주소로 가른다: 데스크탑 자신의 것은 버스가 생기기 전에 떠서
 * 환경에 주소가 없고, 데스크탑 안에서 사용자가 띄운 것에는 있다.
 */
final class DesktopLeftovers {
    /** guest/assets/linux/deck-desktop.sh 가 export 하는 것 */
    static final String MARK = "DD_DESKTOP=1";

    static final Set<String> PROGRAMS = new HashSet<>(Arrays.asList(
            "dbus-run-session", "dbus-daemon", "startplasma-wayland", "plasma_session", "plasmashell",
            "kwin_wayland_wrapper", "kwin_wayland", "Xwayland", "ksmserver", "kded6", "kactivitymanagerd", "kglobalacceld",
            "org_kde_powerdevil", "xembedsniproxy", "gmenudbusmenuproxy", "xsettingsd", "kioworker", "dconf-service",
            "at-spi-bus-launcher", "at-spi2-registryd",
            "xdg-desktop-portal", "xdg-desktop-portal-kde", "xdg-desktop-portal-gtk", "xdg-document-portal", "xdg-permission-store",
            "deck-ime", "deck-plasmashell-keeper", "deck-clip-bridge", "deck-desktop-term"));

    private static final Set<String> BUS = new HashSet<>(Arrays.asList("dbus-run-session", "dbus-daemon"));

    private DesktopLeftovers() { }

    /** 남은 것의 pid. 읽을 수 없는 프로세스(남의 uid, 그새 끝남)는 건너뛴다 */
    static List<Integer> find(Path proc) {
        List<Integer> found = new ArrayList<>();
        try (DirectoryStream<Path> all = Files.newDirectoryStream(proc, "[0-9]*")) {
            for (Path p : all) {
                try {
                    if (own(program(words(p.resolve("cmdline"))), words(p.resolve("environ"))))
                        found.add(Integer.parseInt(p.getFileName().toString()));
                } catch (IOException | NumberFormatException ignored) { }
            }
        } catch (IOException | java.nio.file.DirectoryIteratorException ignored) { }
        return found;
    }

    private static boolean own(String program, List<String> env) {
        if (!PROGRAMS.contains(program) || !env.contains(MARK)) return false;
        return !BUS.contains(program) || env.stream().noneMatch(v -> v.startsWith("DBUS_SESSION_BUS_ADDRESS="));
    }

    /** 프로그램 이름. bash·sh·python3 로 도는 스크립트면 그 스크립트의 이름 */
    static String program(List<String> argv) {
        if (argv.isEmpty()) return "";
        String name = base(argv.get(0));
        boolean script = name.equals("bash") || name.equals("sh") || name.equals("python3");
        return script && argv.size() > 1 ? base(argv.get(1)) : name;
    }

    private static String base(String path) { return path.substring(path.lastIndexOf('/') + 1); }

    private static List<String> words(Path f) throws IOException {
        return Arrays.asList(new String(Files.readAllBytes(f), StandardCharsets.UTF_8).split("\0"));
    }
}
