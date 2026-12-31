package io.github.gjaku1031.pocketop.guest;

import java.util.Locale;

/**
 * 게스트 {@code /etc/hosts} 에 자기 이름 줄을 채운다. 우분투 base 의 이 파일은 비어 있어서,
 * 제 호스트 이름을 묻는 프로그램이 이름을 풀지 못한다 (Wine 의 "Failed to resolve your host name IP", sudo 의 "unable to resolve host", 12-20 S24U).
 * 사람이 적은 줄은 그대로 두고, 없는 것만 덧붙인다. 안드로이드 없이 돈다 (GuestHostsTest)
 */
public final class GuestHosts {
    private GuestHosts() { }

    /**
     * @param now  지금 파일의 글 (없으면 빈 글)
     * @param name 게스트의 호스트 이름 ({@link LinuxRuntime#HOSTNAME})
     * @return 새로 쓸 글. 고칠 것이 없으면 null
     */
    public static String fill(String now, String name) {
        StringBuilder add = new StringBuilder();
        if (!names(now, "localhost")) add.append("127.0.0.1\tlocalhost\n::1\tlocalhost ip6-localhost ip6-loopback\n");
        if (!names(now, name)) add.append("127.0.1.1\t").append(name).append('\n');
        if (add.length() == 0) return null;
        String head = now.isEmpty() || now.endsWith("\n") ? now : now + "\n";
        return head + add;
    }

    /** 주석이 아닌 줄의 이름 칸에 그 이름이 있다 */
    private static boolean names(String text, String name) {
        String want = name.toLowerCase(Locale.ROOT);
        for (String line : text.split("\n")) {
            int hash = line.indexOf('#');
            String[] words = (hash < 0 ? line : line.substring(0, hash)).trim().split("\\s+");
            for (int i = 1; i < words.length; i++) if (words[i].toLowerCase(Locale.ROOT).equals(want)) return true;
        }
        return false;
    }
}
