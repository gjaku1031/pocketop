package io.github.gjaku1031.pocketop.guest;

/**
 * 데스크탑 팩(DroidDeck 의 KDE Plasma, {@link GuestManifest#DESKTOP})을 공식 base 로 만든 rootfs 에 풀 때의 규칙 (ADR-0024).
 * 팩은 DroidDeck 런타임 위에서 "더해지거나 바뀐 파일"만 담은 것이라 그대로 덮으면 우리 상태 파일이 런타임 것으로 바뀐다. 그래서
 *  - 이미 있는 파일은 덮지 않고 (TarExtract 의 keepExisting — dpkg 상태·계정 파일·1단계에서 깐 패키지가 지켜진다),
 *  - 합쳐야 하는 상태 파일과 패키지마다의 파일 목록은 {@link #ASIDE} 로 따로 꺼내 게스트의 pocketop-desktop-install 이 합치고,
 *  - Valve 자산과 그것을 가리키는 설정은 풀지 않는다 (Pocketop 의 기본 모양은 pocketop-desktop-install 이 Breeze 로 넣는다).
 */
public final class DesktopPack {
    private DesktopPack() { }

    /** 팩의 상태 파일을 따로 꺼내 두는 폴더 (rootfs 기준). 합친 뒤 pocketop-desktop-install 이 지운다 */
    public static final String ASIDE = "var/lib/pocketop/pack/";

    /**
     * 팩의 dpkg 파일 목록을 꺼내 두는 곳. 들이지 않는 패키지(돌지 않아 뺀 것, 사람이 지운 앱, 결정 104)의 파일을 desktop_pack.py 가
     * 이것대로 걷는다. 사람이 지우고 설정만 남은 패키지는 rootfs 의 목록이 설정 파일만 적고 있어 팩의 것이 따로 있어야 한다
     */
    static final String LISTS = ASIDE + "lists/";
    private static final String INFO = "var/lib/dpkg/info/";

    /** 따로 꺼내 합칠 파일: 팩 안 경로 → ASIDE 아래 이름 */
    private static final String[][] MERGED = {
            {"var/lib/dpkg/status", "status"},
            {"var/lib/dpkg/diversions", "diversions"},
            {"var/lib/dpkg/triggers/File", "triggers-File"},
            {"etc/passwd", "passwd"},
            {"etc/group", "group"},
            // 팩을 만든 런타임의 상태 (desktop_pack.py 가 런타임 패키지를 가려낼 때 쓴다). 다른 판의 팩을 다시 풀 때 이미 있는
            // 옛 판 것을 덮지 않으면, 새 런타임에 생긴 패키지(rc7 의 ibus 등)를 팩이 더한 것으로 잘못 보고 파일 목록 없이 상태에 넣는다
            {"usr/share/droiddeck/desktop/originals/var/lib/dpkg/status", "orig-status"},
    };

    /**
     * 풀지 않는 것. 끝이 / 면 그 폴더 아래 전부.
     * Valve 의 steamdeck-kde-presets 에서 온 것(Vapor 색·테마·모양 묶음·Konsole 프로필, Steam Deck 아이콘)과 Steam 아이콘·실행 항목,
     * 그리고 그것들을 기본값으로 가리키는 설정 파일 (팩의 usr/share/licenses/droiddeck-desktop/NOTICE 가 출처를 적어 둔다).
     */
    private static final String[] EXCLUDED = {
            "usr/share/plasma/look-and-feel/com.valve.vapor.desktop/",
            "usr/share/plasma/desktoptheme/Vapor/",
            "usr/share/color-schemes/Vapor.colors",
            "usr/share/konsole/Vapor.colorscheme",
            "usr/share/konsole/Vapor.profile",
            "usr/share/icons/hicolor/scalable/actions/steamdeck-gaming-return.svg",
            "usr/share/icons/hicolor/scalable/places/distributor-logo-steamdeck.svg",
            "usr/share/icons/hicolor/scalable/apps/steam.svg",
            "usr/share/applications/steamdeck-bigpicture.desktop",
            "usr/share/applications/steamdeck-steam.desktop",
            "usr/share/applications/droiddeck-return-gaming.desktop",
            "etc/xdg/kdeglobals",     // LookAndFeelPackage=com.valve.vapor.desktop, ColorScheme=Vapor
            "etc/xdg/plasmarc",       // Theme name=Vapor
            "etc/xdg/konsolerc",      // DefaultProfile=Vapor.profile
            "etc/xdg/kwinrulesrc",    // Steam 키보드 창 규칙
            // DroidDeck 로고가 든 배경과 글자 그림 (docs/third-party.md)
            "usr/share/wallpapers/DroidDeck/",
            "usr/share/droiddeck/fastfetch/logo.txt",
            // 작업 표시줄의 고정 아이콘을 Kate 하나로 바꾸는 Plasma 갱신 스크립트: 우분투 기본 그대로 둔다
            "usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/droiddeck-text-editor.js",
    };

    /**
     * 팩을 풀기 전에 {@link #ASIDE} 를 비운다: 지난번 풀기가 끊겨 남은 다른 판의 상태 파일(이번 팩에 없는 것)을
     * desktop_pack.py 가 이번 팩 것으로 합치지 않게. 우분투 트리 안이라 셸로 지운다 (F-30)
     *
     * @param root rootfs 최상단
     * @throws java.io.IOException 지우지 못했다
     */
    public static void clearAside(java.io.File root) throws java.io.IOException {
        Trees.removeTree(new java.io.File(root, ASIDE));
    }

    public static final TarExtract.Rule RULE = (path, dir) -> {
        for (String[] m : MERGED) if (path.equals(m[0])) return ASIDE + m[1];
        if (!dir && path.startsWith(INFO) && path.endsWith(".list") && path.indexOf('/', INFO.length()) < 0)
            return LISTS + path.substring(INFO.length());
        for (String x : EXCLUDED) {
            if (x.endsWith("/") ? (path.startsWith(x) || path.equals(x.substring(0, x.length() - 1))) : path.equals(x)) return null;
        }
        return path;
    };
}
