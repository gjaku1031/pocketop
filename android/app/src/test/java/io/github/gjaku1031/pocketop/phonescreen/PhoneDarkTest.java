package io.github.gjaku1031.pocketop.phonescreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.panel.PanelState;
import io.github.gjaku1031.pocketop.phonescreen.PhoneDark.Facts;
import io.github.gjaku1031.pocketop.phonescreen.PhoneDark.Mode;
import io.github.gjaku1031.pocketop.phonescreen.PhoneDark.No;
import io.github.gjaku1031.pocketop.phonescreen.PhoneDark.Panel;
import io.github.gjaku1031.pocketop.phonescreen.PhoneDark.Why;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

/** 폰 화면 끄기의 규칙: 켜는 계기마다 켜지고, 켜졌다는 확인이 올 때까지 다시 부탁한다 */
class PhoneDarkTest {
    private static final Facts FINE = new Facts(2, true, true, false, false, false);

    /** 답을 붙들고 있다가 {@link #settle} 에 주는 가짜 폰 */
    private static final class Fake implements PhoneDark.Port {
        Facts facts = FINE;
        long now = 1_000_000, lookAt = -1;
        int minutes, stuck, onAsks, offAsks;
        boolean covered, dimmed;
        /** 진짜 패널 */
        boolean panelLit = true;
        Panel offAnswer = Panel.DONE, onAnswer = Panel.DONE;
        PanelState guard;
        final Deque<int[]> asks = new ArrayDeque<>();
        PhoneDark dark;

        @Override public Facts facts() { return facts; }
        @Override public long now() { return now; }
        @Override public int autoMinutes() { return minutes; }
        @Override public void cover(boolean on) { covered = on; }
        @Override public void dim(boolean on) { dimmed = on; }
        @Override public void panel(int ask, boolean on) {
            if (on) onAsks++; else offAsks++;
            asks.add(new int[]{ask, on ? 1 : 0});
        }
        @Override public PanelState guard() { return guard; }
        @Override public void lookIn(long ms) { lookAt = ms < 0 ? -1 : now + ms; }
        @Override public void changed() { }
        @Override public void stuck() { stuck++; }
        @Override public void log(String line) { }

        /** 상주가 줄 선 부탁을 차례로 한다 */
        void settle() {
            for (int[] a; (a = asks.poll()) != null; ) {
                boolean on = a[1] == 1;
                Panel r = on ? onAnswer : offAnswer;
                if (r == Panel.DONE) {
                    panelLit = on;
                    guard = new PanelState(on ? PanelState.What.ON : PanelState.What.OFF, on ? "asked" : "-", now);
                }
                dark.answer(a[0], r);
            }
        }

        /** 시간을 흘린다. 지킴이가 있으면 박동도 */
        void pass(long ms) {
            for (long end = now + ms; now < end; ) {
                now += 500;
                if (guard != null && guard.dark() && beats) guard = new PanelState(PanelState.What.OFF, "-", now);
                if (lookAt >= 0 && now >= lookAt) { lookAt = -1; dark.look(); }
                settle();
            }
        }
        boolean beats = true;
    }

    private final Fake phone = new Fake();
    private final PhoneDark dark = phone.dark = new PhoneDark(phone);

    private void settled() {
        dark.look();
        phone.pass(PhoneDark.SETTLE_MS);
    }

    private void turnOff() {
        settled();
        assertNull(dark.off());
        phone.settle();
        assertEquals(Mode.OFF, dark.mode());
        assertFalse(phone.panelLit);
        assertTrue(phone.covered && phone.dimmed);
    }

    private void assertLit() {
        assertEquals(Mode.LIT, dark.mode());
        assertTrue(phone.panelLit);
        assertFalse(phone.covered || phone.dimmed);
        assertFalse(dark.turningOn());
    }

    /** 꺼진 뒤 폰의 사정이 바뀌면 켜진다 */
    private void lights(Facts to) {
        turnOff();
        phone.pass(10_000);
        assertEquals(Mode.OFF, dark.mode(), "그대로면 꺼져 있다");
        phone.facts = to;
        dark.look();
        phone.settle();
        assertLit();
    }

