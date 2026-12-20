package io.github.gjaku1031.pocketop.gui;

/**
 * 진단 낱말(DebugWords 의 guicmd·pace)이 데스크탑에 보내는 것. 진짜는 {@link GuiClient}, DebugCommandsTest 는 가짜.
 * 연결 전에 불러도 된다: 무엇을 쥐고 무엇을 버리는지는 {@link GuiLink}.
 * 데스크탑 입력(옮기기·누르기·키)은 0.6.0 에서 명령 {@code input} 으로 옮겼다: 앱의 입력 입구를 탄다.
 */
public interface GuiCommands {
    /**
     * 컴포지터에 게스트 명령을 보낸다. 연결 전이면 연결되면 보낸다.
     *
     * @param c 명령 한 줄 (결과는 files/gui/cmd.log)
     * @return 바로 보냈으면 true, 쥐었다가 보내면 false
     */
    boolean cmd(String c);
    /**
     * 컴포지터 박자를 바꾼다 ({@link PaceSetting}).
     *
     * @param setting "off" | "on [오프셋us]" | "commit [오프셋us]" | "raw [초] [기다림초]"
     * @return 답 한 줄
     */
    String pace(String setting);
}
