package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.shellworker.WorkerOutputs;
import io.github.gjaku1031.pocketop.text.TestTexts;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** 안드로이드 17 이 가릴 수 있는 디버깅 설정을 켜짐·꺼짐·모름으로 가르는 규칙 (ADR-0076) */
class FlagReadingTest {
    /** 가짜 폰: 진짜 값과 앱에 보이는 값을 따로 둔다 */
    private static final class Phone implements FlagReading.Phone {
        int sdk = 37;
        final Map<DebugFlag, Integer> real = new EnumMap<>(DebugFlag.class);
        final Set<DebugFlag> hidden = EnumSet.noneOf(DebugFlag.class), seen = EnumSet.noneOf(DebugFlag.class);
        boolean unreadable, resident, silent;
        int asked;
        long now = 1_000_000;
        /** 상주가 답하기 직전에 */
        Runnable meanwhile = () -> { };

        Phone() { for (DebugFlag f : DebugFlag.values()) real.put(f, 0); }

        @Override public Integer raw(DebugFlag f) { return unreadable ? null : hidden.contains(f) ? Integer.valueOf(0) : real.get(f); }
        @Override public boolean mayHide() { return sdk >= 37; }
        @Override public boolean seenOn(DebugFlag f) { return seen.contains(f); }
        @Override public void markSeenOn(DebugFlag f) { seen.add(f); }
        @Override public boolean residentAlive() { return resident; }
        @Override public String askResident() {
            asked++;
            if (silent) return null;
            String out = WorkerOutputs.debugFlagsBlock(List.of(real.get(DebugFlag.USB) + "\n", real.get(DebugFlag.WIRELESS) + "\n", real.get(DebugFlag.DEVELOPER) + "\n"));
            meanwhile.run();
            return out;
        }
        @Override public long nowMs() { return now; }

        void set(int usb, int wireless, int developer) {
            real.put(DebugFlag.USB, usb);
            real.put(DebugFlag.WIRELESS, wireless);
            real.put(DebugFlag.DEVELOPER, developer);
        }
        void hideAll() { hidden.addAll(EnumSet.allOf(DebugFlag.class)); }
    }

    private final Phone phone = new Phone();
    private final FlagReading reading = new FlagReading(phone);

    private void known(Known usb, Known wireless, Known developer) {
        assertEquals(List.of(usb, wireless, developer), List.of(reading.known(DebugFlag.USB), reading.known(DebugFlag.WIRELESS), reading.known(DebugFlag.DEVELOPER)));
    }

    // ================= 값 0·1 × 판 16·17 =================
    @Test void 안드로이드_16_이하는_읽은_값_그대로이고_상주에게_묻지도_세지도_않는다() {
        phone.sdk = 36;
        phone.resident = true;
        for (DebugFlag f : DebugFlag.values()) assertEquals(Known.OFF, reading.known(f));
        assertFalse(reading.mayReach(), "꺼져 있으면 붙지 않는다 (예전과 같다)");
        phone.set(1, 1, 1);
        known(Known.ON, Known.ON, Known.ON);
        assertEquals(Set.of(), phone.seen, "적어 둘 것도 없다");
        for (int i = 0; i < 50; i++) { reading.missed(); assertTrue(reading.mayReach(), "켜져 있으면 못 붙어도 쉬게 하지 않는다 (예전과 같다)"); }
        assertFalse(reading.refresh());
        assertFalse(reading.stale(DebugFlag.USB));
        phone.set(1, 0, 1);
        assertEquals(Known.OFF, reading.sure(DebugFlag.WIRELESS));
        assertEquals(0, phone.asked);
    }

    @Test void 안드로이드_17_의_1_은_켜짐이고_0_은_모름이다() {
        known(Known.UNKNOWN, Known.UNKNOWN, Known.UNKNOWN);
        phone.set(1, 1, 1);
        known(Known.ON, Known.ON, Known.ON);
        for (int i = 0; i < 50; i++) { reading.missed(); assertTrue(reading.mayReach(), "켜진 것을 알면 쉬게 하지 않는다"); }
        assertFalse(reading.refresh(), "다 읽히면 상주에게 묻지 않는다");
    }

