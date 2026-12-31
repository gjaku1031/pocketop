package io.github.gjaku1031.pocketop.phoneoutput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputLife.Need;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 폰 출력이 언제 켜지고 꺼지는지: 무슨 일이 있어도 폰은 원래 화면으로 돌아온다 */
class PhoneOutputLifeTest {
    boolean front = true, up = true, gaveUp, supported = true, second = true;
    final List<String> did = new ArrayList<>();
    final PhoneOutputLife life = new PhoneOutputLife(new PhoneOutputLife.Port() {
        @Override public boolean desktopFront() { return front; }
        @Override public boolean desktopUp() { return up; }
        @Override public boolean desktopGaveUp() { return gaveUp; }
        @Override public boolean supported() { return supported; }
        @Override public boolean secondOutput() { return second; }
        @Override public void open() { did.add("open"); }
        @Override public void close() { did.add("close"); }
        @Override public void guest(boolean on) { did.add(on ? "guest on" : "guest off"); }
        /** 진짜처럼 다시 띄우기는 곧바로 '내려감' 을 알린다 (GuiClient.restartDesktop → starting) */
        @Override public void restart() { did.add("restart"); up = false; life.changed(); }
    });

    private void on() {
        assertEquals(Need.NONE, life.on(false));
        did.clear();
    }

    private void assertHome(String... expected) {
        assertEquals(List.of(expected), did);
        assertFalse(life.shown());
    }

    @Test void 켜고_끈다() {
        assertEquals(Need.NONE, life.on(false));
        assertTrue(life.shown());
        assertEquals(List.of("open", "guest on"), did);
        assertEquals(Need.NONE, life.on(false));
        assertEquals(2, did.size(), "이미 켜져 있으면 그대로");
        did.clear();
        life.off();
        assertHome("guest off", "close");
        life.off();
        assertEquals(2, did.size());
    }

    @Test void 데스크탑이_모니터에_없으면_켜지_않는다() {
        up = false;
        assertEquals(Need.DESKTOP, life.on(true));
        up = true;
        front = false;
        assertEquals(Need.DESKTOP, life.on(true));
        assertHome();
    }

    @Test void 처음_켤_때는_허락을_받고_데스크탑을_다시_띄운_뒤_켠다() {
        second = false;
        assertEquals(Need.RESTART, life.on(false));
        assertHome();
        assertEquals(Need.NONE, life.on(true));
        assertTrue(life.restarting());
        assertEquals(List.of("open", "restart"), did, "크기를 알린 뒤에 다시 띄운다");
        did.clear();
        second = up = true;
        life.desktopUp();
        assertEquals(List.of("guest on"), did);
        assertTrue(life.shown());
        assertFalse(life.restarting());
    }

    @Test void 둘째_출력을_만들지_못하는_데스크탑은_허락해도_다시_띄우지_않는다() {
        supported = second = false;
        assertEquals(Need.SUPPORT, life.on(false));
        assertEquals(Need.SUPPORT, life.on(true));
        life.desktopUp();
        assertHome();
    }

    @Test void 다시_띄운_데스크탑이_뜨지_않거나_출력이_하나면_원래_화면으로() {
        second = false;
        life.on(true);
        did.clear();
        gaveUp = true;
        life.changed();
        assertHome("close");

        gaveUp = false;
        up = true;
        life.on(true);
        did.clear();
        up = true;
        life.desktopUp();
        assertHome("guest off", "close");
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
        assertHome("guest off", "close");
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

    @Test void 켠_적이_없는_폰에서는_데스크탑이_뜨고_져도_아무것도_시키지_않는다() {
        second = false;
        life.desktopUp();
        up = false;
        life.changed();
        life.off();
        assertHome();
    }
}
