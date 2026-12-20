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
        MonitorCommands.add(cs, q.monitor());
        MediaCommands.add(cs, q.media(), settings);
        HomeCommands.add(cs, q.home());
        WorkCommands.add(cs, q.work());
    }
}
