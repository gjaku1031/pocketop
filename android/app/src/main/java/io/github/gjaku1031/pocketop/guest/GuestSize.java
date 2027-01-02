package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 우분투가 쓰는 용량 (바이트).
 * 잰 값을 쥐고 있는 쪽은 글이 아니라 이것을 쥔다: 글은 보일 때의 언어로 만든다
 * @param ubuntu rootfs 전체 (홈 포함)
 * @param home   /home/ubuntu
 * @param free 폰에 남은 공간
 */
public record GuestSize(long ubuntu, long home, long free) {
    /**
     * 보일 글 (앱의 언어).
     *
     * @return 예: "우분투 12.3GB (홈 2.1GB) · 폰에 남은 공간 40.0GB"
     */
    public String text() { return Texts.get(R.string.ubuntu_size, gb(ubuntu), gb(home), gb(free)); }

    private static String gb(long b) { return String.format(java.util.Locale.ROOT, "%.1fGB", b / (double) (1 << 30)); }
}