    /** 꺼진 뒤 사람이 켜면 켜진다 */
    private void lightsBy(Why why) {
        turnOff();
        dark.light(why);
        phone.settle();
        assertLit();
    }

    @Test void 명령과_타일로_켠다() { lightsBy(Why.COMMAND); }
    @Test void 두_번_두드리면_켠다() { lightsBy(Why.TOUCH); }
    @Test void 볼륨_위아래로_켠다() { lightsBy(Why.VOLUME); }
    @Test void 전원_버튼에_켠다() { lightsBy(Why.POWER); }
    @Test void 모니터가_뽑히면_켠다() { lights(new Facts(-1, true, true, false, false, false)); }
    @Test void 모니터가_바뀌면_켠다() { lights(new Facts(3, true, true, false, false, false)); }
    @Test void 다른_화면이_앞에_오면_켠다() { lights(new Facts(2, true, false, false, false, false)); }
    @Test void 허용_창이_뜨면_켠다() { lights(new Facts(2, true, true, true, false, false)); }
    @Test void 전화가_오면_켠다() { lights(new Facts(2, true, true, false, true, false)); }
    @Test void 확장_모니터로_쓰기_시작하면_켠다() { lights(new Facts(2, true, true, false, false, true)); }

    @Test void 지킴이가_켰으면_덮개도_걷는다() {
        turnOff();
        phone.panelLit = true;
        phone.guard = new PanelState(PanelState.What.ON, "double-tap", phone.now);
        phone.pass(PhoneDark.DARK_LOOK_MS);
        assertLit();
        assertEquals(0, phone.onAsks, "이미 켜졌다");
    }

    @Test void 지킴이의_박동이_멎으면_켜_달라고_한다() {
        turnOff();
        phone.beats = false;
        phone.pass(PanelState.STALE_MS + 2 * PhoneDark.DARK_LOOK_MS);
        assertLit();
        assertTrue(phone.onAsks > 0);
    }

    @Test void 상주가_죽었으면_닿을_때까지_부탁하고_알린다() {
        turnOff();
        phone.onAnswer = Panel.UNREACHED;
        dark.light(Why.COMMAND);
        assertFalse(phone.covered, "덮개는 바로 걷는다");
        phone.pass(PhoneDark.BRIGHT_MS + 2_000);
        assertFalse(phone.dimmed, "확인이 없어도 밝기는 되돌린다");
        phone.pass(10 * 60_000);
        assertEquals(1, phone.stuck, "한 번만 알린다");
        assertTrue(dark.turningOn());
        int before = phone.onAsks;
        phone.pass(3 * 60_000);
        assertTrue(phone.onAsks > before, "그만두지 않는다");
        phone.onAnswer = Panel.DONE;
        phone.pass(PhoneDark.AGAIN_MAX_MS + 2_000);
        assertLit();
    }

    @Test void 안드로이드가_껐다_켜면_부탁을_그친다() {
        turnOff();
        phone.onAnswer = Panel.UNREACHED;
        dark.light(Why.POWER);
        phone.settle();
        phone.panelLit = true;
        dark.cycled();
        assertLit();
        assertEquals(-1, phone.lookAt);
    }

    @Test void 상주가_없으면_어둡게만() {
        phone.offAnswer = Panel.UNREACHED;
        settled();
        assertNull(dark.off());
        phone.settle();
        assertEquals(Mode.DIM, dark.mode());
        assertEquals(Panel.UNREACHED, dark.dimWhy());
        assertTrue(phone.covered && phone.dimmed);
        dark.light(Why.TOUCH);
        assertLit();
        assertEquals(0, phone.onAsks, "끈 적이 없다");
    }

    @Test void 끄다_실패하면_어둡게로_남고_패널은_켠다() {
        phone.offAnswer = Panel.UNKNOWN;
        settled();
        dark.off();
        phone.settle();
        assertEquals(Mode.DIM, dark.mode());
        assertEquals(Panel.UNKNOWN, dark.dimWhy());
        assertEquals(1, phone.onAsks);
        assertTrue(phone.covered);
    }

