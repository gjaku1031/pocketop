package io.github.gjaku1031.pocketop.gui;

/**
 * 디버그 명령(DebugWords 의 guicmd·pace·데스크탑 입력)이 데스크탑에 보내는 것. 진짜는 {@link GuiClient}, DebugCommandsTest 는 가짜.
 * 연결 전에 불러도 된다: 무엇을 쥐고 무엇을 버리는지는 {@link GuiLink}.
 */
public interface GuiCommands {
    /** 입력: 연결이 없으면 버린다. 보냈으면 true */
    boolean move(int x, int y);
    boolean button(int btn, boolean down);
    boolean key(int evdev, boolean down);
    /** 게스트 명령: 연결 전이면 연결되면 보낸다. 바로 보냈으면 true */
    boolean cmd(String c);
    /** 컴포지터 박자. 답 한 줄 */
    String pace(String setting);
}
