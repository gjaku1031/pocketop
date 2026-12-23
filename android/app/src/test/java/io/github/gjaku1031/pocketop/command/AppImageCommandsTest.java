package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** AppImage 명령이 게스트의 스크립트에 넘기는 낱말과 답 (ADR-0077). 스크립트의 일은 tools/rootfs/appimage-test.py */
class AppImageCommandsTest {
    private final List<String> ran = new ArrayList<>();
    private final FakePhone phone = new FakePhone();
    private String refuse, onlyCopy = "";
    private final Commands cs = new Commands(c -> AppImageCommands.add(c, args -> {
        ran.add(String.join("|", args));
        if (refuse != null) throw new ShownFailure(refuse);
        return args[0].equals("only-copy") ? onlyCopy : "answer";
    }), new Gate(from -> true));

    private Exchange.Result run(String... argv) { return new Exchange(cs, phone, Entrance.GUEST, null).run(List.of(argv), t -> { }); }

    @Test void 경로는_게스트의_절대_경로로_한_낱말로_넘긴다() {
        assertEquals("answer", run("appimage", "open", "/home/ubuntu/Downloads/a b;$(x).AppImage").reply().text);
        run("appimage", "open", "~/x.AppImage");
        run("appimage", "open", "Downloads/../x.AppImage");
        assertEquals(List.of("ask|/home/ubuntu/Downloads/a b;$(x).AppImage", "ask|/home/ubuntu/x.AppImage", "ask|/home/ubuntu/x.AppImage"), ran);
    }

    @Test void 목록과_지우기() {
        run("appimage", "list");
        run("appimage", "remove", "0123456789ab");
        assertEquals(List.of("list", "only-copy|0123456789ab", "remove|0123456789ab"), ran);
        assertTrue(phone.asked.isEmpty(), "다시 열면 되살아나는 것은 폰에 묻지 않는다");
    }

    @Test void 유일한_사본을_지울_때는_폰_허용을_받는다() {
        onlyCopy = "Tiny";
        assertEquals(Exit.DENIED, run("appimage", "remove", "0123456789ab").reply().exit);
        assertEquals(List.of("only-copy|0123456789ab"), ran, "거절하면 지우지 않는다");
        assertTrue(phone.messages.get(0).contains("0123456789ab") && phone.messages.get(0).contains("유일한 사본"), phone.messages.get(0));
        phone.allow = true;
        assertEquals(Exit.OK, run("appimage", "remove", "0123456789ab").reply().exit);
        assertEquals("remove|0123456789ab", ran.get(ran.size() - 1));
    }

    @Test void 거절한_이유는_그대로_답하고_실패로_끝난다() {
        refuse = "Not an AppImage";
        Reply r = run("appimage", "open", "/tmp/x").reply();
        assertEquals("Not an AppImage", r.text.replaceFirst("^.*: ", ""));
        assertEquals(Exit.FAILED, r.exit);
    }
}
