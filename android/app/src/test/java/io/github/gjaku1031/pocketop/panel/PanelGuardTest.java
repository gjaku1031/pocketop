package io.github.gjaku1031.pocketop.panel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

/** 지킴이의 규칙: 켜는 까닭마다 패널이 켜진 채 끝나고, 모르면 끄지 않는다 */
class PanelGuardTest {
    /** 진짜 패널처럼 구는 가짜 폰. {@link #at} 에 때마다 일어날 일을 건다 */
    private static final class Fake implements PanelGuard.Phone {
        boolean lit = true, awake = true, app = true, monitor = true, prepared = true, canRecord = true;
        /** 전원 부탁이 먹지 않는 횟수 */
        int deafOn, deafOff;
        boolean modeUnknown;
        int offs, ons, wakes, seesAfterSleeps = -1;
        long now = 100_000;
        PanelGuard.Why key;
        Consumer<Fake> at = f -> { }, slept = f -> { };
        final List<String> said = new ArrayList<>(), wrote = new ArrayList<>();

        @Override public String prepare() { return prepared ? null : "no-input"; }
        @Override public void power(boolean on) {
            if (on) ons++; else offs++;
            if (on ? deafOn-- > 0 : deafOff-- > 0) return;
            lit = on;
        }
        @Override public PanelDump.Mode mode() { return modeUnknown ? null : lit ? PanelDump.Mode.ON : PanelDump.Mode.OFF; }
        @Override public boolean awake() { return awake; }
        @Override public boolean app() { return app; }
        @Override public boolean monitor() { return monitor; }
        @Override public PanelGuard.Why await(long ms) {
            assertFalse(now > 10_000_000, "지킴이가 끝나지 않음");
            now += ms;
            at.accept(this);
            PanelGuard.Why k = key;
            key = null;
            return k;
        }
        @Override public void arm() { }
        @Override public void wakeAndroid() { wakes++; awake = true; lit = true; }
        @Override public boolean note(PanelState s) { wrote.add(s.what() + " " + s.why()); return canRecord; }
        @Override public void say(PanelState s) { said.add(s.what() + " " + s.why()); }
        @Override public long now() { return now; }
        @Override public void sleep(long ms) {
            now += ms;
            slept.accept(this);
            if (modeUnknown && --seesAfterSleeps == 0) modeUnknown = false;
        }
    }

    private final Fake phone = new Fake();

    /** 끈 채 5초를 지낸 뒤 일이 나면, 그 까닭으로 켜진다 */
    private void lights(PanelGuard.Why why, Consumer<Fake> happens) {
        phone.at = f -> {
            if (f.now < 105_000) assertFalse(f.lit, "아직 꺼져 있다");
            else happens.accept(f);
        };
        PanelState end = new PanelGuard(phone).run();
        assertEquals(PanelState.What.ON, end.what());
        assertEquals(why.word(), end.why());
        assertEquals(1, phone.offs);
        assertTrue(phone.lit, "켜져 있다");
        assertEquals("ON " + why.word(), phone.wrote.get(phone.wrote.size() - 1));
    }

    private void byKey(PanelGuard.Why why) { lights(why, f -> f.key = why); }

    @Test void 앱이_켜_달라면_켠다() { byKey(PanelGuard.Why.ASKED); }
    @Test void 상주가_죽으면_켠다() { byKey(PanelGuard.Why.RESIDENT_GONE); }
    @Test void 두_번_두드리면_켠다() { byKey(PanelGuard.Why.DOUBLE_TAP); }
    @Test void 터치_칩의_깨우기_키에_켠다() { byKey(PanelGuard.Why.WAKE_KEY); }
    @Test void 볼륨_위아래를_같이_누르면_켠다() { byKey(PanelGuard.Why.VOLUME_BOTH); }
    @Test void 되풀이해_떨면_켠다() { byKey(PanelGuard.Why.RINGING); }
    @Test void 입력을_잃으면_켠다() { byKey(PanelGuard.Why.INPUT_LOST); }
    @Test void 앱이_죽으면_켠다() { lights(PanelGuard.Why.APP_GONE, f -> f.app = false); }
    @Test void 모니터가_뽑히면_켠다() { lights(PanelGuard.Why.MONITOR_GONE, f -> f.monitor = false); }
    @Test void 지키다_오류가_나면_켠다() { lights(PanelGuard.Why.BROKEN, f -> { throw new IllegalStateException("x"); }); }

