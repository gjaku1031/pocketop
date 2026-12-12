package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** 나빠진 10초를 망·PC·디코더·표시로 가른다 (#65). 수는 12월의 실제 10초 줄에서 왔다 */
class BadSpellTest {
    private static BadSpell.Ten ten(int fps, int frames) {
        BadSpell.Ten t = new BadSpell.Ten();
        t.fps = fps;
        t.flow = new FrameTrace.Summary();
        t.flow.frames = frames;
        t.paced = new FramePacer.Stats();
        return t;
    }

    private static Set<BadSpell.Cause> of(BadSpell.Ten t) {
        Map<BadSpell.Cause, String> c = BadSpell.causes(t);
        return c.isEmpty() ? Set.of() : EnumSet.copyOf(c.keySet());
    }

    private static Set<BadSpell.Cause> only(BadSpell.Cause c) { return EnumSet.of(c); }

    @Test
    void 보통의_10초는_나쁘지_않다() {
        BadSpell.Ten t = ten(120, 1200);
        t.flow.pcLong = 3;
        t.flow.receivedLong = 16;   // 받음은 좋을 때도 이만큼 흔들린다
        t.flow.heldMaxMs = 19;
        t.paced.dropped = 4;
        t.paced.emptyBeats = 5;
        assertEquals(Set.of(), of(t));
    }

    @Test
    void 손실이_두_번이면_망이다() {
        BadSpell.Ten t = ten(120, 1194);
        t.losses = 2;
        t.lost = 6;
        assertEquals(only(BadSpell.Cause.NET), of(t));
    }

    @Test
    void 손실_없이_몰려_와_버렸으면_망이다() {
        BadSpell.Ten t = ten(120, 1200);
        t.flow.receivedLong = 17;
        t.paced.dropped = 18;
        t.paced.emptyBeats = 18;
        assertEquals(only(BadSpell.Cause.NET), of(t));
    }

    @Test
    void 와이파이가_쉬면_망이다() {
        BadSpell.Ten t = ten(60, 600);
        t.holes = 3;
        assertEquals(only(BadSpell.Cause.NET), of(t));
    }

    @Test
    void PC_가_건너뛰면_PC_다() {
        BadSpell.Ten t = ten(120, 1172);
        t.flow.pcLong = 28;
        t.flow.receivedLong = 30;
        assertEquals(only(BadSpell.Cause.PC), of(t));
    }

    @Test
    void 멈춘_화면의_드문_프레임은_나쁜_것이_아니다() {
        BadSpell.Ten t = ten(120, 217);
        t.flow.pcLong = 176;
        t.flow.receivedLong = 193;
        t.paced.dropped = 42;
        assertEquals(Set.of(), of(t));
    }

    @Test
    void 한_장이_오래_머물면_디코더다() {
        BadSpell.Ten t = ten(120, 1200);
        t.flow.heldMaxMs = 62;
        assertEquals(only(BadSpell.Cause.DECODER), of(t));
    }

    @Test
    void 앞은_다_괜찮은데_화면에만_탈이_나면_표시다() {
        BadSpell.Ten t = ten(120, 1200);
        t.paced.emptyBeats = 20;
        assertEquals(only(BadSpell.Cause.DISPLAY), of(t));
        BadSpell.Ten slow = ten(120, 1200);
        slow.paced.slow = 150;
        assertEquals(only(BadSpell.Cause.DISPLAY), of(slow));
    }

    @Test
    void 자체_페이서를_쓰지_않아도_본다() {
        BadSpell.Ten t = ten(60, 600);
        t.paced = null;
        t.losses = 2;
        assertEquals(only(BadSpell.Cause.NET), of(t));
    }

    @Test
    void 프레임_기록은_나빠질_때마다_한_번만_남긴다() {
        BadSpell.Watch w = new BadSpell.Watch();
        Map<BadSpell.Cause, String> pc = Map.of(BadSpell.Cause.PC, ""), net = Map.of(BadSpell.Cause.NET, "");
        assertEquals(BadSpell.Cause.PC, w.fresh(10_000, pc));
        for (int i = 2; i < 240; i++) assertNull(w.fresh(i * 10_000L, pc), "이어지는 동안은 남기지 않는다");
        assertEquals(BadSpell.Cause.NET, w.fresh(2_400_000, net), "다른 까닭은 새로 남긴다");
        assertEquals(BadSpell.Cause.PC, w.fresh(2_390_000 + BadSpell.Watch.APART_MS + 1, pc));
    }

    @Test
    void 와이파이_채널() {
        assertEquals(6, BadSpell.channel(2437));
        assertEquals(14, BadSpell.channel(2484));
        assertEquals(149, BadSpell.channel(5745));
        assertEquals(5, BadSpell.channel(5975));
        assertEquals("와이파이 -52dBm, 보냄 866·받음 780Mbps, 5745MHz(채널 149)", BadSpell.wifi(-52, 866, 780, 5745));
        assertEquals("와이파이 없음", BadSpell.wifi(-127, -1, -1, -1));
    }
}
