package io.github.gjaku1031.pocketop.gui;

import io.github.gjaku1031.pocketop.guest.VideoDecode;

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
 * 앞 데스크탑이 남긴 프로세스 찾기. 안드로이드가 자식 프로세스 한도로 {@code dbus-run-session} 을 죽이면 그 밑의
 * {@code startplasma-wayland}·KWin 은 부모 1 로 남아, 다시 띄운 데스크탑과 같은 화면·설정 파일을 함께 쓴다.
 * <p>
 * 고르는 것은 pocketop-desktop 이 낸 환경({@link #MARK})을 물려받은 것 가운데 <b>데스크탑 자체의 프로그램</b>({@link #PROGRAMS})과
 * <b>데스크탑의 화면에 이어져 있던 Qt 프로그램</b>({@link #QT_WAYLAND_THREAD})이다.
 * 환경만으로는 고를 수 없다: 데스크탑 터미널에서 띄운 일(뒤로 도는 작업, 폰 터미널에서 이어 쓰는 tmux)도 그것을 물려받는다.
 * <p>
 * 화면이 있는 프로그램은 대부분 KWin 이 내려가면 스스로 끝난다. 그때 다른 것을 기다리느라 멈춰 있던 Qt 프로그램만 그것을 모르고 남았다가
 * 나중에 새 데스크탑에 다시 이어진다 (F-110). Qt 가 아닌 것은 다시 잇지 않으므로 깨어나면 끝난다.
 * <p>
 * 영상 해독 데몬({@link VideoDecode#isDaemon})도 고른다: {@code :wayland} 가 데몬을 끝내지 못하고 죽었을 때 남은 것이다.
 * <p>
 * 데스크탑을 띄우기 바로 전과 끝낼 때만 부른다: 그때는 새 KWin 이 없어, 이어져 있던 곳은 앞 데스크탑이다.
 * <p>
 * 이름이 같은 {@code dbus-run-session}·{@code dbus-daemon}({@link #BUS})은 세션 버스 주소로 가른다: 데스크탑 자신의 것은 버스가 생기기 전에 떠서
 * 환경에 주소가 없고, 데스크탑 안에서 사용자가 띄운 것에는 있다.
 */
final class DesktopLeftovers {
    /** guest/assets/linux/pocketop-desktop.sh 가 export 하는 것 */
    static final String MARK = "DD_DESKTOP=1";

    static final Set<String> PROGRAMS = new HashSet<>(Arrays.asList(
            "dbus-run-session", "dbus-daemon", "startplasma-wayland", "plasma_session", "plasmashell",
            "kwin_wayland_wrapper", "kwin_wayland", "Xwayland", "ksmserver", "kded6", "kactivitymanagerd", "kglobalacceld",
            "org_kde_powerdevil", "xembedsniproxy", "gmenudbusmenuproxy", "xsettingsd", "kioworker", "dconf-service",
            "at-spi-bus-launcher", "at-spi2-registryd",
            "xdg-desktop-portal", "xdg-desktop-portal-kde", "xdg-desktop-portal-gtk", "xdg-document-portal", "xdg-permission-store",
            "pocketop-ime", "pocketop-plasmashell-keeper", "pocketop-clip-bridge",
            "pocketop-desktop-term"));   // 앱 0.5.0 까지의 바탕 터미널 지킴이: 남아 있으면 새 데스크탑에 그 터미널을 다시 띄운다

    /**
     * Qt 가 Wayland 컴포지터에 이어질 때만 만드는 스레드 (QWaylandDisplay 의 WaylandEventThread, 커널이 15자로 자른 이름).
     * 이어진 소켓을 직접 보는 길(/proc/net/unix, sock_diag)은 안드로이드가 앱에 막는다
     */
    static final String QT_WAYLAND_THREAD = "WaylandEventThr";
    /** 어느 컴포지터에 이었는지: pocketop-desktop 의 KWin 이 여는 소켓. 안에서 또 띄운 컴포지터나 Pocketop 의 것(wayland-0)에 이은 것은 두려고 본다 */
    private static final String DISPLAY = "WAYLAND_DISPLAY=wayland-1";

    private static final Set<String> BUS = new HashSet<>(Arrays.asList("dbus-run-session", "dbus-daemon"));

    private DesktopLeftovers() { }

    /** 남은 것의 pid. 읽을 수 없는 프로세스(남의 uid, 그새 끝남)는 건너뛴다 */
    static List<Integer> find(Path proc) {
        List<Integer> found = new ArrayList<>();
        try (DirectoryStream<Path> all = Files.newDirectoryStream(proc, "[0-9]*")) {
            for (Path p : all) {
                try {
                    List<String> env = words(p.resolve("environ")), argv = words(p.resolve("cmdline"));
                    if (own(program(argv), env) || VideoDecode.isDaemon(argv) || onScreen(p, env))
                        found.add(Integer.parseInt(p.getFileName().toString()));
                } catch (IOException | java.nio.file.DirectoryIteratorException | NumberFormatException ignored) { }
            }
        } catch (IOException | java.nio.file.DirectoryIteratorException ignored) { }
        return found;
    }

    /**
     * 우리가 띄운 영상 해독 데몬. 데스크톱의 환경은 없으므로 자리로 알아본다.
     *
     * @param proc 보통 /proc
     * @return 그 pid 들
     */
    static List<Integer> videoDaemons(Path proc) {
        List<Integer> found = new ArrayList<>();
        try (DirectoryStream<Path> all = Files.newDirectoryStream(proc, "[0-9]*")) {
            for (Path p : all) {
                try {
                    if (VideoDecode.isDaemon(words(p.resolve("cmdline")))) found.add(Integer.parseInt(p.getFileName().toString()));
                } catch (IOException | NumberFormatException ignored) { }
            }
        } catch (IOException | java.nio.file.DirectoryIteratorException ignored) { }
        return found;
    }

    private static boolean own(String program, List<String> env) {
        if (!PROGRAMS.contains(program) || !env.contains(MARK)) return false;
        return !BUS.contains(program) || env.stream().noneMatch(v -> v.startsWith("DBUS_SESSION_BUS_ADDRESS="));
    }

    /** 데스크탑의 KWin 에 이어져 있던 Qt 프로그램 */
    private static boolean onScreen(Path process, List<String> env) throws IOException {
        if (!env.contains(MARK) || !env.contains(DISPLAY)) return false;
        try (DirectoryStream<Path> threads = Files.newDirectoryStream(process.resolve("task"))) {
            for (Path t : threads) {
                try {
                    if (words(t.resolve("comm")).get(0).trim().equals(QT_WAYLAND_THREAD)) return true;
                } catch (IOException ignored) { }   // 그새 끝난 스레드
            }
        }
        return false;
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
