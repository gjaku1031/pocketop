package io.github.gjaku1031.pocketop.command;

import android.content.Context;
import android.net.Uri;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.phonefiles.PhoneStorage;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * 게스트 경로 풀기. 파일을 받는 명령은 SAF 창 대신 게스트 경로를 인자로 받는다: 명령줄에서 부른 쪽은 폰의 파일 창을 열 수 없다.
 * 그 경로가 폰의 어느 파일인지는 우분투를 돌리는 쪽이 안다 ({@link Guest#onPhone}). {@code ~}·상대 경로는 게스트 홈에서.
 */
public final class GuestPath {
    /** {@link #readable} 이 옮겨 오는 상한 */
    private static final int MOST_BYTES = 64 << 20;

    private GuestPath() { }

    /**
     * 게스트 경로의 폰 쪽 파일: 파일을 받는 명령과 백업 복원이 게스트 경로를 인자로 받는다.
     *
     * @param guestPath 게스트가 보는 경로 ({@code ~}·상대 경로는 게스트 홈에서). 비었으면 인자 잘못({@link Call.BadArgs})
     * @return 폰의 진짜 경로. 폰에서 바로 열 수 없는 자리면 null ({@link Guest#onPhone})
     */
    public static File hostFile(String guestPath) { return Guest.get().onPhone(guest(Guest.HOME, guestPath)); }

    /**
     * 게스트 경로의 파일을 여는 주소. 폰에서 바로 열 수 없는 자리면 앱의 임시 폴더에 옮겨 온다: 뒷 스레드에서.
     *
     * @param c         아무 Context
     * @param guestPath {@link #hostFile} 의 것
     * @return 열 수 있는 주소, 파일이 없으면 null
     * @throws IOException 폰 저장소인데 폰 파일 쓰기가 꺼져 있거나({@code ShownFailure}) 옮겨 오지 못했다
     */
    public static Uri readable(Context c, String guestPath) throws IOException {
        File f = hostFile(guestPath);
        if (f != null) return PhoneStorage.readable(c, f);
        byte[] data = Guest.get().read(guest(Guest.HOME, guestPath), MOST_BYTES, true);
        if (data == null) return null;
        File copy = new File(c.getCacheDir(), "from-ubuntu");
        Files.write(copy.toPath(), data);
        return Uri.fromFile(copy);
    }

    /**
     * 게스트의 절대 경로로. 게스트의 프로그램에 넘길 때 쓴다: 링크는 게스트가 푼다.
     *
     * @param home      게스트 홈 (게스트 경로)
     * @param guestPath 게스트가 보는 경로 ({@code ~}·상대 경로는 home 에서)
     * @return {@code ..} 을 정리한 절대 경로 (/ 위로 나가지 않는다)
     * @throws Call.BadArgs 경로가 비었다
     */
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