    @Test void 안드로이드_17_이라도_읽히는_폰은_한_번_켜진_것을_본_뒤로_0_을_꺼짐으로_믿는다() {
        phone.set(0, 1, 1);
        known(Known.UNKNOWN, Known.ON, Known.ON);
        phone.set(0, 0, 1);
        known(Known.UNKNOWN, Known.OFF, Known.ON);
        assertFalse(reading.mayReach(), "꺼진 것을 알면 붙지 않는다 (예전과 같다)");
        assertEquals(FlagReading.Sight.READABLE, reading.sight(DebugFlag.WIRELESS));
        phone.seen.clear();   // 폰을 다시 켰다: 가리기 스위치가 바뀌었을 수 있다
        assertEquals(Known.UNKNOWN, reading.known(DebugFlag.WIRELESS));
    }

    @Test void 읽지_못하면_모름이다() {
        phone.unreadable = true;
        phone.sdk = 36;
        assertEquals(Known.UNKNOWN, reading.known(DebugFlag.WIRELESS));
        assertTrue(reading.mayReach(), "붙어 보는 쪽 (예전과 같다)");
    }

    // ================= 상주에게 묻기 =================
    @Test void 가려진_값은_살아_있는_상주에게_묻는다() {
        phone.hideAll();
        phone.set(1, 1, 1);
        assertEquals(Known.UNKNOWN, reading.sure(DebugFlag.USB), "상주가 없으면 모른다");
        assertEquals(0, phone.asked);
        phone.resident = true;
        assertEquals(Known.ON, reading.sure(DebugFlag.USB));
        known(Known.ON, Known.ON, Known.ON);
        assertEquals(FlagReading.Sight.HIDDEN, reading.sight(DebugFlag.USB));
        reading.sure(DebugFlag.WIRELESS);
        assertEquals(1, phone.asked, "한 번에 셋을 듣는다");
    }

    @Test void 상주가_꺼졌다고_하면_꺼짐이고_가려졌는지는_모른다() {
        phone.hideAll();
        phone.resident = true;
        assertEquals(Known.OFF, reading.sure(DebugFlag.WIRELESS));
        assertFalse(reading.mayReach());
        assertEquals(FlagReading.Sight.UNTOLD, reading.sight(DebugFlag.WIRELESS));
    }

    @Test void 상주가_답하지_못하면_들은_것을_버린다() {
        phone.hideAll();
        phone.set(1, 1, 1);
        phone.resident = true;
        reading.refresh();
        phone.silent = true;
        assertFalse(reading.refresh(), "막 들었으면 다시 묻지 않는다");
        phone.now += FlagReading.JUST_MS;
        assertTrue(reading.refresh());
        known(Known.UNKNOWN, Known.UNKNOWN, Known.UNKNOWN);
    }

    @Test void 상주가_사라지거나_설정이_바뀌면_들은_것을_버린다() {
        phone.hideAll();
        phone.set(1, 1, 1);
        phone.resident = true;
        reading.refresh();
        reading.residentGone();
        assertEquals(Known.UNKNOWN, reading.known(DebugFlag.USB));
        reading.refresh();
        assertEquals(Known.ON, reading.known(DebugFlag.USB));
        reading.changed();
        assertEquals(Known.UNKNOWN, reading.known(DebugFlag.USB));
        phone.set(0, 1, 1);
        assertEquals(Known.OFF, reading.sure(DebugFlag.USB), "바뀐 뒤에는 바로 다시 묻는다");
    }

    @Test void 묻는_사이_바뀌었으면_그_답은_쓰지_않는다() {
        phone.hideAll();
        phone.set(1, 1, 1);
        phone.resident = true;
        phone.meanwhile = reading::changed;
        assertFalse(reading.refresh());
        assertEquals(Known.UNKNOWN, reading.known(DebugFlag.USB));
        phone.meanwhile = () -> { };
        phone.set(0, 1, 1);
        assertEquals(Known.OFF, reading.sure(DebugFlag.USB));
    }

    @Test void 화면은_들은_지_오래됐을_때만_다시_묻게_한다() {
        phone.hideAll();
        assertFalse(reading.stale(DebugFlag.USB), "상주가 없으면 물을 곳이 없다");
        phone.resident = true;
        assertTrue(reading.stale(DebugFlag.USB));
        reading.refresh();
        assertFalse(reading.stale(DebugFlag.USB));
        phone.now += FlagReading.STALE_MS;
        assertTrue(reading.stale(DebugFlag.USB));
        phone.hidden.clear();
        phone.set(1, 1, 1);
        assertFalse(reading.stale(DebugFlag.USB), "읽히는 값은 묻지 않는다");
    }

