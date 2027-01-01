package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.only.OnlyPort;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** {@code pocketop only …}: 켜기 전에 무엇이 꺼지는지 보이는지, 등급 */
class OnlyCommandsTest {
    private final List<String> did = new ArrayList<>();
    private final TestCatalog t = new TestCatalog();

    @BeforeEach void plug() {
        t.developer = true;
        OnlyCommands.use(new OnlyPort() {
            @Override public void start() { throw new AssertionError(); }
            @Override public boolean clearing() { throw new AssertionError(); }
            @Override public String status() { return "off"; }
            @Override public void turn(boolean on) { did.add("turn " + on); }
            @Override public void keep(String pkg, boolean keep) { did.add("keep " + pkg + " " + keep); }
            @Override public Look look() { throw new AssertionError(); }
            @Override public Plan plan() {
                return new Plan("notice", List.of(new App("com.example.chat", "Chat", Fate.STOP, null), new App("com.example.call", "Call", Fate.BUSY, null), new App("com.example.keys", "Keys", Fate.KEEP, "Keyboard")));
            }
            @Override public void addObserver(Runnable r) { throw new AssertionError(); }
            @Override public void removeObserver(Runnable r) { throw new AssertionError(); }
        @Override public void remind() { }
        @Override public boolean giveBack(Runnable done) { return false; }
        });
    }

    @AfterEach void unplug() { OnlyCommands.use(null); }

    private Reply run(String... argv) { return t.run(Entrance.GUEST, argv).reply(); }

    @Test void 목록은_끌_앱과_남길_앱을_까닭과_함께_보인다() {
        assertEquals("notice\n\nApps to turn off: 2\n  com.example.chat  Chat\n  com.example.call  Call (In use, turned off when finished)\n\nApps to keep: 1\n  com.example.keys  Keys: Keyboard", run("only", "list").text);
        assertEquals(List.of(), did);
    }

    @Test void 켜기는_폰에서_허용을_받는다() {
        Command on = t.commands.find("only_on");
        assertEquals(Grade.PHONE, on.grade());
        assertTrue(on.isDangerous());
    }

    @Test void 끄고_남기기는_그대로_간다() {
        run("only", "off");
        run("only", "keep", "com.example.chat");
        run("only", "unkeep", "com.example.chat");
        assertEquals(List.of("turn false", "keep com.example.chat true", "keep com.example.chat false"), did);
    }

    @Test void 개발자_옵션이_없으면_상태만_답한다() {
        t.developer = false;
        assertEquals("off", run("only", "status").text);
        for (String c : new String[] {"list", "on", "off"}) assertTrue(run("only", c).error, c);
        assertFalse(run("only", "list").text.contains("com.example"));
        assertEquals(List.of(), did);
    }
}
