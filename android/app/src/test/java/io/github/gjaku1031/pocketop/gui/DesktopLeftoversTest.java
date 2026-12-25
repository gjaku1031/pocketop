package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 앞 데스크탑이 남긴 것만 고른다 */
class DesktopLeftoversTest {
    @TempDir Path proc;

    private void process(int pid, boolean desktop, String... argv) throws Exception {
        Path d = Files.createDirectories(proc.resolve("" + pid));
        Files.write(d.resolve("cmdline"), (String.join("\0", argv) + "\0").getBytes());
        Files.write(d.resolve("environ"), ("HOME=/home/ubuntu\0" + (desktop ? "DD_DESKTOP=1\0" : "") + "A=b\0").getBytes());
    }

    @Test void 데스크탑_자체의_것만() throws Exception {
        process(10, true, "startplasma-wayland");
        process(11, true, "/usr/bin/kwin_wayland", "--socket", "wayland-1");
        process(12, true, "python3", "/data/x/linuxfs/usr/local/bin/pocketop-ime");
        process(13, true, "bash", "/data/x/linuxfs/usr/local/bin/pocketop-plasmashell-keeper");
        // 데스크탑 터미널에서 사용자가 띄운 것
        process(20, true, "bash");
        process(21, true, "python3", "/home/ubuntu/server.py");
        process(22, true, "tmux", "attach");
        // 폰 터미널 쪽: 데스크탑 환경이 아니다
        process(30, false, "dbus-daemon", "--session");
        process(31, false, "bash", "-l");
        // 소리는 데스크탑보다 오래 산다
        process(32, false, "pulseaudio", "-n");
        Files.createDirectories(proc.resolve("40"));   // 그새 끝남
        Files.createDirectories(proc.resolve("self"));
        assertEquals(new TreeSet<>(java.util.List.of(10, 11, 12, 13)), new TreeSet<>(DesktopLeftovers.find(proc)));
    }

    @Test void 영상_해독_데몬은_자리로_알아본다() throws Exception {
        String root = "/data/x/linuxfs/usr/local/lib/pocketop-video/";
        process(10, false, root + "video-decode-3/termux-va", "-t", "--sock", "/data/x/.wayland-rt/video-decode.sock");
        process(11, false, root + "video-decode-1/termux-va", "-t");   // 앱을 올리기 전의 것
        // 사용자가 따로 깐 같은 이름의 것, 우리 폴더를 말로만 든 것
        process(20, true, "/home/ubuntu/bin/termux-va", "-t");
        process(21, true, "ls", root + "video-decode-3/termux-va");
        assertEquals(new TreeSet<>(java.util.List.of(10, 11)), new TreeSet<>(DesktopLeftovers.videoDaemons(proc)));
        assertEquals(new TreeSet<>(java.util.List.of(10, 11)), new TreeSet<>(DesktopLeftovers.find(proc)));
    }

    @Test void 사용자가_데스크탑_안에서_띄운_버스는_둔다() throws Exception {
        process(10, true, "dbus-run-session", "--", "bash", "-c", "exec startplasma-wayland");
        process(11, true, "dbus-daemon", "--nofork", "--session");
        process(20, true, "dbus-run-session", "--", "make", "test");
        process(21, true, "dbus-daemon", "--nofork", "--session");
        for (int user : new int[]{20, 21}) {
            Files.write(proc.resolve(user + "/environ"), "DD_DESKTOP=1\0DBUS_SESSION_BUS_ADDRESS=unix:path=/tmp/dbus-x\0".getBytes());
        }
        assertEquals(new TreeSet<>(java.util.List.of(10, 11)), new TreeSet<>(DesktopLeftovers.find(proc)));
    }

    /** 스레드 이름과 환경까지 준 프로세스 */
    private void program(int pid, String thread, String env, String... argv) throws Exception {
        process(pid, false, argv);
        Files.write(proc.resolve(pid + "/environ"), (env + "\0").getBytes());
        for (String name : new String[]{argv[0], thread}) {
            Path t = Files.createDirectories(proc.resolve(pid + "/task/" + (pid * 10 + name.length())));
            Files.write(t.resolve("comm"), (name + "\n").getBytes());
        }
    }

    @Test void 앞_데스크탑에_이어져_있던_화면_프로그램도() throws Exception {
        String desktop = "DD_DESKTOP=1\0WAYLAND_DISPLAY=wayland-1", qt = DesktopLeftovers.QT_WAYLAND_THREAD;
        program(10, qt, desktop, "dolphin");
        // 데스크탑 터미널에서 띄운 일: 환경은 같아도 화면에 이어진 적이 없다. 폰 터미널에서 이어 쓰는 tmux 도 이것이다
        program(20, "QDBusConnection", desktop, "tmux", "new", "-d");
        program(21, "av:h264:df0", desktop, "ffmpeg", "-i", "a.mkv", "b.mp4");
        // 폰 터미널이나 앱이 데스크탑 밖에서 띄운 것, 컴포지터에 바로 이은 것, 사용자가 안에서 띄운 다른 컴포지터에 이은 것
        program(30, qt, "WAYLAND_DISPLAY=wayland-1", "kate");
        program(31, qt, "DD_DESKTOP=1\0WAYLAND_DISPLAY=wayland-0", "kate");
        program(32, qt, "DD_DESKTOP=1\0WAYLAND_DISPLAY=wayland-9", "kate");
        assertEquals(java.util.List.of(10), DesktopLeftovers.find(proc));
    }

    /** 그 이름의 스레드가 진짜 Qt 프로그램에 있는지는 컨테이너 시험이 같은 글로 본다 */
    @Test void 스레드_이름은_컨테이너_시험이_보는_것과_같다() throws Exception {
        String script = new String(Files.readAllBytes(Paths.get("../../tools/rootfs/plasma-container/kwin-death.sh")));
        assertTrue(script.contains("QT_WAYLAND_THREAD=" + DesktopLeftovers.QT_WAYLAND_THREAD + "\n"));
        assertTrue(DesktopLeftovers.QT_WAYLAND_THREAD.length() <= 15);   // 커널이 스레드 이름을 자르는 길이
    }

    @Test void 표시는_pocketop_desktop_이_내는_것이다() throws Exception {
        String script = new String(Files.readAllBytes(Paths.get("../../guest/assets/linux/pocketop-desktop.sh")));
        assertTrue(script.contains("export KWIN_USE_OVERLAYS=0 " + DesktopLeftovers.MARK + " "));
    }
}