    @Test void 다른_것이_패널을_자꾸_켜면_어둡게로_남는다() {
        turnOff();
        phone.guard = new PanelState(PanelState.What.ON, "relit", phone.now);
        phone.pass(PhoneDark.DARK_LOOK_MS);
        assertEquals(Mode.DIM, dark.mode());
        assertTrue(phone.covered);
    }

    @Test void 모니터가_자리_잡기_전에는_끄지_않는다() {
        dark.look();
        assertEquals(No.SETTLING, dark.off());
        phone.pass(PhoneDark.SETTLE_MS - 1_000);
        assertEquals(No.SETTLING, dark.off());
        phone.pass(1_000);
        phone.facts = new Facts(2, false, true, false, false, false);
        assertEquals(No.SETTLING, dark.off(), "기준 화면을 맞추는 중");
        phone.facts = FINE;
        assertNull(dark.off());
    }

    @Test void 끄지_않는_까닭() {
        settled();
        Object[][] table = {
                {new Facts(-1, true, true, false, false, false), No.NO_MONITOR},
                {new Facts(2, true, false, false, false, false), No.NOT_IN_FRONT},
                {new Facts(2, true, true, true, false, false), No.ASKING},
                {new Facts(2, true, true, false, true, false), No.CALL},
                {new Facts(2, true, true, false, false, true), No.PHONE_IS_MONITOR}};
        for (Object[] row : table) {
            phone.facts = (Facts) row[0];
            assertEquals(row[1], dark.off());
            assertEquals(Mode.LIT, dark.mode());
        }
        assertEquals(0, phone.offAsks);
    }

    @Test void 두_번_누르면_늦게_온_끄기_답은_버리고_켜진다() {
        settled();
        dark.off();
        assertNull(dark.off(), "이미 끄는 중");
        dark.light(Why.COMMAND);
        assertEquals(2, phone.asks.size());
        phone.settle();
        assertLit();
        assertEquals(1, phone.offAsks);
        assertEquals(1, phone.onAsks);
    }

    @Test void 켜는_중에_다시_끄면_꺼진다() {
        turnOff();
        dark.light(Why.COMMAND);
        assertNull(dark.off());
        phone.settle();
        assertEquals(Mode.OFF, dark.mode());
        assertTrue(phone.covered && phone.dimmed && !phone.panelLit);
    }

    @Test void 저절로는_기본이_아니다() {
        settled();
        phone.pass(20 * 60_000);
        assertEquals(Mode.LIT, dark.mode());
    }

    @Test void 만지지_않은_시간만큼_지나면_저절로_끈다() {
        phone.minutes = 1;
        settled();
        phone.pass(40_000);
        dark.touched();
        phone.pass(55_000);
        assertEquals(Mode.LIT, dark.mode());
        phone.pass(10_000);
        assertEquals(Mode.OFF, dark.mode());
        dark.light(Why.TOUCH);
        phone.pass(55_000);
        assertEquals(Mode.LIT, dark.mode(), "켠 때부터 다시 센다");
        phone.pass(10_000);
        assertEquals(Mode.OFF, dark.mode());
    }

    private void waitsAfter(Consumer<Fake> busy) {
        phone.minutes = 1;
        settled();
        busy.accept(phone);
        dark.look();
        phone.pass(30 * 60_000);
        assertEquals(Mode.LIT, dark.mode());
        phone.facts = FINE;
        dark.look();
        phone.pass(30_000);
        assertEquals(Mode.LIT, dark.mode(), "돌아오자마자 끄지 않는다");
        phone.pass(60_000);
        assertEquals(Mode.OFF, dark.mode());
    }

    @Test void 다른_화면을_쓰다_돌아오면_그때부터_센다() { waitsAfter(f -> f.facts = new Facts(2, true, false, false, false, false)); }
    @Test void 모니터가_없으면_저절로_끄지_않는다() { waitsAfter(f -> f.facts = new Facts(-1, true, true, false, false, false)); }

    @Test void 설정을_켜면_그때부터_센다() {
        settled();
        phone.pass(10 * 60_000);
        phone.minutes = 5;
        dark.autoChanged();
        phone.pass(4 * 60_000);
        assertEquals(Mode.LIT, dark.mode());
        phone.pass(61_000);
        assertEquals(Mode.OFF, dark.mode());
    }
}
