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
            new Script("pocketop-favourite.py", "usr/local/lib/pocketop/pocketop-favourite.py"));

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
