package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 폰을 다시 켠 뒤 무선 디버깅을 다시 켜는 규칙 (#18) */
class WirelessReturnTest {
    private static final class Fake implements WirelessReturn.Phone {
        boolean use = true, paired = true, on, done, canWrite = true, wifi = true, trusted = true, keptOff, hidden, resident;
        int turnedOn, asked;
        Runnable waiting, later;

        @Override public boolean use() { return use; }
        @Override public boolean paired() { return paired; }
        /** 가려진 폰은 상주가 없으면 모른다 */
        @Override public Known wireless() { return hidden && !resident ? Known.UNKNOWN : Known.of(on); }
        @Override public boolean resident() { return resident; }
        @Override public boolean turnOn() { if (canWrite) { turnedOn++; on = trusted; } return canWrite; }
        @Override public boolean done() { return done; }
        @Override public void markDone() { done = true; }
        @Override public void whenWifi(Runnable r) { waiting = r; if (wifi) connect(); }
        @Override public void later(long ms, Runnable r) { later = r; }
        @Override public void ask() { asked++; }
        @Override public boolean keptOff() { return keptOff; }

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

    @Test void 스스로_끄기가_꺼_두었고_상주가_살면_켜지도_알리지도_않는다() {
        // 결정 131: 상주가 대신하니 켤 까닭이 없다. 앱만 다시 뜬 폰(부팅 뒤 처음 시작)에서
        phone.keptOff = true;
        phone.canWrite = false;   // 켤 일이 있었다면 알렸을 폰
        new WirelessReturn(phone).start();
        phone.settle();
        assertEquals(0, phone.turnedOn + phone.asked);
        assertTrue(phone.done, "이번 부팅에는 했다");
    }

    @Test void 켠_뒤_스스로_끄기가_끄면_켜_달라고_알리지_않는다() {
        phone.trusted = false;   // 켜졌는지 볼 때 꺼져 있다
        new WirelessReturn(phone).start();
        phone.keptOff = true;    // 그사이 상주를 띄우고 스스로 껐다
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

    @Test void 켜졌는지_모르면_켜_두고_상주가_뜨는지_본_뒤에만_알린다() {
        phone.hidden = true;
        phone.reboot();   // settle 한 번: 5초 뒤
        assertEquals(1, phone.turnedOn);
        assertEquals(0, phone.asked, "아직 조르지 않는다");
        phone.resident = true;
        phone.settle();
        assertEquals(0, phone.asked, "상주가 떴다: 켜져 있었다");

        phone.resident = false;
        phone.reboot();
        phone.settle();
        assertEquals(1, phone.asked, "끝내 뜨지 않으면 한 번 알린다");
    }

    @Test void 켜졌는지_모르고_권한도_없으면_바로_꺼졌다고_하지_않는다() {
        phone.hidden = true;
        phone.canWrite = false;
        phone.reboot();
        assertEquals(0, phone.asked);
        phone.settle();
        assertEquals(1, phone.asked);
    }
}
