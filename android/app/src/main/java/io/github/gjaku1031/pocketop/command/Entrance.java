package io.github.gjaku1031.pocketop.command;

/**
 * 명령이 들어온 입구. 같은 명령 코어를 여러 입구가 부르고, 등급을 어떻게 볼지는 입구마다 다르다 ({@link Gate}).
 * 스프링에 견주면 같은 서비스를 부르는 컨트롤러가 여럿인 것: 웹 화면, REST, 관리 콘솔.
 */
public enum Entrance {
    /** 폰의 설정 화면에서 사람이 눌렀다. 사람이 폰 앞에 있으므로 등급을 보지 않는다 (위험한 일은 그래도 폰 모달의 '허용') */
    SCREEN,
    /** 게스트(폰 안 우분투)의 명령 {@code pocketop}: 소켓 {@code /run/pocketop/pocketop.sock} ({@link CommandSocket}) */
    GUEST,
    /**
     * 개발 컴퓨터의 adb 디버그 인텐트 {@code am start -n …/.PocketopDebug --es pocketop "<명령>"}. debug 빌드도 개발자 옵션을 켜야 한다 (사용자 12-20).
     * 그 입구(activity-alias)는 shell 만 가진 DUMP 권한을 걸어 폰의 다른 앱은 보내지 못한다 ({@code DebugCommands.door}).
     */
    ADB,
    /** 서버에서 원격 통로로 ({@code pocketop remote open <Host>}, docs/REMOTE.md): 통로 토큰을 보낸 서버의 명령줄. 허용 창의 머리글은 "서버 <Host>에서" */
    REMOTE
}
