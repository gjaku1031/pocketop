package io.github.gjaku1031.pocketop.backup;

import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 지금 판(hook)의 우분투에서 무엇이 새 우분투에서도 쓸모 있는지의 규칙과, 새 앱의 백업에 담을 것의 규칙({@link #backsUp}). 경로는 그 우분투의 절대 경로다.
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

    /** 까는 동안이나 켤 때 저절로 생기는 지금 판의 /etc 의 것과, 새 우분투가 제 것을 가진 것 */
    private static final Set<String> MADE_ETC = Set.of("passwd", "passwd-", "group", "group-", "shadow", "shadow-", "gshadow", "gshadow-", "subuid", "subuid-",
            "subgid", "subgid-", ".pwd.lock", ".updated", "machine-id", "hostname", "resolv.conf", "timezone", "localtime", "mtab", "adjtime",
            "ld.so.cache", "locale.gen", "locale.conf", "default/locale", "ca-certificates.conf", "ca-certificates.conf.dpkg-old", "bash.bashrc",
            "nsswitch.conf", "papersize", "shells", "mailcap", "vconsole.conf", "xdg/plasmarc", "xdg/kwinrc", "xdg/kwinrulesrc", "xdg/konsolerc", "xdg/kdeglobals", "xdg/kded5rc",
            "profile.d/im-config_wayland.sh", "cups/subscriptions.conf", "cups/subscriptions.conf.O", "udev/hwdb.bin", "aliases.db", "printcap",
            "security/opasswd", "cloud/build.info", "gprofng.rc", "update-motd.d/60-unminimize", "default/google-chrome");
    private static final List<String> MADE_ETC_DIRS = List.of("alternatives/", "ssl/certs/", "dpkg/", "systemd/system/", "systemd/user/", "rc0.d/", "rc1.d/", "rc2.d/",
            "rc3.d/", "rc4.d/", "rc5.d/", "rc6.d/", "rcS.d/", "pam.d/common-", "gtk-2.0/", "gtk-3.0/", "xml/", "sgml/", "dconf/", "fonts/conf.d/", "java/", "console-setup/cached_",
            "perl/", "python3", "emacs/", "vim/", "pulse/", "pipewire/", "ld.so.conf.d/", ".java/");
    /**
     * 새 우분투가 스스로 만들고 고치는 /etc 의 것: 사람이 고친 줄이 섞여 있어도 알 수 없고, 다른 우분투에 넣으면 계정이나 켜기가 깨진다. 담지 않고 결과에서
     * 말한다 (import_r_system_again). 우리가 놓은 파일은 여기 없다: 그대로인 것은 우분투의 pocketop-home 이 본과 견줘 뺀다.
     */
    private static final Set<String> SELF_ETC = Set.of("passwd", "passwd-", "group", "group-", "shadow", "shadow-", "gshadow", "gshadow-", "subuid", "subuid-",
            "subgid", "subgid-", ".pwd.lock", ".updated", "machine-id", "hostname", "resolv.conf", "timezone", "localtime", "mtab", "adjtime", "ld.so.cache",
            "locale.gen", "locale.conf", "default/locale", "vconsole.conf", "ca-certificates.conf", "ca-certificates.conf.dpkg-old", "nsswitch.conf", "shells", "mailcap",
            "aliases.db", "printcap", "cups/subscriptions.conf", "cups/subscriptions.conf.O", "udev/hwdb.bin", "security/opasswd", "cloud/build.info",
            "update-motd.d/60-unminimize", "python3/debian_config", "dpkg/dpkg.cfg.d/excludes", "dpkg/dpkg.cfg.d/pocketop-lang");
    private static final List<String> SELF_ETC_DIRS = List.of("alternatives/", "ssl/certs/", "pam.d/common-", "xml/", "sgml/", "console-setup/cached_", ".java/");
    /** 까는 쪽이 만들지만 사람이 줄을 더하는 것. 내용을 봐야 안다 ({@link #asMade}) */
    private static final Set<String> LINES = Set.of("/etc/hosts", "/etc/fstab", "/etc/environment", "/etc/modules");
    private static final String APPARMOR_LOCAL = "/etc/apparmor.d/local/";
    /** 까는 쪽이 hosts 에 적는 이름: 우분투의 것과 이 컴퓨터의 이름 (두 판이 같다) */
    private static final Set<String> OWN_HOSTS = Set.of("localhost", "pocketop", "ip6-localhost", "ip6-loopback", "ip6-localnet", "ip6-mcastprefix", "ip6-allnodes", "ip6-allrouters");
    private static final String OWN_PATH = "PATH=\"/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/usr/games:/usr/local/games:/snap/bin\"";
    /** 꾸러미가 까는 스크립트로 베껴 놓는 파일의 본: 이것과 같으면 사람이 고친 것이 아니다. 게스트의 pocketop-home 에도 같은 목록이 있다 */
    static final List<String> TEMPLATES = List.of("/usr/share/base-files/", "/usr/share/readline/inputrc", "/usr/share/libc-bin/nsswitch.conf");
    /** 이름에 Pocketop 이 없는 우리 것. 앞의 것은 명령을 가로채는 감싸개다 */
    private static final Set<String> OUR_LOCAL = Set.of("/usr/local/bin/sudo", "/usr/local/bin/pkexec", "/usr/local/bin/wine", "/usr/local/sbin/apt", "/usr/local/sbin/apt-get", "/usr/local/man");
    private static final List<String> OUR_LOCAL_DIRS = List.of("/usr/local/lib/dd-turnip", "/usr/local/share/vulkan/", "/usr/local/lib/sysusers.d/", "/usr/local/share/mime/");
    /** 우리 이름으로 시작하는 것만: 사람이 지은 my-pocketop-helper 는 사람의 것이다 */
    private static final Pattern OUR_NAME = Pattern.compile("(?i)/(?:\\d+-?|zz-|lib)?(?:pocketop|droiddeck)|/deck-");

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
        if (!placeOfTheirs(path) || source(path) || OUR_NAME.matcher(path).find() || OUR_LOCAL.contains(path)) return false;
        for (String d : OUR_LOCAL_DIRS) if (path.startsWith(d)) return false;
        return !in(path, MADE_ETC, MADE_ETC_DIRS);
    }

    private static boolean placeOfTheirs(String path) {
        boolean under = false;
        for (String k : KEEP) under |= path.startsWith(k + "/");
        return under && inHome(path) == null && !path.startsWith("/root/.cache/");
    }

    /** /etc 아래의 이 이름들이나 이 앞글들인가 */
    private static boolean in(String path, Set<String> names, List<String> starts) {
        if (!path.startsWith("/etc/")) return false;
        String e = path.substring(5);
        if (names.contains(e)) return true;
        for (String d : starts) if (e.startsWith(d)) return true;
        return false;
    }

    /** apt 저장소와 그 키. 모아 두지 않고 {@link AptSource} 가 읽어 다시 더한다 */
    static boolean source(String path) {
        return path.startsWith("/etc/apt/sources.list") || path.startsWith("/etc/apt/trusted.gpg") || path.startsWith("/etc/apt/keyrings/") || path.startsWith("/usr/share/keyrings/");
    }

    /** 내용을 봐야 사람의 것인지 아는 파일인가 */
    static boolean hasLines(String path) { return LINES.contains(path) || path.startsWith(APPARMOR_LOCAL); }

    /**
     * {@link #hasLines} 의 파일이 까는 쪽이 만든 그대로인가: 주석과 빈 줄, hosts 의 제 이름, environment 의 기본 PATH 를 빼면 아무 줄도 없다.
     *
     * @param text 파일의 글
     */
    static boolean asMade(String path, String text) {
        for (String line : text.split("\n")) {
            String l = line.replaceFirst("#.*", "").trim();
            if (l.isEmpty() || path.equals("/etc/environment") && l.equals(OWN_PATH)) continue;
            List<String> words = List.of(l.split("\\s+"));
            if (!path.equals("/etc/hosts") || !OWN_HOSTS.containsAll(words.subList(1, words.size()))) return false;
        }
        return true;
    }

    static boolean template(String path) {
        for (String t : TEMPLATES) if (path.equals(t) || t.endsWith("/") && path.startsWith(t)) return true;
        return false;
    }

    /**
     * 새 앱의 백업에 담을 것인지. 우분투의 {@code pocketop-home candidates} 가 꾸러미의 것과 우리가 놓은 것을 이미 뺐으므로, 스스로 바뀌는 것만 더 뺀다.
     * 지금 판의 목록은 쓰지 않는다: 거기서는 까는 스크립트의 것이던 자리(유닛, PipeWire, dconf)가 새 우분투에서는 사람의 것이다.
     */
    static boolean backsUp(String path) {
        return (placeOfTheirs(path) || source(path)) && !path.equals("/usr/local/man") && !in(path, SELF_ETC, SELF_ETC_DIRS);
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
