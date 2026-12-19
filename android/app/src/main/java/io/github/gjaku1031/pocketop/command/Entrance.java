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
     * 개발 컴퓨터의 adb 디버그 인텐트 {@code --es pocketop "<명령>"}. debug 빌드도 개발자 옵션을 켜야 한다 (사용자 12-20).
     * 받는 곳이 런처 화면(exported {@code PocketopActivity})이라 폰의 다른 앱도 같은 인텐트를 보낼 수 있다: 다른 입구와 같은
     * {@link Gate} 와 폰 허용을 지난다. 보낸 쪽을 가리는 입구(ContentProvider·권한)로 옮기는 일은 남아 있다 (리뷰 R3).
     */
    ADB,
    /** 게스트의 MCP 서버 (걷어낼 때까지 나란히 둔다) */
    MCP
}
