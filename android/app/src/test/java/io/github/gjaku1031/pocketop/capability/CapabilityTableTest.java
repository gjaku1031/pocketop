package io.github.gjaku1031.pocketop.capability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.capability.Readings.Found;
import io.github.gjaku1031.pocketop.capability.Verdict.State;

import org.junit.jupiter.api.Test;

/** 기기 능력표 (#20) */
class CapabilityTableTest {
    /** 노트20 울트라 (안드로이드 13) 에서 앱이 읽는 것: PRD 13장의 실측 */
    private static final Readings NOTE20 = new Readings(Found.NO, Found.UNKNOWN, Found.YES, true, true, true, true, false, true);

    private static State state(Readings r, Capability c) { return CapabilityTable.of(r).get(c).state(); }

    @Test void 노트20_은_기준_화면과_고주사율만_안_된다() {
        CapabilityTable t = CapabilityTable.of(NOTE20.with(ShellAnswer.parse("pocketop-capability sfdo=no\npocketop-capability hal=no\n")));
        assertEquals(State.NO, t.get(Capability.MONITOR_PACING).state());
        assertEquals(State.NO, t.get(Capability.PLUG_HZ).state());
        assertEquals(State.YES, t.get(Capability.KEY_GRAB).state());
        assertEquals(State.YES, t.get(Capability.GPU).state());
        assertEquals(State.YES, t.get(Capability.WIRELESS_DEBUGGING).state());
        assertEquals(State.YES, t.get(Capability.KEYBOARD_LAYOUT).state(), "배열 읽기는 안드로이드 13 부터다 (#30)");
    }

    @Test void 셸이_답하기_전의_HAL_은_모름이고_숨기지_않는다() {
        Verdict v = CapabilityTable.of(NOTE20).get(Capability.PLUG_HZ);
        assertEquals(State.MAYBE, v.state());
        assertFalse(v.no());
    }

    @Test void 퀄컴이_아니면_셸에_묻지_않아도_고주사율은_안_된다() {
        Readings other = new Readings(Found.NO, Found.UNKNOWN, Found.NO, false, false, true, true, false, true);
        assertEquals(State.NO, state(other, Capability.PLUG_HZ));
        assertEquals(State.NO, state(other, Capability.GPU));
        assertEquals(State.YES, state(other, Capability.NO_DEX));
        assertEquals(State.NO, state(other, Capability.KEY_GRAB));
    }

    @Test void DeX_가_있는_폰은_자동_시작에_달렸다() { assertEquals(State.MAYBE, state(NOTE20, Capability.NO_DEX)); }

    @Test void 로컬_네트워크가_꺼져_있으면_켜는_길을_알리고_셸의_답은_남는다() {
        Readings off = NOTE20.with(ShellAnswer.parse("pocketop-capability sfdo=yes")).localNetwork(false);
        assertEquals(State.YES, state(NOTE20, Capability.LOCAL_NETWORK));
        assertEquals(State.MAYBE, state(off, Capability.LOCAL_NETWORK), "사람이 다시 켤 수 있다");
        assertEquals(State.YES, state(off, Capability.MONITOR_PACING));
    }

    @Test void 가상_머신_판은_드라이버를_빼고_가상_머신을_맨_앞에_말한다() {
        Verdict no = new Verdict(State.NO, io.github.gjaku1031.pocketop.R.string.capability_why_no_wifi);
        CapabilityTable t = CapabilityTable.of(NOTE20, no);
        assertNull(t.get(Capability.GPU));
        assertEquals(Capability.VIRTUAL_MACHINE, t.rows().keySet().iterator().next());
        assertTrue(t.get(Capability.VIRTUAL_MACHINE).no());
        assertEquals(State.YES, t.get(Capability.WIRELESS_DEBUGGING).state());
    }

    @Test void 가상_머신_판의_영상_해독은_모델이_아니라_영상_칩이_있는지다() {
        Verdict vm = new Verdict(State.YES, io.github.gjaku1031.pocketop.R.string.capability_why_in_vm);
        assertEquals("이 폰에 하드웨어 영상 해독기 없음", CapabilityTable.of(NOTE20, vm).get(Capability.VIDEO_DECODE).why());
        Readings chip = new Readings(Found.NO, Found.UNKNOWN, Found.NO, true, true, true, true, true, true);
        assertEquals(State.YES, CapabilityTable.of(chip, vm).get(Capability.VIDEO_DECODE).state());
    }

    @Test void 능력마다_판정과_까닭이_한_줄씩_있다() {
        CapabilityTable t = CapabilityTable.of(NOTE20);
        assertEquals(Capability.values().length - 1, t.rows().size(), "가상 머신은 다른 판의 표에만 있다");
        assertNull(t.get(Capability.VIRTUAL_MACHINE));
        assertEquals(t.rows().size(), t.text().split("\n").length);
        assertTrue(t.text().startsWith("기준 화면을 모니터로: 안 됨 — 이 폰에 sfdo 없음"), t.text());
    }

    @Test void 설정이_기대는_능력() {
        assertEquals(Capability.MONITOR_PACING, PocketopSettings.needs(PocketopSettings.PACESETTER));
        assertEquals(Capability.PLUG_HZ, PocketopSettings.needs(PocketopSettings.MONITOR_HZ));
        assertNull(PocketopSettings.needs(PocketopSettings.MOUSE_SPEED));
    }

    @Test void 영상_해독은_확인한_모델에서만_된다() {
        assertEquals(State.NO, state(NOTE20, Capability.VIDEO_DECODE));
        assertEquals(Capability.VIDEO_DECODE, PocketopSettings.needs(PocketopSettings.VIDEO_DECODE));
        assertTrue(CapabilityTable.videoDecode("SM-S928N"));
        assertFalse(CapabilityTable.videoDecode("SM-N986N"), "앱을 확인한 폰이라도 해독기는 따로 확인한다");
    }

    @Test void 확인된_기기는_모델_번호가_같을_때만() {
        assertTrue(CapabilityTable.confirmed("SM-N986N"));
        assertFalse(CapabilityTable.confirmed("SM-N986B"), "같은 노트20 울트라라도 지역판은 SoC 가 다르다");
    }

    @Test void 셸의_답을_읽고_저장한_글을_되읽는다() {
        ShellAnswer a = ShellAnswer.parse("잡음\r\npocketop-capability sfdo=yes\r\npocketop-capability hal=no\r\n");
        assertEquals(new ShellAnswer(Found.YES, Found.NO), a);
        assertTrue(a.complete());
        assertEquals(a, ShellAnswer.parse(a.save()));
    }

    @Test void 셸이_한쪽만_답하면_모자란_답이고_앱이_읽은_값을_지우지_않는다() {
        ShellAnswer a = ShellAnswer.parse("pocketop-capability hal=yes");
        assertFalse(a.complete());
        assertEquals(Found.NO, NOTE20.with(a).sfdo());
        assertEquals(Found.YES, NOTE20.with(a).hal());
    }
}
