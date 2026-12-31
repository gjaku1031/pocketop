package io.github.gjaku1031.pocketop.guest;

import java.util.List;

/**
 * 앱이 우분투를 쓸 때마다 스스로 맞추는 게스트 파일의 표. {@link GuestFiles} 의 목록(assets/rootfs.index)과 합친 것이 "앱의 파일" 이다.
 * 넣는 쪽은 자리를 따로 적지 않고 이 표를 돈다 (치울 것을 정하는 {@link RetiredFiles} 시험도 이 표를 본다).
 */
public final class GuestScripts {
    /**
     * 앱이 rootfs 에 까는 스크립트(나 데스크탑이 읽는 설정) 하나.
     *
     * @param asset 원본: 저장소 guest/assets/linux 의 이름 (assets/linux 로 묶인다)
     * @param at    rootfs 안 자리
     */
    public record Script(String asset, String at) { }

    /** 우분투를 쓸 때마다 ({@link LinuxRuntime#prepare}) */
    static final List<Script> BASE = List.of(
            new Script("pocketop-timezone", "usr/local/lib/pocketop/timezone.sh"),
            new Script("pocketop-open", "usr/local/bin/pocketop-open"),
            // 앱의 모든 기능에 닿는 명령줄 (ADR-0070, docs/COMMANDS.md): 앱의 command/CommandSocket 에 묻는다
            new Script("pocketop", "usr/local/bin/pocketop"),
            // 원격 통로 (docs/REMOTE.md): 사람이 pocketop remote open 으로 열 때 앱이 띄운다 (remote/AndroidRemote). 서버에는 위의 pocketop 을 놓는다
            new Script("pocketop-remote", "usr/local/lib/pocketop/pocketop-remote"),
            // 즐겨찾기 타일의 앱 목록·앱 열기·명령 (favourite/AndroidFavouritePort)
            new Script("pocketop-favourite.py", "usr/local/lib/pocketop/pocketop-favourite.py"),
            // AppImage 열기·목록·지우기 (ADR-0077, GuestAppImages). 데스크탑에서는 아래의 .desktop 이 부른다
            new Script("pocketop-appimage", "usr/local/bin/pocketop-appimage"));

    /** 컴포지터가 뜰 때마다 (gui/GuiService) */
    public static final List<Script> DESKTOP = List.of(
            new Script("pocketop-ime", "usr/local/bin/pocketop-ime"),
            // KDE Plasma: KWin 이 Pocketop 컴포지터(wayland-0) 위에 중첩되어 wayland-1 을 연다.
            // 사용자 조정: ~/.config/pocketop/desktop-no-gpu (있으면 GPU 대신 소프트웨어)
            new Script("pocketop-desktop.sh", "usr/local/bin/pocketop-desktop"),
            // pocketop-desktop.sh 가 부르는 도우미: heredoc 으로 넣지 않고 따로 두어 shellcheck·리뷰가 본다
            new Script("pocketop-browser.sh", "usr/local/bin/pocketop-browser"),
            new Script("pocketop-toggle.sh", "usr/local/bin/pocketop-toggle"),
            new Script("pocketop-plasmashell-keeper.sh", "usr/local/bin/pocketop-plasmashell-keeper"),
            // 화면 공유용 PipeWire: 지킴이가 띄운다. 소리는 pulseaudio 그대로 (ADR-0007)
            new Script("pocketop-screen-share.sh", "usr/local/bin/pocketop-screen-share"),
            new Script("pocketop-keyboard-layout.sh", "usr/local/bin/pocketop-keyboard-layout"),
            new Script("pocketop-kwin.sh", "usr/local/bin/pocketop-kwin"),
            // 폰 출력 (폰 화면을 데스크탑의 둘째 출력으로): KWin 의 둘째 출력을 켜고 끄고 배치를 앱에 알린다
            new Script("pocketop-phone-output.sh", "usr/local/bin/pocketop-phone-output"),
            // 파일 관리자와 xdg-open 이 AppImage 를 pocketop-appimage 로 열게: 파일 형식과 여는 프로그램
            new Script("pocketop-appimage.desktop", "usr/local/share/applications/pocketop-appimage.desktop"),
            new Script("pocketop-appimage.xml", "usr/local/share/mime/packages/pocketop-appimage.xml"),
            // 파일 관리자 옆 목록의 폰 폴더 ('우분투에서 폰 파일 쓰기', phonefiles/PhoneFiles)
            new Script("pocketop-phone-place.py", "usr/local/lib/pocketop/pocketop-phone-place.py"),
            // 클립보드 다리: Pocketop 합성기(wayland-0) ↔ 중첩 KWin(wayland-1). pocketop-desktop.sh 가 세션 autostart 로 띄운다
            new Script("pocketop-clip-bridge.py", "usr/local/bin/pocketop-clip-bridge"));

    /** 게스트 PulseAudio 의 설정 (gui/GuiService) */
    public static final String PULSE = "etc/pocketop/pulse.pa";

    /** 앱이 폰의 값으로 지어 쓰는 파일: 계정, 호스트 이름({@link LinuxRuntime#prepare}), 시간대({@link GuestTimeZone}), 소리 */
    static final List<String> WRITTEN = List.of("etc/passwd", "etc/group", "etc/hostname", "etc/droiddeck/hostname", "etc/timezone", "etc/localtime", PULSE);

    private GuestScripts() { }
}