    @Test void 상주의_답을_읽는다() {
        assertEquals(Map.of(), FlagReading.parse(null));
        assertEquals(Map.of(), FlagReading.parse("cmd: Failure calling service settings\n"));
        assertEquals(Map.of(DebugFlag.USB, Known.ON, DebugFlag.WIRELESS, Known.OFF),
                FlagReading.parse("pocketop-debug adb_enabled=1\npocketop-debug adb_wifi_enabled=null\npocketop-debug development_settings_enabled=Security exception\npocketop-debug other=1\n"),
                "한 번도 켜지 않은 값은 꺼짐, 못 읽은 값과 모르는 이름은 넘긴다");
    }

    // ================= 셸에 붙어 보기 =================
    @Test void 붙으면_무선_디버깅은_켜진_것이고_못_붙으면_여전히_모른다() {
        phone.hideAll();
        assertTrue(reading.mayReach(), "모르면 한 번은 붙어 본다");
        reading.reached();
        assertEquals(Known.ON, reading.known(DebugFlag.WIRELESS));
        assertEquals(Known.UNKNOWN, reading.known(DebugFlag.USB), "USB 디버깅은 붙은 것으로 알 수 없다");
        reading.missed();
        assertEquals(Known.UNKNOWN, reading.known(DebugFlag.WIRELESS), "거절이 아니라 답이 없었다 (시한 넘김 포함)");
        assertFalse(reading.mayReach(), "방금 헛되이 두드렸다");
        phone.now += ShellTries.FIRST_MS;
        assertTrue(reading.mayReach());
    }

    @Test void 꺼진_채_모르는_폰을_두드리는_횟수에는_끝이_있다() {
        phone.hideAll();
        int firstHour = 0, day = 0;
        // 1초마다 셸이 필요한 일이 온다고 쳐도
        for (long end = phone.now + 24 * 60 * 60_000L, hour = phone.now + 60 * 60_000L; phone.now < end; phone.now += 1_000) {
            if (!reading.mayReach()) continue;
            day++;
            if (phone.now < hour) firstHour++;
            reading.missed();
        }
        assertTrue(firstHour <= 10, "첫 한 시간 " + firstHour + "번");
        assertTrue(day <= 34, "하루 " + day + "번");
    }

    @Test void 설정이_바뀌었다는_소식이_오면_쉬지_않고_바로_붙어_본다() {
        phone.hideAll();
        for (int i = 0; i < 5; i++) reading.missed();
        assertFalse(reading.mayReach());
        reading.changed();
        assertTrue(reading.mayReach());
    }

    @Test void 꽂음과_Wi_Fi_는_1분에_한_번만_쉬는_것을_건너뛴다() {
        phone.hideAll();
        for (int i = 0; i < 12; i++) reading.missed();
        reading.nudge();
        assertFalse(reading.mayReach(), "방금 헛되이 붙어 봤다");
        phone.now += ShellTries.NUDGE_MS;
        reading.nudge();
        assertTrue(reading.mayReach());
        reading.missed();
        phone.now += ShellTries.NUDGE_MS;
        assertFalse(reading.mayReach(), "쉬는 길이는 이어진다: 꽂음이 처음으로 돌리지 않는다");
    }

    @Test void 상태_출력의_줄은_읽힘과_가려짐을_가른다() {
        phone.hideAll();
        phone.hidden.remove(DebugFlag.DEVELOPER);
        phone.set(0, 1, 1);
        phone.resident = true;
        reading.refresh();
        TestTexts.use("en");
        try {
            assertEquals("Debugging settings as apps see them: developer options readable · USB debugging not known (reads as off) · wireless debugging hidden (on, but reads as off)",
                    DebugFlags.sightLine(reading.sight(DebugFlag.DEVELOPER), reading.sight(DebugFlag.USB), reading.sight(DebugFlag.WIRELESS)));
        } finally {
            TestTexts.use("ko");
        }
    }
}
