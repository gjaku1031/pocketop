package io.github.gjaku1031.pocketop.command;

/**
 * 폰 화면의 기능에 닿는 명령들의 포트 묶음 (ADR-0070 결정 2): 모니터·홈·카메라와 마이크·진행 중인 일.
 * {@link CommandCatalog.Ports} 에 칸 하나로 들어간다. 문서를 만들 때는 모두 null 이어도 된다.
 * @param monitor 데스크톱·스트리밍·터미널·잡기·타일
 * @param media   카메라·마이크·소리
 * @param home    즐겨찾기·알림·모양·주소 열기
 * @param work    진행 중인 일·Wine 상태·화면 찍기
 */
public record ScreenPorts(MonitorCommands.Port monitor, MediaCommands.Port media, HomeCommands.Port home, WorkCommands.Port work) {
    /** @return 모든 칸이 null 인 묶음 (문서 만들기) */
    public static ScreenPorts none() { return new ScreenPorts(null, null, null, null); }

    /**
     * 이 묶음의 명령을 넣는다.
     * @param cs       채울 명령 코어
     * @param p        포트들 (null 이면 {@link #none})
     * @param settings 설정 저장소: 카메라·마이크 켜기가 폰 화면의 고르기와 같은 열쇠를 쓴다
     */
    static void add(Commands cs, ScreenPorts p, SettingsCommands.Port settings) {
        ScreenPorts q = p == null ? none() : p;
        java.util.Set<String> before = new java.util.HashSet<>();
        for (Command c : cs.all()) before.add(c.name);
        MonitorCommands.add(cs, q.monitor());
        MediaCommands.add(cs, q.media(), settings);
        HomeCommands.add(cs, q.home());
        WorkCommands.add(cs, q.work());
        for (Command c : cs.all()) {
            if (before.contains(c.name)) continue;
            if (!SERVER_OK.contains(c.cli())) c.phoneOnly();
            if (TAKES_SCREEN.contains(c.cli())) c.takesScreen();
        }
    }

    /**
     * 이 묶음에서 원격 통로(서버)로 불러도 되는 명령: 허용 목록이다 (보안 리뷰 cmd-more R2). 여기 없는 새 명령은 저절로 폰에서만({@link Command#phoneOnly}).
     * 읽기(폰의 기록인 알림 목록은 빼고)와, 끄기·되돌리기처럼 사람의 것을 빼앗거나 남기지 않는 동작만 둔다.
     * 셸을 돌리는 타일 누르기, 주소 열기, 알림 기록, 화면·입력을 빼앗거나 일을 잃게 하는 것(데스크톱 끄기·터미널·잡기·종료)은 서버에서 안 된다 (docs/REMOTE.md).
     */
    static final java.util.Set<String> SERVER_OK = java.util.Set.of(
            "capture status", "tile list", "monitor status", "camera status", "mic status", "audio status", "job list", "wine status",
            "desktop open", "stream open", "stream close", "terminal close", "camera off", "mic off", "audio use", "audio volume", "side", "job stop");

    /** 폰 화면이나 모니터·입력을 빼앗는 명령: 화면 밖 입구마다 되풀이 한도 ({@link Command#takesScreen}, {@link ScreenTakeLimit}) */
    static final java.util.Set<String> TAKES_SCREEN = java.util.Set.of(
            "desktop open", "desktop close", "stream open", "terminal open", "capture mouse", "capture keyboard", "quit", "tile press", "open");
}
