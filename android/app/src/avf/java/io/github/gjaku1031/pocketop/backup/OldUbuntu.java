package io.github.gjaku1031.pocketop.backup;

import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 지금 판(hook)의 우분투에서 무엇이 새 우분투에서도 쓸모 있는지의 규칙. 경로는 그 우분투의 절대 경로다.
 * <ul>
 * <li>홈은 옮긴다. 훅과 폰 GPU 에 맞춘 우리 설정, 다시 만들어지는 것, 죽은 프로그램의 잠금만 뺀다.</li>
 * <li>{@link #KEEP} 아래에서 사람이 두거나 고친 것은 제자리에 넣지 않고 홈의 폴더 하나에 모은다: 새 우분투를 깨뜨릴 수 있지만 말없이 버리면 잃는다.</li>
 * <li>나머지(훅, 드라이버, 고친 꾸러미)는 버린다.</li>
 * </ul>
 */
final class OldUbuntu {
    static final String HOME = "/home/ubuntu";
    /** 사람의 것이 섞여 있을 수 있는 자리. 꾸러미의 것과 우리 것은 {@link ImportReader} 가 뺀다 */
    private static final List<String> KEEP = List.of("/etc", "/usr/local", "/opt", "/root", "/srv", "/var/spool/cron/crontabs", "/home");

    /** 홈에서 빼는 것. "/" 로 끝나면 그 폴더와 안의 모두 */
    private static final List<String> HOME_DROP = List.of(".cache/", ".config/kwinoutputconfig.json",
            ".config/autostart/pocketop-plasmashell-keeper.desktop");
    /** 우리 스위치의 폴더. 사람이 고른 자판 배열을 적은 표시만 새 앱도 같은 뜻으로 읽는다 (pocketop-keyboard-layout) */
    private static final String OUR_CONFIG = ".config/pocketop", KEYBOARD_MARK = OUR_CONFIG + "/keyboard-layout";
    /** Chrome 계열의 잠금. 안에 컴퓨터 이름이 있어 남으면 다른 컴퓨터가 쓰는 중으로 안다 */
    private static final Set<String> LOCKS = Set.of("SingletonLock", "SingletonCookie", "SingletonSocket");
    /** pulseaudio 가 {@code /tmp} 를 가리키게 만든 링크 */
    private static final Pattern PULSE_RUNTIME = Pattern.compile("\\.config/pulse/[^/]+-runtime");
    /** 지금 판의 pocketop-desktop-light 가 홈에서 가린 자동 시작. 새 앱은 /run 에서 가린다 */
    private static final Pattern HIDDEN_START = Pattern.compile("\\.config/autostart/(org\\.kde\\.discover\\.notifier|org\\.kde\\.kdeconnect\\.daemon"
            + "|geoclue-demo-agent|kup-daemon|org\\.kde\\.kunifiedpush-distributor|snap-userd-autostart|baloo_file|kaccess|orca-autostart)\\.desktop");

    /** 까는 동안이나 켤 때 저절로 생기는 /etc 의 것과, 새 우분투가 제 것을 가진 것 */
    private static final Set<String> MADE_ETC = Set.of("passwd", "passwd-", "group", "group-", "shadow", "shadow-", "gshadow", "gshadow-", "subuid", "subuid-",
            "subgid", "subgid-", ".pwd.lock", ".updated", "machine-id", "hostname", "hosts", "resolv.conf", "timezone", "localtime", "mtab", "fstab", "adjtime",
            "ld.so.cache", "locale.gen", "locale.conf", "default/locale", "environment", "ca-certificates.conf", "ca-certificates.conf.dpkg-old", "bash.bashrc",
            "nsswitch.conf", "papersize", "shells", "mailcap", "vconsole.conf", "xdg/plasmarc", "xdg/kwinrc", "xdg/kwinrulesrc", "xdg/konsolerc", "xdg/kdeglobals", "xdg/kded5rc",
            "profile.d/im-config_wayland.sh", "cups/subscriptions.conf", "cups/subscriptions.conf.O", "udev/hwdb.bin", "aliases.db", "printcap",
            "security/opasswd", "cloud/build.info", "modules", "gprofng.rc", "update-motd.d/60-unminimize", "default/google-chrome");
    private static final List<String> MADE_ETC_DIRS = List.of("apt/", "alternatives/", "ssl/certs/", "dpkg/", "systemd/system/", "systemd/user/", "rc0.d/", "rc1.d/", "rc2.d/",
            "rc3.d/", "rc4.d/", "rc5.d/", "rc6.d/", "rcS.d/", "pam.d/common-", "gtk-2.0/", "gtk-3.0/", "xml/", "sgml/", "dconf/", "fonts/conf.d/", "java/", "console-setup/cached_",
            "perl/", "python3", "emacs/", "vim/", "pulse/", "pipewire/", "ld.so.conf.d/", "apparmor.d/local/", ".java/");
    /** 꾸러미가 까는 스크립트로 베껴 놓는 파일의 본: 이것과 같으면 사람이 고친 것이 아니다. 게스트의 pocketop-home 에도 같은 목록이 있다 */
    private static final List<String> TEMPLATES = List.of("/usr/share/base-files/", "/usr/share/readline/inputrc", "/usr/share/libc-bin/nsswitch.conf");
    /** 이름에 Pocketop 이 없는 우리 것. 앞의 것은 명령을 가로채는 감싸개다 */
    private static final Set<String> OUR_LOCAL = Set.of("/usr/local/bin/sudo", "/usr/local/bin/pkexec", "/usr/local/bin/wine", "/usr/local/sbin/apt", "/usr/local/sbin/apt-get", "/usr/local/man");
    private static final List<String> OUR_LOCAL_DIRS = List.of("/usr/local/lib/dd-turnip", "/usr/local/share/vulkan/", "/usr/local/lib/sysusers.d/", "/usr/local/share/mime/");
    private static final Pattern OUR_NAME = Pattern.compile("(?i)pocketop|droiddeck|/deck-");

    private OldUbuntu() { }

    /** 홈 기준의 자리 (홈 자체는 빈 글). 홈의 것이 아니면 null */
    static String inHome(String path) {
        return path.equals(HOME) ? "" : path.startsWith(HOME + "/") ? path.substring(HOME.length() + 1) : null;
    }

    /** 홈에서 옮길 것인지. 내용을 봐야 아는 것은 {@link #hiddenStart} */
    static boolean homeMoves(String rel) {
        for (String d : HOME_DROP) if (rel.equals(d) || d.endsWith("/") && (rel + "/").startsWith(d)) return false;
        if (rel.startsWith(OUR_CONFIG + "/")) return rel.equals(KEYBOARD_MARK);
        return !LOCKS.contains(rel.substring(rel.lastIndexOf('/') + 1)) && !PULSE_RUNTIME.matcher(rel).matches();
    }

    /** 우리가 만든 가림 파일의 내용. 그 자리의 파일이 아니면 null: 내용까지 같을 때만 우리 것이다 (사람이 고친 것은 옮긴다) */
    static String hiddenStart(String rel) {
        Matcher m = HIDDEN_START.matcher(rel);
        return m.matches() ? "[Desktop Entry]\nType=Application\nName=" + m.group(1) + "\nHidden=true\n" : null;
    }

    /** 홈 밖이지만 사람의 것일 수 있는 자리. 꾸러미의 것인지는 아직 모른다 */
    static boolean mayKeep(String path) {
        boolean under = false;
        for (String k : KEEP) under |= path.startsWith(k + "/");
        if (!under || inHome(path) != null || OUR_NAME.matcher(path).find() || OUR_LOCAL.contains(path)) return false;
        for (String d : OUR_LOCAL_DIRS) if (path.startsWith(d)) return false;
        if (path.startsWith("/root/.cache/")) return false;
        if (!path.startsWith("/etc/")) return true;
        String e = path.substring(5);
        if (MADE_ETC.contains(e)) return false;
        for (String d : MADE_ETC_DIRS) if (e.startsWith(d)) return false;
        return true;
    }

    static boolean template(String path) {
        for (String t : TEMPLATES) if (path.equals(t) || t.endsWith("/") && path.startsWith(t)) return true;
        return false;
    }

    /**
     * 새 앱의 백업에 담을 것인지 (홈 밖에서 꾸러미의 것이 아니거나 고친 것 가운데). 저장소와 키는 옮기는 쪽이 읽고, 사람의 systemd 유닛은
     * 새 우분투에서는 정말 도는 것이라 담는다: 지금 판에는 systemd 가 없어 거기 있는 것이 모두 까는 스크립트의 것이었다.
     */
    static boolean backsUp(String path) {
        if (OUR_NAME.matcher(path).find()) return false;
        return mayKeep(path) || path.startsWith("/etc/apt/") || path.startsWith("/usr/share/keyrings/") || path.startsWith("/etc/systemd/system/") || path.startsWith("/etc/systemd/user/");
    }

    /**
     * 링크의 대상. 훅은 절대 링크를 앱 폴더의 진짜 경로로 만들고, 떼지 못한 것이 백업에 남아 있을 수 있다 ({@link Relocation} 과 반대로 뗀다).
     *
     * @param pkg 백업을 만든 앱. 모르면 null
     */
    static String link(String target, String pkg) {
        if (pkg == null || !target.startsWith("/")) return target;
        Matcher m = Pattern.compile("/(?:data/data|data/user/\\d+|mnt/expand/[^/]+/user/\\d+)/" + Pattern.quote(pkg) + "/files/linuxfs(/.*)?", Pattern.DOTALL).matcher(target);
        return !m.matches() ? target : m.group(1) == null ? "/" : m.group(1);
    }
}
