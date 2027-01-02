package io.github.gjaku1031.pocketop.phoneoutput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 폰 출력이 언제 켜지고 꺼지는지: 무슨 일이 있어도 폰은 원래 화면으로 돌아온다 */
class PhoneOutputLifeTest {
    boolean front = true, up = true;
    final List<String> did = new ArrayList<>();
    final PhoneOutputLife life = new PhoneOutputLife(new PhoneOutputLife.Port() {
        @Override public boolean desktopFront() { return front; }
        @Override public boolean desktopUp() { return up; }
        @Override public void open() { did.add("open"); }
        @Override public void close() { did.add("close"); }
        @Override public void guest(boolean on) { did.add(on ? "guest on" : "guest off"); }
    });

    private void on() {
        assertTrue(life.on());
        did.clear();
    }

    private void assertHome(String... expected) {
        assertEquals(List.of(expected), did);
        assertFalse(life.shown());
    }

    @Test void 켜고_끈다() {
        assertTrue(life.on());
        assertTrue(life.shown());
        assertEquals(List.of("open", "guest on"), did);
        assertTrue(life.on());
        assertEquals(2, did.size(), "이미 켜져 있으면 그대로");
        did.clear();
        life.off();
        assertHome("close", "guest off");
        life.off();
        assertEquals(2, did.size());
    }

    @Test void 데스크탑이_모니터에_없으면_켜지_않는다() {
        up = false;
        assertFalse(life.on());
        up = true;
        front = false;
        assertFalse(life.on());
        assertHome();
    }

    @Test void 데스크탑이_죽으면_원래_화면으로() {
        on();
        up = false;
        life.changed();
        assertHome("close");
        up = true;
        life.desktopUp();
        assertHome("close", "guest off");
    }

    @Test void 게임_스트리밍으로_바꾸거나_모니터가_빠지면_원래_화면으로() {
        on();
        front = false;
        life.changed();
        assertHome("close", "guest off");
    }

    @Test void 켜져_있는_동안의_다른_바뀜에는_그대로() {
        on();
        life.changed();
        assertTrue(life.shown());
        assertEquals(List.of(), did);
    }

    @Test void 메인_프로세스만_다시_떴으면_켜져_있던_둘째_출력을_끈다() {
        life.desktopUp();
        assertHome("guest off");
    }
}
