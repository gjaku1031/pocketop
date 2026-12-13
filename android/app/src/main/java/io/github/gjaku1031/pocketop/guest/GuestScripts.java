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
            new Script("deck-timezone", "usr/local/lib/deck/timezone.sh"),
            new Script("deck-open", "usr/local/bin/deck-open"),
            new Script("deck-mcp", "usr/local/bin/deck-mcp"),
            new Script("pocketop-ext", "usr/local/bin/pocketop-ext"),
            // 즐겨찾기 타일의 앱 목록·앱 열기·명령 (#157, favourite/AndroidFavouritePort)
            new Script("pocketop-favourite.py", "usr/local/lib/deck/pocketop-favourite.py"),
            // 상단 바 Claude 사용량 (원본 tools/usage/claude-usage-store.py, usage/GuestClaudeUsage)
            new Script("deck-claude-usage", "usr/local/lib/deck/claude-usage-store.py"));

    /**
     * 머신 붙기(herdr): 앱이 준비해 주던 홈에서만 우분투를 쓸 때마다 ({@link HerdrHome}, #144). 다른 홈에서는 우리가 넣은 것을 치운다.
     * 새 우분투에서는 앱의 파일이 아니라서 확장이 같은 자리(명령 herdr)를 쓸 수 있다
     */
    static final List<Script> HERDR = List.of(
            // 모니터의 herdr TUI (#334): 껍데기와, 정적 herdr 가 훅 없이 부르는 ssh
            new Script("deck-herdr", "usr/local/bin/deck-herdr"),
            new Script("deck-herdr-ssh", "usr/local/lib/deck/herdr-bin/ssh"),
            // herdr 알림(OSC 9·99)을 빼내 Deck(@pocketop-alert)으로 보내는 pty 거르개: deck-herdr 가 herdr TUI 를 감싼다 (#412)
            new Script("deck-herdr-pty", "usr/local/lib/deck/herdr-pty"),
            // 폰 우분투에서 `herdr` 를 그대로 쳐도 되게: 같은 껍데기를 herdr 이름으로 (인자를 그대로 넘긴다), 로컬 세션의 패널 셸 (12-05 실기)
            new Script("deck-herdr", "usr/local/bin/herdr"),
            new Script("deck-herdr-shell", "usr/local/lib/deck/herdr-bin/bash"),
            // herdr 패널 링크 Ctrl+클릭 → 게스트 deck-open → 모니터의 게스트 Chrome 새 탭 (#332, #355)
            new Script("deck-herdr-open", "usr/local/lib/deck/herdr-bin/xdg-open"),
            // 셸이 뜰 때마다 ~/.ssh/config 의 Host 이름마다 alias (~/.bashrc 의 Deck 블록이 읽는다, herdr/HerdrGuestText.ALIASES)
            new Script("deck-herdr-aliases", "usr/local/lib/deck/herdr-aliases.sh"));

    /** 컴포지터가 뜰 때마다 (gui/GuiService) */
    public static final List<Script> DESKTOP = List.of(
            // Chrome 을 깐 사람에게만 쓰인다: deck-desktop.sh 가 google-chrome.desktop 을 이것으로 바꾼다. Chrome 플래그·GPU 환경을 한곳에.
            // 사용자 조정: ~/.config/deck/chrome-flags (추가 플래그), ~/.config/deck/no-gpu (있으면 GPU 끔)
            new Script("deck-chrome.sh", "usr/local/bin/deck-chrome"),
            new Script("deck-ime", "usr/local/bin/deck-ime"),
            // KDE Plasma: KWin 이 Deck 컴포지터(wayland-0) 위에 중첩되어 wayland-1 을 연다.
            // 사용자 조정: ~/.config/deck/desktop-no-gpu (있으면 GPU 대신 소프트웨어)
            new Script("deck-desktop.sh", "usr/local/bin/deck-desktop"),
            // deck-desktop.sh 가 부르는 도우미: heredoc 으로 넣지 않고 따로 두어 shellcheck·리뷰가 본다 (#211)
            new Script("deck-browser.sh", "usr/local/bin/deck-browser"),
            new Script("deck-toggle.sh", "usr/local/bin/deck-toggle"),
            new Script("deck-plasmashell-keeper.sh", "usr/local/bin/deck-plasmashell-keeper"),
            new Script("deck-desktop-tweaks.sh", "usr/local/bin/deck-desktop-tweaks"),
            new Script("deck-keyboard-layout.sh", "usr/local/bin/deck-keyboard-layout"),
            new Script("deck-kwin.sh", "usr/local/bin/deck-kwin"),
            // 클립보드 다리 (#87): Deck 합성기(wayland-0) ↔ 중첩 KWin(wayland-1). deck-desktop.sh 가 세션 autostart 로 띄운다
            new Script("deck-clip-bridge.py", "usr/local/bin/deck-clip-bridge"),
            // 두 벌로 저장된 배치 고치기 (pocketop #47): deck-desktop-tweaks.sh 가 plasmashell 전에 한 번 부른다
            new Script("deck-layout-dedupe.py", "usr/local/bin/deck-layout-dedupe"));

    /** 데스크탑 위 막대 위젯이 FontLoader 로 읽는 화면 틀 글꼴 자리 (#421, 위젯 main.qml 과 같아야 한다) */
    static final String FONTS = "usr/local/share/deck/fonts";
    static final List<String> FONT_FILES = List.of("Pretendard-Regular.otf", "Pretendard-Medium.otf", "Pretendard-Bold.otf");

    /** 게스트 PulseAudio 의 설정 (gui/GuiService) */
    public static final String PULSE = "etc/deck/pulse.pa";

    /** 앱이 폰의 값으로 지어 쓰는 파일: 계정, 호스트 이름({@link LinuxRuntime#prepare}), 시간대({@link GuestTimeZone}), 소리 */
    static final List<String> WRITTEN = List.of("etc/passwd", "etc/group", "etc/hostname", "etc/droiddeck/hostname", "etc/timezone", "etc/localtime", PULSE);

    private GuestScripts() { }
}
