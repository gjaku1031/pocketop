package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/** 지금 판에만 있는 명령: Wine 준비와 영상 해독. 판마다 같은 이름의 것이 하나씩 있다 ({@code src/avf}) */
final class EngineCommands {
    private EngineCommands() { }

    /**
     * 이 판의 명령을 넣는다.
     *
     * @param cs   넣을 명령 코어
     * @param port 우분투 설치 일꾼
     */
    static void add(Commands cs, GuestCommands.Port port) {
        cs.add(Command.of("ubuntu_wine_finish", Texts.get(R.string.cmd_wine_finish_title)).grade(Grade.DEVELOPER).cli("wine finish")
                .desc(Texts.get(R.string.cmd_wine_finish_desc))
                .task()
                .check(call -> GuestCommands.cannot(port, true))
                .body(call -> GuestCommands.wait(port, call, port.startWineFinish(), Texts.get(R.string.cmd_wine_finish_title))));
        cs.add(Command.of("ubuntu_wine_later", Texts.get(R.string.cmd_wine_later_title)).grade(Grade.DEVELOPER).cli("wine later")
                .desc(Texts.get(R.string.cmd_wine_later_desc))
                .body(call -> port.wineLater() ? Reply.ok(Texts.get(R.string.cmd_wine_later_done)) : Reply.fail(Texts.get(R.string.cmd_wine_later_none))));
        cs.add(Command.of("video_decode_status", Texts.get(R.string.cmd_video_decode_title)).grade(Grade.ALWAYS).cli("video-decode status")
                .desc(Texts.get(R.string.cmd_video_decode_desc))
                .body(call -> Reply.ok(port.videoDecode())));
    }
}
