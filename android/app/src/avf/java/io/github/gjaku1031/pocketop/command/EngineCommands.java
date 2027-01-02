package io.github.gjaku1031.pocketop.command;

/** avf 판에만 있는 명령. 카드마다 제 파일에 선언하고 여기서 한 줄로 부른다. 지금 판의 짝은 {@code src/hook} 에 있다 */
final class EngineCommands {
    private EngineCommands() { }

    /**
     * 이 판의 명령을 넣는다.
     *
     * @param cs   넣을 명령 코어
     * @param port 우분투 설치 일꾼
     */
    static void add(Commands cs, GuestCommands.Port port) {
        VmCommands.add(cs);
        GuestCommands.videoDecode(cs, port);
        PortCommands.add(cs);
        OnlyCommands.add(cs);
        CpuCommands.add(cs);
        ImportCommands.add(cs);
    }
}
