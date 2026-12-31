package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/** 데스크톱이 돌고 있는지. 도는 동안에는 드라이버·KWin·Wine 을 갈아 끼우지 않는다. 안드로이드 없이 돈다 (DesktopRunningTest) */
final class DesktopRunning {
    private DesktopRunning() { }

    /** 데스크톱이 떠 있다는 표시가 되는 게스트 프로그램 (실행 파일 이름) */
    private static final Set<String> DESKTOP_PROGRAMS = Set.of("kwin_wayland", "plasmashell", "startplasma-wayland", "Xwayland", "pocketop-kwin");

    /**
     * 데스크톱이 돌고 있는지: 실행 파일이 rootfs 안에 있는 프로세스({@link GuestStop} 과 같은 기준) 가운데 데스크톱 프로그램이거나
     * DD-Turnip 드라이버를 올린 것이 있다. 우리와 같은 uid 라 /proc/&lt;pid&gt;/exe·maps 가 읽힌다
     * @param proc /proc (시험에서는 가짜 폴더)
     * @param root rootfs
     * @return 하나라도 있으면 true
     */
    static boolean look(Path proc, File root) {
        String inside = GuestStop.inside(root);
        String driver = inside + "usr/local/lib/dd-turnip";
        try (DirectoryStream<Path> all = Files.newDirectoryStream(proc, "[0-9]*")) {
            for (Path p : all) {
                try {
                    String exe = Files.readSymbolicLink(p.resolve("exe")).toString();
                    if (!exe.contains(inside)) continue;
                    if (DESKTOP_PROGRAMS.contains(exe.substring(exe.lastIndexOf('/') + 1))) return true;
                    Path maps = p.resolve("maps");
                    if (Files.isReadable(maps) && new String(Files.readAllBytes(maps), StandardCharsets.UTF_8).contains(driver)) return true;
                } catch (IOException e) {
                    // 남의 프로세스이거나 그새 끝났다
                }
            }
        } catch (IOException | DirectoryIteratorException e) {
            // 못 읽으면 도는 것으로 본다: 도는 데스크톱 밑에서 드라이버를 바꾸지 않는다
            android.util.Log.w("PocketopGuestInstall", "프로세스 목록을 읽지 못해 데스크톱이 도는 것으로 봄", e);
            return true;
        }
        return false;
    }
}
