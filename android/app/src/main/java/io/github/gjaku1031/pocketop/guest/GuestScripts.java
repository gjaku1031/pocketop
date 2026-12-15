package io.github.gjaku1031.pocketop.guest;

import java.util.List;

/**
 * 앱이 우분투를 쓸 때마다 스스로 맞추는 게스트 파일의 표. {@link GuestFiles} 의 목록(assets/rootfs.index)과 합친 것이 "앱의 파일" 이고,
 * 확장은 그 경로를 선언하지 못한다 (규격 6장, {@link GuestFiles#writeOwned}). 그래서 넣는 쪽은 자리를 따로 적지 않고 이 표를 돈다.
 */
public final class GuestScripts {
    /**
     * @param asset 원본: 저장소 guest/assets/linux 의 이름 (assets/linux 로 묶인다)
     * @param at    rootfs 안 자리
     */
    public record Script(String asset, String at) { }

    /** 우분투를 쓸 때마다 ({@link LinuxRuntime#prepare}) */
    static final List<Script> BASE = List.of(
            new Script("pocketop-timezone", "usr/local/lib/pocketop/timezone.sh"),
            new Script("pocketop-open", "usr/local/bin/pocketop-open"),
            new Script("pocketop-mcp", "usr/local/bin/pocketop-mcp"),
            new Script("pocketop-ext", "usr/local/bin/pocketop-ext"),
            // 즐겨찾기 타일의 앱 목록·앱 열기·명령 (#157, favourite/AndroidFavouritePort)
            new Script("pocketop-favourite.py", "usr/local/lib/pocketop/pocketop-favourite.py"),
            // 상단 바 Claude 사용량 (원본 tools/usage/claude-usage-store.py, usage/GuestClaudeUsage)
            new Script("pocketop-claude-usage", "usr/local/lib/pocketop/claude-usage-store.py"));

    /**
     * 머신 붙기(herdr): 앱이 준비해 주던 홈에서만 우분투를 쓸 때마다 ({@link HerdrHome}, #144). 다른 홈에서는 우리가 넣은 것을 치운다.
     * 새 우분투에서는 앱의 파일이 아니라서 확장이 같은 자리(명령 herdr)를 쓸 수 있다
     */
    static final List<Script> HERDR = List.of(
            // 모니터의 herdr TUI (#334): 껍데기와, 정적 herdr 가 훅 없이 부르는 ssh
            new Script("pocketop-herdr", "usr/local/bin/pocketop-herdr"),
            new Script("pocketop-herdr-ssh", "usr/local/lib/pocketop/herdr-bin/ssh"),
            // herdr 알림(OSC 9·99)을 빼내 Pocketop(@pocketop-alert)으로 보내는 pty 거르개: pocketop-herdr 가 herdr TUI 를 감싼다 (#412)
            new Script("pocketop-herdr-pty", "usr/local/lib/pocketop/herdr-pty"),
            // 폰 우분투에서 `herdr` 를 그대로 쳐도 되게: 같은 껍데기를 herdr 이름으로 (인자를 그대로 넘긴다), 로컬 세션의 패널 셸 (12-05 실기)
            new Script("pocketop-herdr", "usr/local/bin/herdr"),
            new Script("pocketop-herdr-shell", "usr/local/lib/pocketop/herdr-bin/bash"),
            // herdr 패널 링크 Ctrl+클릭 → 게스트 pocketop-open → 모니터의 게스트 Chrome 새 탭 (#332, #355)
            new Script("pocketop-herdr-open", "usr/local/lib/pocketop/herdr-bin/xdg-open"),
            // 셸이 뜰 때마다 ~/.ssh/config 의 Host 이름마다 alias (~/.bashrc 의 Pocketop 블록이 읽는다, herdr/HerdrGuestText.ALIASES)
            new Script("pocketop-herdr-aliases", "usr/local/lib/pocketop/herdr-aliases.sh"));

    /** 컴포지터가 뜰 때마다 (gui/GuiService) */
    public static final List<Script> DESKTOP = List.of(
            // Chrome 을 깐 사람에게만 쓰인다: pocketop-desktop.sh 가 google-chrome.desktop 을 이것으로 바꾼다. Chrome 플래그·GPU 환경을 한곳에.
            // 사용자 조정: ~/.config/pocketop/chrome-flags (추가 플래그), ~/.config/pocketop/no-gpu (있으면 GPU 끔)
            new Script("pocketop-chrome.sh", "usr/local/bin/pocketop-chrome"),
            new Script("pocketop-ime", "usr/local/bin/pocketop-ime"),
            // KDE Plasma: KWin 이 Pocketop 컴포지터(wayland-0) 위에 중첩되어 wayland-1 을 연다.
            // 사용자 조정: ~/.config/pocketop/desktop-no-gpu (있으면 GPU 대신 소프트웨어)
            new Script("pocketop-desktop.sh", "usr/local/bin/pocketop-desktop"),
            // pocketop-desktop.sh 가 부르는 도우미: heredoc 으로 넣지 않고 따로 두어 shellcheck·리뷰가 본다 (#211)
            new Script("pocketop-browser.sh", "usr/local/bin/pocketop-browser"),
            new Script("pocketop-toggle.sh", "usr/local/bin/pocketop-toggle"),
            new Script("pocketop-plasmashell-keeper.sh", "usr/local/bin/pocketop-plasmashell-keeper"),
            new Script("pocketop-desktop-tweaks.sh", "usr/local/bin/pocketop-desktop-tweaks"),
            new Script("pocketop-keyboard-layout.sh", "usr/local/bin/pocketop-keyboard-layout"),
            new Script("pocketop-kwin.sh", "usr/local/bin/pocketop-kwin"),
            // 클립보드 다리 (#87): Pocketop 합성기(wayland-0) ↔ 중첩 KWin(wayland-1). pocketop-desktop.sh 가 세션 autostart 로 띄운다
            new Script("pocketop-clip-bridge.py", "usr/local/bin/pocketop-clip-bridge"),
            // 두 벌로 저장된 배치 고치기 (pocketop #47): pocketop-desktop-tweaks.sh 가 plasmashell 전에 한 번 부른다
            new Script("pocketop-layout-dedupe.py", "usr/local/bin/pocketop-layout-dedupe"));

    /** 데스크탑 위 막대 위젯이 FontLoader 로 읽는 화면 틀 글꼴 자리 (#421, 위젯 main.qml 과 같아야 한다) */
    static final String FONTS = "usr/local/share/pocketop/fonts";
    static final List<String> FONT_FILES = List.of("Pretendard-Regular.otf", "Pretendard-Medium.otf", "Pretendard-Bold.otf");

    /** 게스트 PulseAudio 의 설정 (gui/GuiService) */
    public static final String PULSE = "etc/pocketop/pulse.pa";

    /** 앱이 폰의 값으로 지어 쓰는 파일: 계정, 호스트 이름({@link LinuxRuntime#prepare}), 시간대({@link GuestTimeZone}), 소리 */
    static final List<String> WRITTEN = List.of("etc/passwd", "etc/group", "etc/hostname", "etc/droiddeck/hostname", "etc/timezone", "etc/localtime", PULSE);

    private GuestScripts() { }
}
