package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

/** Wi-Fi 가 늦게 붙은 폰에서 상주를 다시 띄우는 규칙 (ADR-0076) */
class WifiArrivalTest {
    private static final class Phone implements WifiArrival.Phone {
        boolean use = true;
        Known wireless = Known.ON;
        String missing = "경주 상주";
        int checks;
        /** 이만큼 띄우면 뜬다 */
        int comesUpAt = 1;
        final List<String> launched = new ArrayList<>();
        final List<Runnable> due = new ArrayList<>();
        final List<Long> waits = new ArrayList<>();

        @Override public boolean use() { return use; }
        @Override public Known wireless() { return wireless; }
        @Override public void later(long ms, Runnable r) { waits.add(ms); due.add(r); }
        @Override public void missing(Consumer<String> then) { checks++; then.accept(missing); }
        @Override public void launch(String m) { launched.add(m); if (launched.size() == comesUpAt) missing = null; }

        void run() { while (!due.isEmpty()) due.remove(0).run(); }
    }

    private final Phone phone = new Phone();
    private final WifiArrival arrival = new WifiArrival(phone);

    @Test void 이미_떠_있으면_아무것도_하지_않는다() {
        phone.missing = null;
        arrival.arrived();
        phone.run();
        assertEquals(List.of(), phone.launched);
        assertEquals(1, phone.checks);
    }

    @Test void 없으면_띄우고_떴으면_그만둔다() {
        arrival.arrived();
        phone.run();
        assertEquals(List.of("경주 상주"), phone.launched);
        assertEquals(2, phone.checks, "떴는지 한 번 더 본다");
    }

    @Test void 끝내_안_뜨면_정해_둔_번만_하고_고리가_돌지_않는다() {
        phone.comesUpAt = 99;
        arrival.arrived();
        phone.run();
        assertEquals(WifiArrival.TRIES_MS.length, phone.launched.size());
        assertEquals(List.of(4_000L, 11_000L, 30_000L), phone.waits);
    }

    @Test void 다시_붙으면_앞의_것은_그만둔다() {
        phone.comesUpAt = 99;
        arrival.arrived();
        arrival.arrived();
        phone.run();
        assertEquals(WifiArrival.TRIES_MS.length, phone.launched.size());
    }

    @Test void 쓰지_않거나_꺼진_것을_알면_보지_않고_모르면_본다() {
        phone.use = false;
        arrival.arrived();
        phone.run();
        phone.use = true;
        phone.wireless = Known.OFF;
        arrival.arrived();
        phone.run();
        assertEquals(0, phone.checks);
        phone.wireless = Known.UNKNOWN;
        arrival.arrived();
        phone.run();
        assertTrue(phone.launched.size() == 1);
    }
}
