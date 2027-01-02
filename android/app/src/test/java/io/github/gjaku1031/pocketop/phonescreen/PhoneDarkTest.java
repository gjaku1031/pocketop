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
    private static final Facts FINE = new Facts(2, true, true, false, false, false, null);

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
        if (!to.front()) phone.pass(PhoneDark.AWAY_MS);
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
    @Test void 모니터가_뽑히면_켠다() { lights(new Facts(-1, true, true, false, false, false, null)); }
    @Test void 모니터가_바뀌면_켠다() { lights(new Facts(3, true, true, false, false, false, null)); }
    @Test void 다른_화면이_앞에_오면_켠다() { lights(new Facts(2, true, false, false, false, false, null)); }
    @Test void 허용_창이_뜨면_켠다() { lights(new Facts(2, true, true, true, false, false, null)); }
    @Test void 전화가_오면_켠다() { lights(new Facts(2, true, true, false, true, false, null)); }
    @Test void 확장_모니터로_쓰기_시작하면_켠다() { lights(new Facts(2, true, true, false, false, true, null)); }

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

    @Test void 화면이_꺼졌다_켜졌다는_방송만으로는_켜졌다고_믿지_않는다() {
        // 전원 버튼을 빠르게 두 번: 방송은 둘 다 오지만 안드로이드는 패널에 손대지 않는다
        turnOff();
        phone.beats = false;
        phone.onAnswer = Panel.UNREACHED;
        phone.pass(120_000);
        dark.light(Why.POWER);
        dark.cycled();
        phone.settle();
        assertTrue(dark.turningOn(), "확인이 없다");
        phone.onAnswer = Panel.DONE;
        phone.pass(PhoneDark.AGAIN_MAX_MS + 2_000);
        assertLit();
    }

    /** 끈 뒤 셸이 모두 죽었다: 박동이 멎고 켜기 부탁은 닿지 않는다 */
    private void shellsGone() {
        turnOff();
        phone.beats = false;
        phone.onAnswer = Panel.UNREACHED;
        phone.pass(120_000);
        assertTrue(dark.turningOn());
    }

    @Test void 셸이_모두_죽어도_안드로이드가_정말_껐다_켰으면_켜진_것이다() {
        phone.minutes = 1;
        shellsGone();
        assertTrue(dark.unconfirmed(), "켜졌는지 모른다고 말한다");
        dark.light(Why.POWER);
        dark.display(false);
        phone.pass(3_000);
        dark.display(true);
        dark.cycled();
        assertFalse(dark.turningOn() || dark.unconfirmed());
        int before = phone.onAsks;
        phone.panelLit = true;
        phone.pass(50_000);
        assertEquals(before, phone.onAsks, "부탁을 그친다");
        dark.on();
        phone.settle();
        assertFalse(dark.turningOn(), "파일에 남은 옛 꺼짐은 세지 않는다");
        phone.pass(5 * 60_000);
        assertEquals(1 + 1, phone.offAsks, "저절로 끄기가 다시 된다");
    }

    @Test void 켜짐_방송이_먼저_와_부탁이_나가_있어도_답이_온_뒤_믿는다() {
        shellsGone();
        dark.display(false);
        dark.cycled();
        assertFalse(dark.quiet());
        dark.display(true);
        assertTrue(dark.turningOn(), "답을 기다린다");
        phone.settle();
        assertFalse(dark.turningOn());
    }

    @Test void 상주나_지킴이가_아직_꺼짐이라고_하면_안드로이드의_소식을_믿지_않는다() {
        // 지킴이의 박동이 살아 있다: 켜졌으면 지킴이가 적는다
        turnOff();
        phone.onAnswer = Panel.UNKNOWN;
        dark.light(Why.POWER);
        phone.settle();
        dark.display(false);
        dark.display(true);
        phone.pass(30_000);
        assertTrue(dark.turningOn());
    }

    @Test void 끄기_부탁이_아직_나가_있으면_안드로이드의_소식을_믿지_않는다() {
        settled();
        dark.off();
        dark.light(Why.POWER);
        phone.onAnswer = Panel.UNREACHED;
        dark.display(false);
        dark.display(true);
        phone.beats = false;
        phone.settle();
        phone.pass(PanelState.STALE_MS + 10_000);
        assertFalse(phone.panelLit, "늦게 꺼졌다");
        assertTrue(dark.turningOn());
    }

    @Test void 셸이_모두_죽으면_한_시간에_60번쯤_부탁하고_한_번만_알린다() {
        shellsGone();
        int before = phone.onAsks;
        phone.pass(60 * 60_000);
        assertTrue(phone.onAsks - before <= 62, "부탁 " + (phone.onAsks - before));
        assertEquals(1, phone.stuck);
    }

    @Test void 켜기_명령은_켜졌다고_알아도_늘_보낸다() {
        settled();
        phone.panelLit = false;
        dark.on();
        assertFalse(dark.quiet());
        phone.settle();
        assertTrue(phone.panelLit);
        assertEquals(1, phone.onAsks);
        assertLit();
        phone.pass(10 * 60_000);
        assertEquals(1, phone.onAsks, "켜졌다는 답이 왔으면 되풀이하지 않는다");
    }

    @Test void 끈_적이_없으면_켜기_명령이_닿지_않아도_되풀이하지_않는다() {
        settled();
        phone.onAnswer = Panel.UNREACHED;
        dark.on();
        phone.pass(10 * 60_000);
        assertEquals(1, phone.onAsks);
        assertEquals(0, phone.stuck);
    }

    @Test void 앱이_새로_떴는데_꺼짐이_적혀_있으면_켠다() {
        phone.panelLit = false;
        phone.guard = new PanelState(PanelState.What.OFF, "-", phone.now - 1_000);
        phone.beats = false;
        PhoneDark again = phone.dark = new PhoneDark(phone);
        again.look();
        phone.pass(5_000);
        assertTrue(phone.panelLit);
        assertFalse(again.turningOn());
    }

    @Test void 켤_길이_확실하지_않으면_어둡게만_하고_까닭을_말한다() {
        for (Panel bar : new Panel[]{Panel.USB_OFF, Panel.USB_UNKNOWN, Panel.CALLS_UNKNOWN}) {
            Fake p = new Fake();
            PhoneDark d = p.dark = new PhoneDark(p);
            p.facts = new Facts(2, true, true, false, false, false, bar);
            d.look();
            p.pass(PhoneDark.SETTLE_MS);
            assertNull(d.off());
            p.pass(60_000);
            assertEquals(0, p.offAsks, "패널은 건드리지 않는다");
            assertEquals(Mode.DIM, d.mode());
            assertEquals(bar, d.dimWhy());
            assertTrue(p.covered && p.dimmed && p.panelLit);
        }
    }

    @Test void 켜졌는지_모르는_채_다시_끄다_실패해도_켜기를_그만두지_않는다() {
        turnOff();
        phone.beats = false;
        phone.onAnswer = phone.offAnswer = Panel.UNREACHED;
        dark.light(Why.COMMAND);
        phone.settle();
        dark.off();
        phone.pass(20_000);
        assertEquals(Mode.DIM, dark.mode());
        assertFalse(phone.panelLit);
        phone.onAnswer = Panel.DONE;
        phone.pass(PhoneDark.AGAIN_MAX_MS + 2_000);
        assertTrue(phone.panelLit);
    }

    @Test void 꺼진_동안_USB_디버깅이_꺼지면_바로_켠다() { lights(new Facts(2, true, true, false, false, false, Panel.USB_OFF)); }

    @Test void 꺼진_동안_잠깐_모르게_된_것으로는_켜지_않고_이어지면_켠다() {
        for (Panel bar : new Panel[]{Panel.USB_UNKNOWN, Panel.CALLS_UNKNOWN}) {
            Fake p = new Fake();
            PhoneDark d = p.dark = new PhoneDark(p);
            Facts unknown = new Facts(2, true, true, false, false, false, bar);
            d.look();
            p.pass(PhoneDark.SETTLE_MS);
            assertNull(d.off());
            p.settle();
            for (int i = 0; i < 3; i++) {
                p.facts = unknown;
                p.pass(PhoneDark.UNSURE_MS - PhoneDark.DARK_LOOK_MS);
                p.facts = FINE;
                p.pass(PhoneDark.DARK_LOOK_MS);
            }
            assertEquals(Mode.OFF, d.mode(), "따로따로 잠깐씩은 더하지 않는다");
            p.facts = unknown;
            p.pass(PhoneDark.UNSURE_MS + 2 * PhoneDark.DARK_LOOK_MS);
            assertEquals(Mode.LIT, d.mode());
            assertTrue(p.panelLit);
        }
    }

    @Test void 모르는_동안에도_지킴이의_박동이_멎으면_켠다() {
        turnOff();
        phone.facts = new Facts(2, true, true, false, false, false, Panel.USB_UNKNOWN);
        phone.guard = new PanelState(PanelState.What.OFF, "-", phone.now - PanelState.STALE_MS - 1);
        phone.beats = false;
        dark.look();
        assertEquals(Mode.LIT, dark.mode());
    }

    /** USB 디버깅이 꺼져 어둡게만 한 폰 */
    private static Fake dimmed() {
        Fake p = new Fake();
        p.facts = new Facts(2, true, true, false, false, false, Panel.USB_OFF);
        PhoneDark d = p.dark = new PhoneDark(p);
        d.look();
        p.pass(PhoneDark.SETTLE_MS);
        assertNull(d.off());
        assertEquals(Mode.DIM, d.mode());
        return p;
    }

    @Test void 어둡게만_한_것은_글쇠와_만짐과_시간으로는_켜지지_않는다() {
        Fake p = dimmed();
        for (int i = 0; i < 60; i++) {
            p.dark.touched();
            p.dark.look();
            p.dark.cycled();
            p.pass(10_000);
        }
        assertEquals(Mode.DIM, p.dark.mode());
        assertTrue(p.covered && p.dimmed);
    }

    /** S26 에서 adb 로 상태를 물을 때마다 켜졌다: 명령의 인텐트가 떠 있는 화면을 내렸다 올린다 (onPause → onNewIntent → onResume) */
    @Test void 우리_화면이_잠깐_내려갔다_올라온_것으로는_켜지_않는다() {
        Fake dim = dimmed();
        turnOff();
        for (Fake p : new Fake[]{dim, phone}) {
            Mode before = p.dark.mode();
            Facts in = p.facts, away = new Facts(2, true, false, false, false, false, in.bar());
            for (int i = 0; i < 20; i++) {
                p.facts = away;
                p.dark.look();
                assertEquals(before, p.dark.mode(), "명령이 읽는 때");
                p.pass(500);
                p.facts = in;
                p.dark.look();
                p.pass(500);
            }
            assertEquals(before, p.dark.mode(), "따로따로 잠깐씩은 더하지 않는다");
            p.facts = away;
            p.dark.look();
            p.pass(PhoneDark.AWAY_MS);
            assertEquals(Mode.LIT, p.dark.mode(), "다른 화면이 앞에 왔다");
        }
    }

    @Test void 어둡게만_한_것도_폰의_사정이_바뀌면_켠다() {
        for (Facts to : new Facts[]{new Facts(-1, true, true, false, false, false, Panel.USB_OFF), new Facts(3, true, true, false, false, false, Panel.USB_OFF),
                new Facts(2, true, false, false, false, false, Panel.USB_OFF), new Facts(2, true, true, true, false, false, Panel.USB_OFF),
                new Facts(2, true, true, false, true, false, Panel.USB_OFF), new Facts(2, true, true, false, false, true, Panel.USB_OFF)}) {
            Fake p = dimmed();
            p.facts = to;
            p.dark.look();
            if (!to.front()) p.pass(PhoneDark.AWAY_MS);
            assertEquals(Mode.LIT, p.dark.mode(), to.toString());
            assertFalse(p.covered || p.dimmed);
        }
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
        phone.facts = new Facts(2, false, true, false, false, false, null);
        assertEquals(No.SETTLING, dark.off(), "기준 화면을 맞추는 중");
        phone.facts = FINE;
        assertNull(dark.off());
    }

    @Test void 끄지_않는_까닭() {
        settled();
        Object[][] table = {
                {new Facts(-1, true, true, false, false, false, null), No.NO_MONITOR},
                {new Facts(2, true, false, false, false, false, null), No.NOT_IN_FRONT},
                {new Facts(2, true, true, true, false, false, null), No.ASKING},
                {new Facts(2, true, true, false, true, false, null), No.CALL},
                {new Facts(2, true, true, false, false, true, null), No.PHONE_IS_MONITOR}};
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

    @Test void 다른_화면을_쓰다_돌아오면_그때부터_센다() { waitsAfter(f -> f.facts = new Facts(2, true, false, false, false, false, null)); }
    @Test void 모니터가_없으면_저절로_끄지_않는다() { waitsAfter(f -> f.facts = new Facts(-1, true, true, false, false, false, null)); }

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