    @Test void 전원_버튼은_재운_안드로이드까지_깨운다() {
        lights(PanelGuard.Why.POWER_KEY, f -> { f.key = PanelGuard.Why.POWER_KEY; f.awake = false; });
        assertEquals(1, phone.wakes);
    }

    @Test void 전원_버튼을_길게_눌러_잠들지_않았으면_깨우지_않는다() {
        byKey(PanelGuard.Why.POWER_KEY);
        assertEquals(0, phone.wakes);
    }

    @Test void 안드로이드가_잠들면_건드리지_않고_끝난다() {
        phone.at = f -> f.awake = false;
        assertEquals("asleep", new PanelGuard(phone).run().why());
        assertEquals(0, phone.ons, "깨어날 때 안드로이드가 켠다");
    }

    @Test void 잠들다_바로_깨어나면_켠다() {
        // 꺼짐 그림이 도는 0.4초 안에 깨면 안드로이드는 패널에 손대지 않는다
        phone.at = f -> f.awake = false;
        phone.slept = f -> f.awake = true;
        assertEquals("asleep", new PanelGuard(phone).run().why());
        assertTrue(phone.lit);
    }

    @Test void 켜질_때까지_되풀이한다() {
        phone.deafOn = 9;
        byKey(PanelGuard.Why.ASKED);
        assertEquals(10, phone.ons);
    }

    @Test void 켜졌는지_모르면_켜졌다고_하지_않는다() {
        phone.at = f -> { f.key = PanelGuard.Why.ASKED; f.modeUnknown = true; };
        phone.seesAfterSleeps = 20;
        assertEquals(PanelState.What.ON, new PanelGuard(phone).run().what());
        assertTrue(phone.ons > 3);
    }

    @Test void 끄지_못하면_켜고_끝난다() {
        phone.deafOff = 5;
        PanelState end = new PanelGuard(phone).run();
        assertEquals("off-failed", end.why());
        assertTrue(phone.ons > 0);
        assertFalse(phone.said.contains("OFF -"), "꺼졌다고 하지 않는다");
    }

    @Test void 끄기보다_먼저_꺼짐을_적는다() {
        phone.canRecord = false;
        assertEquals("no-state-file", new PanelGuard(phone).run().why());
        assertEquals(0, phone.offs);
    }

    @Test void 켤_길이_없으면_끄지_않는다() {
        for (Consumer<Fake> missing : List.<Consumer<Fake>>of(f -> f.prepared = false, f -> f.app = false, f -> f.monitor = false,
                f -> f.awake = false, f -> f.modeUnknown = true)) {
            Fake f = new Fake();
            missing.accept(f);
            assertEquals(PanelState.What.REFUSED, new PanelGuard(f).run().what());
            assertEquals(0, f.offs);
            assertTrue(f.wrote.isEmpty());
        }
    }

    @Test void 안드로이드가_다시_켜면_몇_번은_다시_끄고_그_뒤에는_그만둔다() {
        phone.at = f -> f.lit = true;
        PanelState end = new PanelGuard(phone).run();
        assertEquals("relit", end.why());
        assertEquals(1 + PanelGuard.RELIT_MAX, phone.offs);
    }

    @Test void 꺼진_동안_박동을_적는다() {
        phone.at = f -> { if (f.now >= 130_000) f.key = PanelGuard.Why.ASKED; };
        new PanelGuard(phone).run();
        assertTrue(phone.wrote.stream().filter("OFF -"::equals).count() >= 5);
    }

    @Test void 상태_줄은_적은_대로_읽힌다() {
        PanelState s = new PanelState(PanelState.What.ON, "double-tap", 12_345);
        assertEquals(s, PanelState.parse(s.line() + "\n"));
        for (String bad : new String[]{null, "", "off", "off - x", "blah - 1", "off - 1 2"}) assertNull(PanelState.parse(bad));
        PanelState off = new PanelState(PanelState.What.OFF, "-", 1_000);
        assertTrue(off.fresh(1_000 + PanelState.STALE_MS));
        assertFalse(off.fresh(1_001 + PanelState.STALE_MS), "박동이 멎음");
        assertFalse(off.fresh(500), "폰을 다시 켜기 전의 글");
    }
}
