package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * 우분투가 쓰는 용량 (바이트). 폰의 {@code du} 로 잰다 (Java 로 나열하면 안 된다, F-30).
 * 잰 값을 쥐고 있는 쪽은 글이 아니라 이것을 쥔다: 글은 보일 때의 언어로 만든다
 * @param ubuntu rootfs 전체 (홈 포함)
 * @param home   /home/ubuntu
 * @param free 폰에 남은 공간
 */
public record GuestSize(long ubuntu, long home, long free) {
    /**
     * 잰다. 파일이 많아 몇 초 걸린다: 뒷 스레드에서.
     *
     * @param root rootfs 최상단
     * @param free 폰에 남은 공간 (바이트, 부른 쪽이 잰 것)
     * @return 잰 값. 재지 못한 폴더는 0
     */
    public static GuestSize measure(File root, long free) {
        return new GuestSize(bytes(root), bytes(new File(root, "home/" + LinuxRuntime.USER)), free);
    }

    /**
     * 보일 글 (앱의 언어).
     *
     * @return 예: "우분투 12.3GB (홈 2.1GB) · 폰에 남은 공간 40.0GB"
     */
    public String text() { return Texts.get(R.string.ubuntu_size, gb(ubuntu), gb(home), gb(free)); }

    static long bytes(File dir) {
        if (!dir.isDirectory()) return 0;
        try {
            Process p = new ProcessBuilder(Trees.sh(), "-c", "du -sk \"$1\" 2>/dev/null", "pocketop-du", dir.getPath()).start();
            p.getOutputStream().close();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line = r.readLine();   // 읽지 못한 폴더가 있어도 합계는 나온다
                return line == null ? 0 : Long.parseLong(line.trim().split("\\s+")[0]) * 1024;
            }
        } catch (IOException | NumberFormatException e) {
            Log.w("PocketopGuestInstall", "용량을 재지 못함: " + dir, e);
            return 0;
        }
    }

    private static String gb(long b) { return String.format(java.util.Locale.ROOT, "%.1fGB", b / (double) (1 << 30)); }
}
