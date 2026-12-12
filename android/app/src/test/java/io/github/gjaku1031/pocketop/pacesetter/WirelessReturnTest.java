package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 폰을 다시 켠 뒤 무선 디버깅을 다시 켜는 규칙 (#18) */
class WirelessReturnTest {
    private static final class Fake implements WirelessReturn.Phone {
        boolean use = true, paired = true, on, done, canWrite = true, wifi = true, trusted = true;
        int turnedOn, asked;
        Runnable waiting, later;

        @Override public boolean use() { return use; }
        @Override public boolean paired() { return paired; }
        @Override public boolean on() { return on; }
        @Override public boolean turnOn() { if (canWrite) { turnedOn++; on = trusted; } return canWrite; }
        @Override public boolean done() { return done; }
        @Override public void markDone() { done = true; }
        @Override public void whenWifi(Runnable r) { waiting = r; if (wifi) connect(); }
        @Override public void later(long ms, Runnable r) { later = r; }
        @Override public void ask() { asked++; }

        void connect() { Runnable r = waiting; waiting = null; if (r != null) r.run(); }
        void settle() { Runnable r = later; later = null; if (r != null) r.run(); }
        /** 폰을 다시 켰다: 안드로이드가 무선 디버깅을 끈다 */
        void reboot() { on = false; done = false; waiting = null; later = null; new WirelessReturn(this).start(); settle(); }
    }

    private final Fake phone = new Fake();

    @Test void 쓰지_않으면_재부팅_뒤_켜지도_알리지도_않는다() {
        phone.use = false;
        phone.canWrite = false;   // 켜져 있었다면 알렸을 폰
        phone.reboot();
        assertEquals(0, phone.turnedOn + phone.asked);
    }

    @Test void 쓰면_재부팅_뒤_다시_켜고_조용하다() {
        phone.reboot();
        assertTrue(phone.on);
        assertEquals(0, phone.asked);
    }

    @Test void 켜지_못하면_한_번_알린다() {
        phone.canWrite = false;
        phone.reboot();
        assertEquals(1, phone.asked);
        new WirelessReturn(phone).start();   // 앱만 다시 떴다
        assertEquals(1, phone.asked);
        phone.canWrite = true;
        phone.trusted = false;   // 처음 보는 와이파이: 안드로이드가 도로 끈다
        phone.reboot();
        assertEquals(2, phone.asked);
    }

    @Test void 사람이_끈_것은_폰을_다시_켤_때까지_그대로_둔다() {
        phone.reboot();
        phone.on = false;   // 은행 앱 때문에 타일로 껐다
        new WirelessReturn(phone).start();
        assertFalse(phone.on);
        phone.reboot();
        assertTrue(phone.on);
    }

    @Test void 와이파이가_붙기를_기다리고_그_사이_끄면_하지_않는다() {
        phone.wifi = false;
        phone.reboot();
        assertEquals(0, phone.turnedOn + phone.asked);
        phone.connect();
        assertTrue(phone.on);
        phone.reboot();
        phone.use = false;
        new WirelessReturn(phone).useChanged();
        phone.connect();
        assertFalse(phone.on);
    }

    @Test void 켠_직후_쓰지_않기로_하면_알리지_않는다() {
        phone.trusted = false;
        new WirelessReturn(phone).start();
        phone.use = false;
        phone.settle();
        assertEquals(0, phone.asked);
    }

    @Test void 쓰기로_바꾸면_바로_켜고_페어링_전이면_두고_본다() {
        phone.done = true;
        new WirelessReturn(phone).useChanged();
        assertTrue(phone.on);
        phone.on = false;
        phone.paired = false;
        new WirelessReturn(phone).useChanged();
        assertEquals(1, phone.turnedOn);
        assertEquals(0, phone.asked);
    }
}
