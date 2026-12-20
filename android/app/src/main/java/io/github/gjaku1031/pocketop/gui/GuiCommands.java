package io.github.gjaku1031.pocketop.gui;

/**
 * 진단 낱말(DebugWords 의 guicmd·pace)이 데스크탑에 보내는 것. 진짜는 {@link GuiClient}, DebugCommandsTest 는 가짜.
 * 연결 전에 불러도 된다: 무엇을 쥐고 무엇을 버리는지는 {@link GuiLink}.
 * 데스크탑 입력(옮기기·누르기·키)은 0.6.0 에서 명령 {@code input} 으로 옮겼다: 앱의 입력 입구를 탄다.
 */
public interface GuiCommands {
    /** 게스트 명령: 연결 전이면 연결되면 보낸다. 바로 보냈으면 true */
    boolean cmd(String c);
    /** 컴포지터 박자. 답 한 줄 */
    String pace(String setting);
}
