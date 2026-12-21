package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.failure.ShownFailure;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** AppImage 명령이 게스트의 스크립트에 넘기는 낱말과 답 (ADR-0077). 스크립트의 일은 tools/rootfs/appimage-test.py */
class AppImageCommandsTest {
    private final List<String> ran = new ArrayList<>();
    private String refuse;
    private final Commands cs = new Commands(c -> AppImageCommands.add(c, args -> {
        ran.add(String.join("|", args));
        if (refuse != null) throw new ShownFailure(refuse);
        return "answer";
    }), new Gate(from -> true));

    private Exchange.Result run(String... argv) { return new Exchange(cs, new FakePhone(), Entrance.GUEST, null).run(List.of(argv), t -> { }); }

    @Test void 경로는_게스트의_절대_경로로_한_낱말로_넘긴다() {
        assertEquals("answer", run("appimage", "open", "/home/ubuntu/Downloads/a b;$(x).AppImage").reply().text);
        run("appimage", "open", "~/x.AppImage");
        run("appimage", "open", "Downloads/../x.AppImage");
        assertEquals(List.of("ask|/home/ubuntu/Downloads/a b;$(x).AppImage", "ask|/home/ubuntu/x.AppImage", "ask|/home/ubuntu/x.AppImage"), ran);
    }

    @Test void 목록과_지우기() {
        run("appimage", "list");
        run("appimage", "remove", "0123456789ab");
        assertEquals(List.of("list", "remove|0123456789ab"), ran);
    }

    @Test void 거절한_이유는_그대로_답하고_실패로_끝난다() {
        refuse = "Not an AppImage";
        Reply r = run("appimage", "open", "/tmp/x").reply();
        assertEquals("Not an AppImage", r.text.replaceFirst("^.*: ", ""));
        assertEquals(Exit.FAILED, r.exit);
    }
}
