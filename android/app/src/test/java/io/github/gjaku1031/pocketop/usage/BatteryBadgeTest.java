package io.github.gjaku1031.pocketop.usage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.usage.UsageSnapshot.Charge;

import org.junit.jupiter.api.Test;

/** 시계 줄 끝 배터리 (#464): 충전 상태 → 옆 아이콘, 숫자·색 */
class BatteryBadgeTest {
    @Test void 충전_상태_셋은_아무것도_없음_번개_빨간_빗금_콘센트() {
        assertEquals(BatteryBadge.Glyph.NONE, BatteryBadge.of(82, Charge.BATTERY).glyph(), "안 꽂힘");
        BatteryBadge charging = BatteryBadge.of(82, Charge.CHARGING);
        assertEquals(BatteryBadge.Glyph.BOLT, charging.glyph(), "꽂혀서 충전됨");
        assertFalse(charging.glyph().alarm(), "번개는 회색");
        BatteryBadge idle = BatteryBadge.of(82, Charge.PLUGGED_IDLE);
        assertEquals(BatteryBadge.Glyph.PLUG_OFF, idle.glyph(), "꽂혔는데 충전 안 됨");
        assertTrue(idle.glyph().alarm(), "빨강");
        assertEquals("82", idle.number(), "숫자는 % 없이 배터리 안에");
    }

    @Test void 보호_한도에서_멈춤은_회색_콘센트_꽉_참은_아이콘만() {
        BatteryBadge p = BatteryBadge.of(85, Charge.PROTECTED);
        assertEquals(BatteryBadge.Glyph.PLUG, p.glyph());
        assertFalse(p.glyph().alarm());
        assertEquals(BatteryBadge.Glyph.NONE, BatteryBadge.of(100, Charge.FULL).glyph());
        assertTrue(BatteryBadge.of(100, Charge.FULL).visible());
    }

    @Test void 값을_모르면_숨기고_15퍼센트_이하는_숫자_빨강() {
        assertFalse(BatteryBadge.of(-1, Charge.CHARGING).visible());
        assertTrue(BatteryBadge.of(15, Charge.BATTERY).low());
        assertFalse(BatteryBadge.of(16, Charge.BATTERY).low());
        assertEquals(0.5f, BatteryBadge.of(50, Charge.BATTERY).level(), 0.001);
    }

    @Test void 글리프는_내장_Nerd_자리() {
        assertEquals(0xF140B, BatteryBadge.Glyph.BOLT.text.codePointAt(0), "nf-md-lightning_bolt");
        assertEquals(0xF06A6, BatteryBadge.Glyph.PLUG_OFF.text.codePointAt(0), "nf-md-power_plug_off");
        assertEquals(0xF06A5, BatteryBadge.Glyph.PLUG.text.codePointAt(0), "nf-md-power_plug");
    }

    // ================= BatteryManager 값 → 충전 상태 =================
    @Test void 꽂혔는데_멈췄으면_보호가_켜져_있고_한도_근처일_때만_보호() {
        // 12-09 실측: protect_battery=1, threshold=90, NOT_CHARGING, level 89 → 보호
        assertEquals(Charge.PROTECTED, UsageSnapshot.charge(false, false, true, true, false, 1, 90, 89));
        assertEquals(Charge.PROTECTED, UsageSnapshot.charge(false, false, true, true, false, 1, 90, 88), "한도 − 2 까지");
        assertEquals(Charge.PLUGGED_IDLE, UsageSnapshot.charge(false, false, true, true, false, 1, 90, 87), "그보다 낮으면 충전 안 됨");
        assertEquals(Charge.PLUGGED_IDLE, UsageSnapshot.charge(false, false, true, false, false, 1, 90, 89), "NOT_CHARGING 이 아니면 (방전)");
        assertEquals(Charge.PLUGGED_IDLE, UsageSnapshot.charge(false, false, true, true, false, 0, 90, 89), "보호가 꺼져 있으면");
        assertEquals(Charge.PLUGGED_IDLE, UsageSnapshot.charge(false, false, true, true, false, -1, 90, 89), "설정을 모르면 (빨강)");
        assertEquals(Charge.PROTECTED, UsageSnapshot.charge(false, false, true, true, false, 1, -1, 79), "한도 키가 없으면 80");
        assertEquals(Charge.PLUGGED_IDLE, UsageSnapshot.charge(false, false, true, true, false, 1, -1, 77));
        assertEquals(Charge.CHARGING, UsageSnapshot.charge(true, false, true, false, false, 1, 90, 50));
        assertEquals(Charge.FULL, UsageSnapshot.charge(false, true, true, false, false, 1, 90, 100));
        assertEquals(Charge.BATTERY, UsageSnapshot.charge(false, false, false, false, false, 1, 90, 85));
        assertEquals(Charge.UNKNOWN, UsageSnapshot.charge(false, false, false, false, true, -1, -1, -1));
    }
}
