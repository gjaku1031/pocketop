package io.github.gjaku1031.pocketop.guest;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * 백업에 같이 담는 우분투의 쪽지 둘: 어떤 우분투였는지({@link #about})와 사람이 직접 깐 패키지({@link #packages}).
 * 새 우분투에 홈만 옮기고 패키지는 다시 깔 때 쓴다: 백업의 우분투를 풀어 dpkg 장부를 읽지 않아도 된다.
 * 파일만 읽고 우분투의 프로그램은 띄우지 않는다: 우분투가 고장 나 있어도 백업은 된다.
 */
public final class GuestNotes {
    /** 이 앱의 우분투는 모두 이 아키텍처다. 다른 것으로 깐 패키지만 이름 뒤에 아키텍처를 붙인다 */
    private static final String NATIVE = "arm64";
    private static final String STATE = "var/lib/pocketop/";

    /**
     * 사람이 깔지 않았는데 apt 가 '직접 깐 것' 으로 아는 이름. 공식 base 는 제 패키지를 '저절로 깔린 것' 으로 적어 두지 않고,
     * 우리 설치 스크립트가 이름을 주고 깐 것도 apt 에게는 직접 깐 것이다. 스크립트 쪽이 바뀌면 GuestNotesTest 가 알린다
     */
    static final Set<String> OURS = new HashSet<>(Arrays.asList((
            // ubuntu-base-26.04.1-base-arm64 의 dpkg 장부
            "apt base-files base-passwd bash bsdutils coreutils coreutils-from-uutils dash debconf debianutils diffutils dpkg e2fsprogs findutils "
            + "gcc-16-base gnu-coreutils gpgv grep gzip hostname init-system-helpers libacl1 libapt-pkg7.0 libattr1 libaudit-common libaudit1 libblkid1 "
            + "libbsd0 libbz2-1.0 libc-bin libc-gconv-modules-extra libc6 libcap-ng0 libcom-err2 libcrypt1 libdb5.3t64 libdebconfclient0 libext2fs2t64 "
            + "libgcc-s1 libgcrypt20 libgmp10 libgpg-error0 liblz4-1 liblzma5 libmd0 libmount1 libncursesw6 libpam-modules libpam-modules-bin "
            + "libpam-runtime libpam0g libpcre2-8-0 libproc2-0 libseccomp2 libselinux1 libsemanage-common libsemanage2 libsepol2 libsmartcols1 libss2 "
            + "libssl3t64 libstdc++6 libsystemd0 libtinfo6 libudev1 libuuid1 libxxhash0 libzstd1 login login.defs logsave mawk mount ncurses-base "
            + "ncurses-bin openssl-provider-legacy passwd perl-base procps rust-coreutils sed sensible-utils sysvinit-utils tar ubuntu-keyring util-linux zlib1g "
            // pocketop-guest-setup
            + "coreutils-from-gnu ca-certificates openssh-client locales tzdata curl zstd xz-utils python3 less nano psmisc iproute2 iputils-ping file "
            + "bash-completion adb "
            // pocketop-desktop-install 이 팩 밖에서 깐 것
            + "pulseaudio pulseaudio-utils dbus-x11 xdg-utils fonts-noto-color-emoji language-pack-ko language-pack-gnome-ko "
            // pocketop-wine-install
            + "fex-emu-wine").split(" ")));

    private GuestNotes() { }

    /**
     * 어떤 우분투였는지 적은 JSON. 재거나 읽지 못한 값은 열쇠째 뺀다.
     *
     * @param root rootfs 최상단
     * @param size 잰 용량 (0 이면 재지 못한 것)
     * @return {@code ubuntu}(판, 예 "26.04") · {@code base}(앱이 푼 base 의 이름. 없으면 손으로 넣은 rootfs) · {@code guestRev}(적용된 게스트 판) ·
     *         {@code desktop}(데스크탑이 끝까지 깔렸나) · {@code bytes}(rootfs 전체의 바이트, 캐시도 들어 백업에 든 것보다 크다) · {@code homeBytes}(그 가운데 홈)
     * @throws IOException os-release 를 읽지 못했다
     */
    public static String about(File root, GuestSize size) throws IOException {
        GuestState g = GuestState.read(root, true);
        String[] ubuntu = {null};
        lines(new File(root, "usr/lib/os-release"), l -> {
            if (l.startsWith("VERSION_ID=")) ubuntu[0] = l.substring(11).replace("\"", "").trim();
        });
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.putOpt("ubuntu", ubuntu[0]);
            o.putOpt("base", g.base);
            o.put("guestRev", g.rev);
            o.put("desktop", g.desktopDone());
            if (size.ubuntu() > 0) o.put("bytes", size.ubuntu());
            if (size.home() > 0) o.put("homeBytes", size.home());
            return o.toString();
        } catch (org.json.JSONException e) {
            throw new IOException(e);
        }
    }

    /**
     * 사람이 직접 깐 패키지. {@code apt-mark showmanual} 과 같은 셈에서 base({@link #OURS})와 데스크탑 팩, 우리가 다시 묶은 것과 Wine 을 뺀다.
     *
     * @param root rootfs 최상단
     * @return 한 줄에 "이름 판" 하나, 이름 순서. 다른 아키텍처의 것은 "이름:아키텍처 판". 없으면 빈 글
     * @throws IOException dpkg 장부를 읽지 못했다
     */
    public static String packages(File root) throws IOException {
        Set<String> auto = new HashSet<>();
        stanzas(new File(root, "var/lib/apt/extended_states"), false, p -> {
            if ("1".equals(p.get("Auto-Installed"))) auto.add(name(p));
        });
        Set<String> pack = pack(root);
        Map<String, String> mine = new TreeMap<>();
        stanzas(new File(root, "var/lib/dpkg/status"), true, p -> {
            String plain = p.get("Package"), version = p.getOrDefault("Version", "");
            // "hold ok installed" 도 깔린 것이다. 지우고 설정만 남은 것과 깔다 만 것은 뺀다
            if (!p.getOrDefault("Status", "").endsWith(" ok installed") || auto.contains(name(p))) return;
            if (OURS.contains(plain) || pack.contains(plain) || plain.startsWith("droiddeck-") || plain.startsWith("hangover-")) return;
            if (version.contains("+droiddeck") || version.contains("+pocketop")) return;
            mine.put(name(p), version);
        });
        StringBuilder b = new StringBuilder();
        mine.forEach((n, v) -> b.append(n).append(' ').append(v).append('\n'));
        return b.toString();
    }

    /**
     * 데스크탑 팩에 든 이름 가운데 데스크탑보다 먼저 있던 것은 뺀 것: 그것은 사람이 깔았다.
     * 팩은 제 패키지를 '저절로 깔린 것' 으로 적지 않아 apt 의 표시로는 가를 수 없다
     */
    private static Set<String> pack(File root) throws IOException {
        Set<String> names = new HashSet<>();
        Consumer<String> add = l -> { if (!l.startsWith("#")) names.add(l.trim()); };
        File listed = new File(root, STATE + "desktop-pack-names");
        if (listed.isFile()) lines(listed, add);
        // 이름을 적지 않던 앱이 깐 데스크탑: 그때의 팩 목록을 앱이 싣고 있다
        else if (GuestState.read(root, true).desktopUnpacked) {
            File shipped = new File(root, "usr/local/share/pocketop/desktop-pack.list");
            if (shipped.isFile()) lines(shipped, add);
        }
        stanzas(new File(root, STATE + "status.before-desktop"), false, p -> names.remove(p.get("Package")));
        return names;
    }

    private static String name(Map<String, String> p) {
        String arch = p.getOrDefault("Architecture", NATIVE);
        return p.get("Package") + (arch.equals(NATIVE) || arch.equals("all") ? "" : ":" + arch);
    }

    /** dpkg 꼴 파일의 문단마다 칸들을 준다 (이어지는 줄은 버린다). need 가 거짓이면 파일이 없어도 된다 */
    private static void stanzas(File f, boolean need, Consumer<Map<String, String>> to) throws IOException {
        if (!need && !f.isFile()) return;
        Map<String, String> now = new HashMap<>();
        Runnable end = () -> {
            if (now.containsKey("Package")) to.accept(now);
            now.clear();
        };
        lines(f, l -> {
            int i = l.indexOf(": ");
            if (l.isEmpty()) end.run();
            else if (i > 0 && l.charAt(0) != ' ') now.put(l.substring(0, i), l.substring(i + 2).trim());
        });
        end.run();
    }

    /** 설명 칸에 UTF-8 이 아닌 바이트가 있어도 읽히게 한 바이트씩 읽는다: 쓰는 칸은 모두 ASCII 다 */
    private static void lines(File f, Consumer<String> to) throws IOException {
        try (BufferedReader r = Files.newBufferedReader(f.toPath(), StandardCharsets.ISO_8859_1)) {
            for (String l; (l = r.readLine()) != null; ) to.accept(l);
        }
    }
}
