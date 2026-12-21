package io.github.gjaku1031.pocketop.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 폰을 깨워 두기: 서비스를 시작하라는 부름이 어떤 차례로 닿아도 결과가 같다 */
class KeepAwakeTest {
    /** 서비스를 시작하는 쪽. 부름은 보낸 차례대로 닿지 않을 수 있다 */
    private enum Start { SCREEN, SCREEN_SHOWN, AUTO_START, WATCHDOG, REVIVED, LONG_WORK, SETTING }

    private boolean setting = true, busy;
    private int boot = 1, update = 1;
    private String opened;
    private final KeepAwake awake = new KeepAwake(new KeepAwake.Port() {
        @Override public boolean setting() { return setting; }
        @Override public boolean busy() { return busy; }
        @Override public String life() { return boot + ":" + update; }
        @Override public String openedLife() { return opened; }
        @Override public void openedLife(String life) { opened = life; }
    });
    /** 서비스가 쥔 것 */
    private boolean held;

    /** 부름 하나가 서비스에 닿았다 */
    private void arrive(Start s) { held = awake.wanted(); }

    private static List<List<Start>> orders(List<Start> of) {
        if (of.isEmpty()) return List.of(List.of());
        List<List<Start>> out = new ArrayList<>();
        for (Start first : of) {
            List<Start> rest = new ArrayList<>(of);
            rest.remove(first);
            for (List<Start> tail : orders(rest)) { List<Start> one = new ArrayList<>(List.of(first)); one.addAll(tail); out.add(one); }
        }
        return out;
    }

    private void everyOrder(boolean want, Start... starts) {
        for (List<Start> order : orders(List.of(starts))) {
            held = false;
            order.forEach(this::arrive);
            assertEquals(want, held, order.toString());
        }
    }

    @Test void 업데이트_직후_바로_열면_자동_시작이_늦게_닿아도_켜져_있다() {
        awake.opened();
        everyOrder(true, Start.SCREEN, Start.AUTO_START);
    }

    @Test void 앱을_열었으면_누가_어떤_차례로_시작해도_켜져_있다() {
        awake.opened();
        everyOrder(true, Start.SCREEN, Start.SCREEN_SHOWN, Start.AUTO_START, Start.WATCHDOG, Start.REVIVED, Start.SETTING);
    }

    @Test void 설정을_껐으면_누가_어떤_차례로_시작해도_꺼져_있다() {
        awake.opened();
        setting = false;
        everyOrder(false, Start.SCREEN, Start.SCREEN_SHOWN, Start.AUTO_START, Start.WATCHDOG, Start.REVIVED, Start.SETTING);
    }

    @Test void 설정을_끄면_바로_꺼지고_켜면_바로_켜진다() {
        awake.opened();
        arrive(Start.SCREEN);
        setting = false;
        arrive(Start.SETTING);
        assertFalse(held);
        setting = true;
        arrive(Start.SETTING);
        assertTrue(held);
    }

    @Test void 자동_시작만_된_앱은_열_때까지_켜지_않는다() {
        awake.opened();
        boot++;   // 폰을 다시 켰다
        everyOrder(false, Start.AUTO_START, Start.WATCHDOG, Start.REVIVED);
        awake.opened();
        everyOrder(true, Start.AUTO_START, Start.SCREEN);
        update++;   // 앱을 업데이트했다
        everyOrder(false, Start.AUTO_START, Start.WATCHDOG, Start.REVIVED);
    }

    @Test void 긴_일이_도는_동안은_설정과_상관없이_켜져_있고_끝나면_설정을_따른다() {
        setting = false;
        busy = true;
        everyOrder(true, Start.LONG_WORK, Start.AUTO_START, Start.SCREEN, Start.SETTING);
        busy = false;
        everyOrder(false, Start.LONG_WORK, Start.AUTO_START, Start.SCREEN, Start.SETTING);
    }
}
