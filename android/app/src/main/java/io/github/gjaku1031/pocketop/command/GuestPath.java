package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.nio.file.Paths;

/**
 * 게스트 경로 → 폰의 진짜 경로 (#301: 파일을 받는 명령은 SAF 창 대신 게스트 경로를 인자로 받는다).
 * 게스트는 files/linuxfs 를 / 로 본다 ({@code guest.LinuxRuntime.binds}): 폰 저장소는 {@code /sdcard}, 그 밖은 rootfs 안이다.
 * {@code ~}·상대 경로는 게스트 홈에서. 안드로이드 API 를 쓰지 않는다 (GuestPathTest).
 */
public final class GuestPath {
    private GuestPath() { }

    /**
     * 게스트 경로의 폰 쪽 파일: 파일을 받는 명령과 백업 복원이 게스트 경로를 인자로 받는다.
     *
     * @param guestPath 게스트가 보는 경로 ({@code ~}·상대 경로는 게스트 홈에서). 비었으면 인자 잘못({@link Call.BadArgs})
     * @return 폰의 진짜 경로
     */
    public static File hostFile(String guestPath) {
        return host(io.github.gjaku1031.pocketop.guest.LinuxRuntime.root(), "/home/" + io.github.gjaku1031.pocketop.guest.LinuxRuntime.USER, new File("/storage/emulated/0"), guestPath);
    }

    /**
     * @param root rootfs 의 호스트 경로 (files/linuxfs)
     * @param home 게스트 홈 (게스트 경로, /home/ubuntu)
     * @param shared 폰 저장소의 호스트 경로 (/storage/emulated/0)
     */
    @android.annotation.SuppressLint("SdCardPath")   // 게스트 안의 이름이다: LinuxRuntime.binds 가 폰 저장소를 게스트의 /sdcard 로 묶는다
    public static File host(File root, String home, File shared, String guestPath) {
        String norm = guest(home, guestPath);
        if (norm.equals("/sdcard") || norm.startsWith("/sdcard/")) return new File(shared, norm.substring("/sdcard".length()));
        return new File(root, norm.substring(1));
    }

    /** 게스트의 절대 경로로. 게스트의 프로그램에 넘길 때 쓴다: 링크는 게스트가 푼다 */
    public static String guest(String home, String guestPath) {
        String p = guestPath == null ? "" : guestPath.trim();
        if (p.isEmpty()) throw new Call.BadArgs(Texts.get(R.string.cmd_path_empty));
        if (p.equals("~")) p = home;
        else if (p.startsWith("~/")) p = home + p.substring(1);
        else if (!p.startsWith("/")) p = home + "/" + p;
        // .. 을 글자로 정리한다 (rootfs 밖으로 나가지 않게: / 위의 .. 는 / 이다)
        return Paths.get(p).normalize().toString();
    }
}
