package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 자체 페이서 (#151·#217): 디코더가 내놓은 프레임마다 SurfaceFlinger 가 집을 박자를 하나씩 정해 준다.
 * 시각은 모두 테스트가 준다. 박자는 모니터 vsync 16.6804ms (기준 화면이 모니터, ADR-0025), 스트림도 같은 주사율,
 * SurfaceFlinger 는 표시 한 박자 앞에서 버퍼를 집는다.
 */
class FramePacerTest {
    private static final long MS = 1_000_000L;
    private static final long TICK = 16_680_400L;
    /** SurfaceFlinger 가 버퍼를 집는 시각 가운데 하나와, 그때 집은 것이 표시되는 시각 */
    private static final long LATCH0 = 1_000 * MS, PRESENT0 = LATCH0 + TICK;
    private static final long MARGIN = 1 * MS, SLACK = 20 * MS;
    /** 스트림 PC 의 시계는 폰과 다른 곳에서 시작한다 */
    private static final long PC0 = 7_000_000 * MS;
    /** 제때 온 첫 프레임이 나오는 때: 집는 시각 5ms 앞. 받이 20ms 를 채우려면 한 박자 뒤(21.68ms 뒤)에 집힌다 */
    private static final long T0 = LATCH0 - 5 * MS;
    private static final long HELD0 = 5 * MS + TICK;

    private final FramePacer pacer = heard();

    private static FramePacer heard() {
        FramePacer p = new FramePacer(MARGIN, SLACK, TICK);
        p.vsync(LATCH0, PRESENT0, TICK);
        return p;
    }

    /** k 번째 프레임이 lateNs 만큼 늦게 나왔다 (PC 는 고르게 찍었다) */
    private FramePacer.Slot frame(int k, long lateNs) {
        return pacer.plan(T0 + k * TICK + lateNs, PC0 + k * TICK);
    }

    /** 0 번째부터 n 장을 제때 보낸다 */
    private void steady(int n) {
        for (int k = 0; k < n; k++) assertEquals(PRESENT0 + (k + 1) * TICK, frame(k, 0).presentNs, k + " 번째");
    }

    @Test
    void 박자를_아직_모르면_정해_주지_않는다() {
        FramePacer deaf = new FramePacer(MARGIN, SLACK, TICK);

        assertNull(deaf.plan(T0, PC0), "null = 지금 바로 보낸다");
        assertEquals(0, FramePacer.stampOf(null));
    }

    @Test
    void 새로_시작하는_프레임은_늦음_받이를_채우는_첫_박자에_놓는다() {
        FramePacer.Slot slot = frame(0, 0);

        assertEquals(LATCH0 + TICK, slot.latchNs, "5ms 앞의 박자는 받이 20ms 에 모자라 그다음 박자");
        assertEquals(PRESENT0 + TICK, slot.presentNs);
        assertEquals(PRESENT0 + TICK / 2, slot.stampNs, "표시 시각표는 그 박자와 앞 박자의 가운데: 앞 박자에는 집히지 않고 이 박자에는 집힌다");
        assertEquals(PRESENT0 + TICK / 2, FramePacer.stampOf(slot));
        assertEquals(LATCH0, heard().plan(LATCH0 - SLACK, PC0).latchNs, "받이만큼 앞이면 그 박자");
    }

    @Test
    void 이어진_프레임은_이어진_박자에_놓는다_조금_늦게_나와도() {
        frame(0, 0);

        assertEquals(PRESENT0 + 2 * TICK, frame(1, 0).presentNs);
        assertEquals(PRESENT0 + 3 * TICK, frame(2, 15 * MS).presentNs, "받이(21.68ms) 안으로 늦은 프레임은 제 박자에 닿는다");
        assertEquals(PRESENT0 + 4 * TICK, frame(3, -3 * MS).presentNs, "일찍 나와도 앞 프레임의 다음 박자");
        FramePacer.Stats s = pacer.stats();
        assertEquals(0, s.pushed);
        assertEquals(1, s.fresh);
        assertEquals(15.0, s.lateMaxMs, 0.001);
    }

    @Test
    void 받이를_넘게_늦은_프레임은_다음_박자로_밀리고_뒤_프레임은_그_뒤에_이어진다() {
        steady(3);

        // 받이 21.68ms 에서 23ms 늦었다: 제 박자(집는 시각 1.32ms 지남)를 놓쳤다
        FramePacer.Slot late = frame(3, 23 * MS);
        FramePacer.Slot next = frame(4, 0);

        assertEquals(PRESENT0 + 5 * TICK, late.presentNs, "한 박자 밀렸다 (PRESENT0+4 는 새 프레임 없이 지나간다)");
        assertEquals(PRESENT0 + 6 * TICK, next.presentNs, "버리지 않는다: 뒤의 프레임은 한 박자 깊어진 받이로 이어진다");
        FramePacer.Stats s = pacer.stats();
        assertEquals(1, s.pushed);
        assertEquals(1, s.emptyBeats);
        assertEquals(0, s.dropped);
    }

    @Test
    void 닿는_여유_안으로_다가온_박자는_닿지_못한_것으로_본다() {
        steady(3);

        assertEquals(PRESENT0 + 4 * TICK, frame(3, HELD0 - MARGIN).presentNs, "여유만큼 앞이면 아직 닿는다");
        assertEquals(PRESENT0 + 6 * TICK, frame(4, HELD0 - MARGIN + 1).presentNs, "1ns 더 늦으면 다음 박자");
    }

    @Test
    void 스트림_PC_가_프레임을_건너뛰면_건너뛴_만큼_박자를_띄워_잇는다_받이는_그대로다() {
        steady(3);
        frame(3, 23 * MS);                                  // 밀려서 받이가 한 박자 깊어졌다 (PRESENT0+5)
        frame(4, 0);

        // PC 가 한 장을 건너뛰었다 (5 번째가 없다). 6 번째는 제때 나왔다: 앞 프레임의 두 박자 뒤
        FramePacer.Slot after = frame(6, 0);
        // 두 장을 건너뛰고 15ms 늦게 나왔다: 깊어진 받이(38.36ms)가 받는다
        FramePacer.Slot late = frame(9, 15 * MS);

        assertEquals(PRESENT0 + 8 * TICK, after.presentNs);
        assertEquals(PRESENT0 + 11 * TICK, late.presentNs);
        FramePacer.Stats s = pacer.stats();
        assertEquals(1, s.fresh, "새로 시작은 처음 한 번뿐이다");
        assertEquals(2, s.stepped);
        assertEquals(1, s.pushed, "건너 이은 것은 밀린 것이 아니다");
        assertEquals(0, s.pulled + s.dropped);
    }

    @Test
    void 깊어진_받이가_1분_동안_쓰이지_않았을_때_건너_이은_자리면_버리지_않고_빈_박자를_줄여_당긴다() {
        steady(3);
        frame(3, 23 * MS);                                  // 밀림: 받이 38.36ms
        int perMinute = (int) (FramePacer.SETTLE_NS / TICK);

        // 30fps 영상처럼 두 프레임마다 온다. 깊어진 받이로는 k 번째가 PRESENT0+(k+2) 에 선다 (제자리보다 한 박자 뒤)
        int k = 4;
        for (; k < 4 + perMinute - 2; k += 2) assertEquals(PRESENT0 + (k + 2) * TICK, frame(k, 0).presentNs, k + " 번째: 1분이 되기 전에는 그대로");
        // 1분이 차는 프레임은 두 박자 뒤가 아니라 한 박자 뒤에 놓는다
        FramePacer.Slot slot = frame(k, 0);
        while (slot.presentNs == PRESENT0 + (k + 2) * TICK) {
            assertTrue((k += 2) < 4 + perMinute + 8, "1분이 지났는데 당기지 않는다");
            slot = frame(k, 0);
        }
        FramePacer.Slot next = frame(k + 2, 0);

        assertEquals(PRESENT0 + (k + 1) * TICK, slot.presentNs, "받이가 처음(21.68ms)으로 돌아왔다");
        assertEquals(PRESENT0 + (k + 3) * TICK, next.presentNs);
        FramePacer.Stats s = pacer.stats();
        assertEquals(1, s.pulled);
        assertEquals(0, s.dropped);
    }

    /** 30fps 영상: 스트림 PC 는 두 프레임마다 찍는다. n 번째 영상 프레임이 lateNs 늦게 나왔고, PC 가 찍은 때가 shiftNs 흔들렸다 */
    private FramePacer.Slot video(FramePacer p, long t0, int n, long lateNs, long shiftNs) {
        return p.plan(t0 + 2 * n * TICK + shiftNs + lateNs, PC0 + 2 * n * TICK + shiftNs);
    }

    @Test
    void 두_프레임마다_오는_영상은_두_박자마다_놓는다_받이가_경계에_걸려_있어도() {
        // 제때 온 프레임의 받이가 꼭 slack 언저리다 (집는 시각 20.2ms 앞). PC 가 찍는 때가 ±0.6ms 흔들리면 "받이가 slack 이상인 첫 박자" 가
        // 프레임마다 이웃 박자를 오간다: 프레임마다 새로 시작하면 2·2 로 온 영상이 3·1 로 보인다 (#285)
        long t0 = LATCH0 - SLACK - 200_000;
        FramePacer.Slot first = video(pacer, t0, 0, 0, 0);

        for (int n = 1; n <= 40; n++) {
            long shift = n % 2 == 0 ? 600_000 : -600_000;
            assertEquals(first.presentNs + 2 * n * TICK, video(pacer, t0, n, 0, shift).presentNs, n + " 번째");
        }
        FramePacer.Stats s = pacer.stats();
        assertEquals(1, s.fresh);
        assertEquals(40, s.stepped);
        assertEquals(0, s.pushed + s.pulled + s.dropped);
    }

    @Test
    void 영화_박자_2_3_으로_오는_영상은_그_간격대로_놓는다() {
        // 24fps 영상을 60Hz 화면에 띄우면 PC 는 2·3 프레임을 번갈아 보낸다
        FramePacer.Slot first = frame(0, 0);
        int k = 0;
        long beats = 0;
        for (int n = 1; n <= 30; n++) {
            int step = n % 2 == 1 ? 2 : 3;
            k += step;
            beats += step;
            assertEquals(first.presentNs + beats * TICK, frame(k, n % 3 * MS).presentNs, n + " 번째");
        }
        assertEquals(30, pacer.stats().stepped);
    }

    @Test
    void 건너_이은_프레임이_늦게_나오면_버리지_않고_늦게_놓고_다음_프레임은_제자리로_당긴다() {
        FramePacer.Slot first = video(pacer, T0, 0, 0, 0);
        video(pacer, T0, 1, 0, 0);

        // 받이 21.68ms 에서 50ms 늦었다: 제 박자와 그 뒤 박자를 놓치고 두 박자 늦게 선다. 60fps 로 이어진 프레임이면 넘쳐 버렸을 깊이(55ms)다
        FramePacer.Slot late = video(pacer, T0, 2, 50 * MS, 0);
        FramePacer.Slot next = video(pacer, T0, 3, 0, 0);
        FramePacer.Slot after = video(pacer, T0, 4, 0, 0);

        assertEquals(first.presentNs + 6 * TICK, late.presentNs, "버리면 네 박자가 빈다: 늦게라도 보인다");
        assertEquals(first.presentNs + 7 * TICK, next.presentNs, "제자리(+6)는 늦은 프레임이 썼다: 한도를 넘는 받이(55ms)를 빈 박자를 줄여 당긴다");
        assertEquals(first.presentNs + 9 * TICK, after.presentNs, "그 뒤는 한 박자 깊어진 받이(38.36ms)로 이어진다: 한 번 밀린 것과 같다");
        FramePacer.Stats s = pacer.stats();
        assertEquals(1, s.pushed);
        assertEquals(2, s.emptyBeats);
        assertEquals(1, s.pulled);
        assertEquals(0, s.dropped);
    }

    @Test
    void 건너_이은_프레임도_건너뛴_박자보다_더_늦으면_버린다() {
        video(pacer, T0, 0, 0, 0);
        video(pacer, T0, 1, 0, 0);

        // 망이 멈췄다 몰려 온 프레임: 70ms 늦었다. 놓으면 받이가 한도(20 + 25.02 + 건너뛴 한 박자 16.68)를 넘는다
        assertSame(FramePacer.DROP, video(pacer, T0, 2, 70 * MS, 0));
        assertEquals(1, pacer.stats().flooded);
    }

    @Test
    void 네_프레임_넘게_벌어진_간격은_건너_잇지_않고_새로_시작한다_깊어진_받이를_되돌린다() {
        steady(3);
        frame(3, 23 * MS);                                  // 밀려서 받이가 한 박자 깊어졌다 (PRESENT0+5)

        // 네 프레임 뒤 (15fps 영상의 간격): 깊어진 받이 그대로 잇는다
        FramePacer.Slot stepped = frame(7, 0);
        // 다섯 프레임 뒤에 찍혔다 (멈춘 화면을 스트림 PC 가 다시 보낸 것): 새로 시작해 받이 21.68ms 의 박자로 돌아간다
        FramePacer.Slot fresh = frame(12, 0);

        assertEquals(PRESENT0 + 9 * TICK, stepped.presentNs);
        assertEquals(PRESENT0 + 13 * TICK, fresh.presentNs, "깊어진 채였다면 PRESENT0+14");
        FramePacer.Stats s = pacer.stats();
        assertEquals(2, s.fresh);
        assertEquals(1, s.stepped);
    }

    @Test
    void 새로_시작하는_프레임이_늦게_나왔으면_늦은_만큼은_받이에서_쓴다() {
        steady(10);

        // PC 가 한 장 건너뛴 뒤의 프레임이 10ms 늦게 나왔다: 제때 왔다면 받았을 박자 그대로다 (기다림은 11.68ms)
        FramePacer.Slot slot = frame(11, 10 * MS);
        // 그 뒤로 제때 나온 프레임들의 받이는 처음과 같다
        FramePacer.Slot next = frame(12, 0);

        assertEquals(PRESENT0 + 12 * TICK, slot.presentNs);
        assertEquals(PRESENT0 + 13 * TICK, next.presentNs);
    }

    @Test
    void 받이가_한도를_넘게_깊어지면_넘는_만큼_버린다() {
        steady(3);
        frame(3, 23 * MS);                                  // 한 번 밀림: 받이 38.36ms (한도 20 + 25.02 안)

        // 또 한 번 받이(38.36ms)를 넘게 늦었다: 밀리면 55ms 라 한도를 넘는다
        assertSame(FramePacer.DROP, frame(4, 40 * MS), "밀린 프레임 자신이 버려진다: 보내면 뒤의 프레임이 모두 55ms 를 기다린다");
        assertEquals(-1, FramePacer.stampOf(FramePacer.DROP));
        // 디코더는 차례로 내놓으니 다음 프레임도 24ms 늦다: 버린 프레임이 놓친 박자(PRESENT0+6)는 비고 그다음 박자에 선다
        assertEquals(PRESENT0 + 7 * TICK, frame(5, 24 * MS).presentNs);
        assertEquals(PRESENT0 + 8 * TICK, frame(6, 0).presentNs, "받이는 38.36ms 그대로다: 한 장을 버린 만큼만 당겨졌다");
        FramePacer.Stats s = pacer.stats();
        assertEquals(1, s.flooded);
        assertEquals(1, s.dropped);
        assertEquals(2, s.pushed);
    }

    @Test
    void 망이_멈췄다_몰려_온_프레임은_받이가_한도_안에_들_때까지_버린다() {
        steady(3);

        // 80ms 멈췄다가 다섯 장이 2ms 간격으로 왔다. 스트림 PC 는 고르게 찍었다
        long burst = T0 + 3 * TICK + 80 * MS;
        FramePacer.Slot a = pacer.plan(burst, PC0 + 3 * TICK);
        FramePacer.Slot b = pacer.plan(burst + 2 * MS, PC0 + 4 * TICK);
        FramePacer.Slot c = pacer.plan(burst + 4 * MS, PC0 + 5 * TICK);
        FramePacer.Slot d = pacer.plan(burst + 6 * MS, PC0 + 6 * TICK);
        FramePacer.Slot e = pacer.plan(burst + 8 * MS, PC0 + 7 * TICK);
        // 그 뒤로는 거의 제때 (디코더는 차례로 내놓는다: 앞 프레임보다 먼저 나오지는 않는다)
        FramePacer.Slot f = frame(8, 6 * MS);

        assertSame(FramePacer.DROP, a, "80ms 늦은 프레임을 보내면 뒤의 프레임이 모두 80ms 넘게 기다린다");
        assertSame(FramePacer.DROP, b);
        assertSame(FramePacer.DROP, c, "50.6ms 늦은 프레임: 보내면 받이가 55ms 다");
        assertNotSame(FramePacer.DROP, d, "36ms 늦은 프레임부터는 한도 안이다 (받이 38.36ms)");
        assertEquals(d.presentNs + TICK, e.presentNs);
        assertEquals(e.presentNs + TICK, f.presentNs);
        long held = f.latchNs - (T0 + 8 * TICK);
        assertTrue(held <= SLACK + TICK * FramePacer.SPAN_PERCENT / 100 + MS, "받이 " + held / 1e6);
        assertEquals(3, pacer.stats().flooded);
    }

    @Test
    void 스트림이_0_1초_넘게_멈췄다_돌아오면_늦은_프레임이라도_보내고_새로_시작한다() {
        steady(3);

        // 망의 길이 바뀌어 프레임이 모두 200ms 늦게 오기 시작했다: 옛 바닥으로는 모두 "받이를 넘게 늦은" 프레임이다
        FramePacer.Slot first = frame(3, 200 * MS);
        FramePacer.Slot second = frame(4, 200 * MS);

        assertNotSame(FramePacer.DROP, first, "줄곧 버리지 않는다");
        assertTrue(first.latchNs - (T0 + 3 * TICK + 200 * MS) >= SLACK, "새 바닥에서 받이를 다시 잡는다");
        assertEquals(first.presentNs + TICK, second.presentNs);
    }

    @Test
    void 밀려서_깊어진_받이가_1분_동안_쓰이지_않으면_한_장_버려_당긴다() {
        steady(3);
        frame(3, 23 * MS);                                  // 밀림: 받이 38.36ms
        int perMinute = (int) (FramePacer.SETTLE_NS / TICK);

        int k = 4;
        for (; k < 4 + perMinute; k++) assertNotSame(FramePacer.DROP, frame(k, 10 * MS), k + " 번째: 1분이 되기 전에는 그대로");
        // 1분 동안 가장 늦은 프레임이 10ms: 한 박자 앞(받이 21.68ms)에도 모두 닿았다. 1분이 차는 프레임에서 버린다
        while (frame(k, 0) != FramePacer.DROP) assertTrue(++k < 4 + perMinute + 4, "1분이 지났는데 당기지 않는다");
        k++;
        assertEquals(PRESENT0 + (k + 1) * TICK, frame(k, 0).presentNs, "받이가 처음(21.68ms)으로 돌아왔다");
        FramePacer.Stats s = pacer.stats();
        assertEquals(1, s.drained);
        assertEquals(0, s.flooded);
    }

    @Test
    void 깊어진_받이를_쓰는_프레임이_있었으면_당기지_않는다() {
        steady(3);
        frame(3, 23 * MS);                                  // 밀림: 받이 38.36ms
        int perMinute = (int) (FramePacer.SETTLE_NS / TICK);

        // 1분 사이에 22ms 늦은 프레임이 하나 있었다: 받이가 21.68ms 였다면 또 밀렸다
        for (int k = 4; k < 4 + 2 * perMinute + 10; k++) {
            assertNotSame(FramePacer.DROP, frame(k, k % perMinute == 100 ? 22 * MS : 0), k + " 번째");
        }
        assertEquals(0, pacer.stats().dropped);
    }

    @Test
    void 새로_시작한_자리의_받이는_쓰이지_않아도_당기지_않는다() {
        // 새로 시작한 받이는 slack ~ slack + 한 박자: 당기면 slack 보다 얕아진다
        int frames = (int) (3 * FramePacer.SETTLE_NS / TICK);

        for (int k = 0; k < frames; k++) assertNotSame(FramePacer.DROP, frame(k, 0), k + " 번째");
    }

    @Test
    void 스트림이_박자보다_빠르면_받이가_한도에_닿을_때마다_한_장씩_버린다() {
        // 60.000fps 스트림에 59.951Hz 박자 (PC 세션에 이어 붙어 요청한 주사율이 듣지 않았다): 20초에 한 장이 남는다
        long frame = 1_000_000_000L / 60;
        FramePacer p = new FramePacer(MARGIN, SLACK, frame);
        int frames = 130 * 60, dropped = 0;
        long maxWait = 0;
        for (int k = 0; k < frames; k++) {
            long now = T0 + k * frame;
            p.vsync(LATCH0 + (now - LATCH0) / TICK * TICK, PRESENT0 + (now - LATCH0) / TICK * TICK, TICK);
            FramePacer.Slot slot = p.plan(now, PC0 + k * frame);
            if (slot == FramePacer.DROP) dropped++;
            else maxWait = Math.max(maxWait, slot.latchNs - now);
        }

        // 받이가 21.68ms 에서 한도(46ms)까지 자라는 데 30초, 그 뒤로 20초에 한 장 (60.000 − 59.951 = 0.049장/초)
        assertEquals(5, dropped);
        assertTrue(maxWait <= SLACK + TICK * FramePacer.SPAN_PERCENT / 100 + 2 * MS, "기다림 최대 " + maxWait / 1e6);
    }

    @Test
    void 스트림이_박자보다_조금_느리면_받이가_줄다가_한_박자_밀리기를_되풀이하고_버리지_않는다() {
        // 모니터에서 잰 주사율보다 3mHz 느리게 받는다 (50ppm, StreamSettings.MONITOR_FPS_UNDER_MILLIHZ): 받이가 1분에 3ms 씩 준다
        long frame = TICK + TICK / 20_000;
        FramePacer p = new FramePacer(MARGIN, SLACK, frame);
        int frames = 20 * 60 * 60;
        long minWait = Long.MAX_VALUE, maxWait = 0;
        for (int k = 0; k < frames; k++) {
            long now = T0 + k * frame;
            p.vsync(LATCH0 + (now - LATCH0) / TICK * TICK, PRESENT0 + (now - LATCH0) / TICK * TICK, TICK);
            FramePacer.Slot slot = p.plan(now, PC0 + k * frame);
            assertNotSame(FramePacer.DROP, slot, k + " 번째");
            minWait = Math.min(minWait, slot.latchNs - now);
            maxWait = Math.max(maxWait, slot.latchNs - now);
        }
        FramePacer.Stats s = p.stats();

        // 20분에 박자 3.6개가 남는다: 처음 받이 21.68ms 가 닿는 여유까지 주는 데 6.9분, 그 뒤로 5.6분마다
        assertEquals(3, s.pushed);
        assertEquals(3, s.emptyBeats);
        assertEquals(0, s.dropped);
        assertTrue(minWait >= MARGIN && minWait < MARGIN + MS, "기다림 최소 " + minWait / 1e6);
        assertTrue(maxWait <= HELD0, "기다림 최대 " + maxWait / 1e6 + ": 밀린 뒤에도 처음 받이를 넘지 않는다");
    }

    @Test
    void 박자_소식이_한동안_없어도_마지막_소식에서_박자를_이어_센다() {
        // 100 박자 뒤, 집는 시각 5ms 앞에 나온 첫 프레임
        assertEquals(PRESENT0 + 101 * TICK, pacer.plan(T0 + 100 * TICK, PC0).presentNs);
        // 소식보다 앞선 박자도 같다: Choreographer 는 한 박자 뒤에 집힐 프레임의 시각을 알려 준다
        assertEquals(PRESENT0, heard().plan(T0 - TICK, PC0).presentNs);
    }

    @Test
    void 박자_길이를_받지_못하면_소식_사이의_간격에서_읽는다() {
        FramePacer p = new FramePacer(MARGIN, SLACK, TICK);
        p.vsync(LATCH0, PRESENT0, 0);
        assertNull(p.plan(T0, PC0), "소식 하나로는 박자 길이를 모른다");

        p.vsync(LATCH0 + TICK, PRESENT0 + TICK, 0);
        assertEquals(PRESENT0 + 3 * TICK, p.plan(T0 + 2 * TICK, PC0).presentNs);

        // 소식을 두 번 건너뛰고 받아도(세 박자 뒤) 박자 길이는 그대로다
        p.vsync(LATCH0 + 4 * TICK, PRESENT0 + 4 * TICK, 0);
        assertEquals(TICK, p.periodNs());
    }

    @Test
    void 박자_소식이_조금_어긋나게_다시_와도_같은_박자를_두_번_주지_않는다() {
        FramePacer.Slot first = frame(0, 0);

        // SurfaceFlinger 가 박자 예측을 0.3ms 고쳤다 (같은 박자를 가리킨다)
        pacer.vsync(LATCH0 + 300_000, PRESENT0 + 300_000, TICK);
        FramePacer.Slot second = frame(1, 0);

        assertEquals(PRESENT0 + TICK, first.presentNs);
        assertEquals(PRESENT0 + 300_000 + 2 * TICK, second.presentNs);
    }

    @Test
    void 박자가_스트림보다_느리면_시각표_없이_보내고_경고할_것을_센다() {
        // 화면이 48Hz 로 돈다 (또는 앱의 박자가 낮게 묶였다): 60fps 스트림이 박자보다 잦아 박자마다 한 장으로는 다 보낼 수 없다.
        // 시각표를 달면 줄에 선 옛 프레임이 표시되고 새 것이 버려진다. 시각표 없이 보내면 박자마다 가장 새 것이 표시된다
        long tick = 20_833_000L;
        pacer.vsync(LATCH0, LATCH0 + tick, tick);

        for (int k = 0; k < 60; k++) assertNull(frame(k, 0), "null = 시각표 없이 지금 바로 보낸다");

        FramePacer.Stats s = pacer.stats();
        assertEquals(60, s.slow);
        assertEquals(0, s.dropped, "페이서가 버린 것으로 세지 않는다");
        assertTrue(s.toString().contains("박자 느림 60"), s.toString());
        assertTrue(s.warning().contains("48.00") && s.warning().contains("59.95") && s.warning().contains("60장"), s.warning());
    }

    @Test
    void 박자가_스트림과_거의_같으면_느린_박자로_보지_않는다() {
        // 폰 박자(16.646ms)에 59.951fps 스트림, 모니터 박자에 60.000fps 스트림: 어긋남은 받이가 감당한다. 경고할 일이 아니다
        FramePacer p = new FramePacer(MARGIN, SLACK, 1_000_000_000L / 60);
        p.vsync(LATCH0, PRESENT0, TICK);

        assertEquals(PRESENT0 + TICK, p.plan(T0, PC0).presentNs);
        assertEquals(0, p.stats().slow);
    }

    @Test
    void 닿는_여유는_한_박자를_넘지_않는다() {
        // 여유 16ms 는 60Hz 에서는 한 박자 안이지만 120Hz(8.333ms)에서는 두 박자에 가깝다: 닿을 박자를 하나 넘게 미루지 않는다
        long tick = 8_333_000L;
        FramePacer p = new FramePacer(16 * MS, 0, tick);
        p.vsync(LATCH0, LATCH0 + tick, tick);

        assertEquals(LATCH0 + tick, p.plan(LATCH0 - 9 * MS, PC0).presentNs, "집는 시각 9ms 앞이면 한 박자(8.333ms)의 여유로는 닿는다");
        assertEquals(tick, p.stats().marginNs, "센 것에는 실제로 쓴 여유를 적는다");
    }

    // ================= 박자 길이에 비례하는 기본 받이 (#270) =================
    @Test
    void 기본_받이는_60Hz_박자에서는_그대로다() {
        assertEquals(16 * MS, FramePacer.scaled(16 * MS, TICK), "QHD 60 모니터의 실제 박자 (59.951Hz)");
        assertEquals(1 * MS, FramePacer.scaled(1 * MS, 16_666_667L));
        assertEquals(16 * MS, FramePacer.scaled(16 * MS, 16_600_000L), "60Hz 에서 1% 안이면 그대로");
        assertEquals(16 * MS, FramePacer.scaled(16 * MS, 20 * MS), "60Hz 보다 느린 박자에서 늘리지 않는다");
        assertEquals(16 * MS, FramePacer.scaled(16 * MS, 0), "박자를 모르면 그대로");

        // 같은 기록을 비례하는 페이서와 고정 값 페이서에 흘리면 60Hz 에서는 박자마다 같은 답이다
        FramePacer scaled = new FramePacer(MARGIN, SLACK, TICK, true);
        scaled.vsync(LATCH0, PRESENT0, TICK);
        long[] late = {0, 3 * MS, 0, 25 * MS, 0, 0, 9 * MS, 0, 40 * MS, 0};
        for (int k = 0; k < late.length; k++) {
            FramePacer.Slot a = frame(k, late[k]), b = scaled.plan(T0 + k * TICK + late[k], PC0 + k * TICK);
            assertEquals(FramePacer.stampOf(a), FramePacer.stampOf(b), k + " 번째");
        }
        FramePacer.Stats st = scaled.stats();
        assertEquals(MARGIN, st.marginNs);
        assertEquals(SLACK, st.slackNs);
    }

    @Test
    void 기본_받이는_120Hz_박자에서_박자_길이에_비례하고_닿는_여유는_그대로다() {
        long tick = 8_333_480L;   // 연결 순간 경주로 120Hz 에 붙은 모니터 (119.998Hz)
        assertEquals(8_000_140L, FramePacer.scaled(16 * MS, tick), "받이 16ms → 8.0ms");

        FramePacer scaled = new FramePacer(1 * MS, 16 * MS, tick, true), fixed = new FramePacer(1 * MS, 16 * MS, tick);
        scaled.vsync(LATCH0, LATCH0 + tick, tick);
        fixed.vsync(LATCH0, LATCH0 + tick, tick);
        // 집는 시각 1ms 앞에 제때 나온 첫 프레임: 받이 8ms 면 한 박자 뒤, 16ms 를 그대로 두면 두 박자 뒤 (지연만 한 박자 는다)
        assertEquals(LATCH0 + 2 * tick, scaled.plan(LATCH0 - 1 * MS, PC0).presentNs);
        assertEquals(LATCH0 + 3 * tick, fixed.plan(LATCH0 - 1 * MS, PC0).presentNs);
        FramePacer.Stats st = scaled.stats();
        assertEquals(1 * MS, st.marginNs, "닿는 여유는 보내고 SurfaceFlinger 에 닿기까지의 물리 시간이라 비례하지 않는다 (#270 리뷰)");
        assertEquals(8_000_140L, st.slackNs, "센 것에는 실제로 쓴 값");
        assertTrue(st.toString().contains("닿는 여유 1.0 ms, 늦음 받이 8 ms"), st.toString());
    }

    @Test
    void 기본_받이는_144Hz_박자에서_6_7ms_다() {
        long tick = 6_944_444L;   // 144Hz
        assertEquals(6_666_666L, FramePacer.scaled(16 * MS, tick), "받이 16ms → 6.7ms");

        FramePacer p = new FramePacer(1 * MS, 16 * MS, tick, true);
        p.vsync(LATCH0, LATCH0 + tick, tick);
        // 집는 시각 1ms 앞에 제때 나온 첫 프레임: 받이 6.7ms 면 한 박자 뒤 (닿는 여유 1ms 는 그대로)
        assertEquals(LATCH0 + 2 * tick, p.plan(LATCH0 - 1 * MS, PC0).presentNs);
        FramePacer.Stats st = p.stats();
        assertEquals(1 * MS, st.marginNs);
        assertEquals(6_666_666L, st.slackNs);
        assertTrue(st.toString().contains("닿는 여유 1.0 ms, 늦음 받이 7 ms"), st.toString());
    }

    @Test
    void 정한_여유와_받이는_120Hz_에서도_그대로_쓴다() {
        long tick = 8_333_480L;
        FramePacer p = new FramePacer(2 * MS, 16 * MS, tick, true);
        p.vsync(LATCH0, LATCH0 + tick, tick);
        p.plan(LATCH0 - 1 * MS, PC0);

        FramePacer.Stats st = p.stats();
        assertEquals(2 * MS, st.marginNs, "set margin 2 는 그대로 (한 박자를 넘지 않으면)");
        assertEquals(8_000_140L, st.slackNs, "받이는 기본값이라 비례");
    }

    @Test
    void PC_시각을_모르면_박자로_이어진_프레임을_가른다() {
        long none = FramePacer.NO_PC_TIME;

        assertEquals(PRESENT0 + TICK, pacer.plan(T0, none).presentNs);
        assertEquals(PRESENT0 + 2 * TICK, pacer.plan(T0 + TICK, none).presentNs, "닿을 박자가 앞 프레임 바로 뒤면 이어진 것");
        // 세 박자 넘게 비었으면 새로 시작: 받이 20ms 를 채우는 첫 박자
        assertEquals(PRESENT0 + 6 * TICK, pacer.plan(T0 + 5 * TICK, none).presentNs);
        assertEquals(2, pacer.stats().fresh);
    }

    @Test
    void PC_시각이_뛰면_새로_시작한다() {
        steady(3);

        // RTP 시각이 한 바퀴 돌았다 (13시간에 한 번): PC 시각이 0 근처로 돌아간다
        FramePacer.Slot slot = pacer.plan(T0 + 3 * TICK, 5 * MS);
        FramePacer.Slot next = pacer.plan(T0 + 4 * TICK, 5 * MS + TICK);

        assertEquals(PRESENT0 + 4 * TICK, slot.presentNs, "제때 나온 프레임이다: 늦은 것으로 읽지 않는다");
        assertEquals(PRESENT0 + 5 * TICK, next.presentNs);
    }

    @Test
    void 무엇을_어떻게_정했는지_센다() {
        new FramePacer(MARGIN, SLACK, TICK).plan(T0, PC0);          // (다른 페이서) 박자 모름
        steady(3);                                                 // 새로 시작 1 + 이어짐 2
        frame(3, 23 * MS);                                         // 밀림
        frame(4, 40 * MS);                                         // 넘쳐 버림
        frame(5, 24 * MS);                                         // 버린 프레임이 놓친 박자 뒤로 밀림

        FramePacer.Stats s = pacer.stats();

        assertEquals(6, s.frames);
        assertEquals(5, s.sent);
        assertEquals(1, s.fresh);
        assertEquals(2, s.pushed);
        assertEquals(2, s.emptyBeats);
        assertEquals(1, s.dropped);
        assertEquals(TICK, s.periodNs);
        assertEquals(SLACK, s.slackNs);
        // 늦음 받이: 21.68ms 석 장, 밀린 뒤 38.36ms 두 장
        assertEquals((3 * 21.6804 + 2 * 38.3608) / 5, s.heldAvgMs, 0.001);
        // 보냄→표시 예정 = 기다림 + 한 박자: 제때 나온 프레임이 가장 길다
        assertEquals(21.6804 + 16.6804, s.leadMaxMs, 0.001);
        assertEquals(24.0, s.lateMaxMs, 0.001);
        assertTrue(s.toString().contains("보냄 5 · 새로 시작 1 · 건너 이음 0 (당겨 놓음 0) · 늦어서 밀림 2 (빈 박자 2) · 버림 1 (넘침 1 · 당김 0)"), s.toString());
        assertNull(s.warning());

        assertEquals(0, pacer.stats().frames, "센 것은 읽을 때마다 새로 시작한다");
    }

    @Test
    void 실기_같은_흔들림으로_10분을_흘려도_박자를_겹치지_않고_끊김은_분당_둘을_넘지_않는다() {
        // 12-01 실기의 모양 (F-33): 나오는 때가 보통 3~4ms 흔들리고(지수 꼬리), 4초에 한 번쯤 디코더가 한 장을 10~25ms 늦게 내놓는다
        java.util.Random random = new java.util.Random(217);
        FramePacer p = new FramePacer(MARGIN, 26 * MS, TICK);
        java.util.Set<Long> beats = new java.util.HashSet<>();
        int frames = 10 * 60 * 60;
        long now = 0;
        for (int k = 0; k < frames; k++) {
            long jitter = (long) (-Math.log(1 - random.nextDouble()) * 3.5 * MS) + (random.nextInt(240) == 0 ? (10 + random.nextInt(16)) * MS : 0);
            now = Math.max(now + 100_000, T0 + k * TICK + jitter);
            p.vsync(LATCH0 + (now - LATCH0) / TICK * TICK, PRESENT0 + (now - LATCH0) / TICK * TICK, TICK);
            FramePacer.Slot slot = p.plan(now, PC0 + k * TICK);
            if (slot == FramePacer.DROP) continue;
            assertTrue(beats.add(slot.presentNs), k + " 번째 프레임이 앞의 것과 같은 박자를 받았다");
            assertTrue(slot.latchNs >= now + MARGIN, "집는 시각까지 여유가 남아 있어야 한다");
        }
        FramePacer.Stats s = p.stats();

        assertTrue(s.pushed + s.dropped <= 20, "10분에 밀림 " + s.pushed + " · 버림 " + s.dropped);
        assertTrue(s.heldAvgMs < 26 + 16.7 * FramePacer.SPAN_PERCENT / 100, "받이 평균 " + s.heldAvgMs);
    }

    @Test
    void 영상을_10분_흘려도_화면에_놓인_간격이_PC_간격과_다른_것은_늦게_나온_프레임_자리뿐이다() {
        // 30fps·24fps 영상 (#285): 스트림 PC 는 화면이 바뀔 때만 보낸다. 스트림은 박자보다 50ppm 느리고(F-33), PC 가 찍는 때는 1ms 쯤
        // 흔들리며 ms 단위로 적힌다. 나오는 때의 흔들림은 위 시험과 같다 (초저지연 디코더: 가운데 2ms, 1% 는 4~9ms, 0.2% 는 10~22ms 더)
        int[][] patterns = {{2}, {2, 3}};
        for (int[] pattern : patterns) {
            java.util.Random random = new java.util.Random(285);
            long frameNs = TICK + TICK / 20_000;
            FramePacer p = new FramePacer(MARGIN, 16 * MS, frameNs);
            long now = 0, pcTrue = 0, lastPc = 0, lastPresent = 0;
            int off = 0, sent = 0;
            for (int n = 0; pcTrue < 600_000 * MS; n++) {
                pcTrue += pattern[n % pattern.length] * frameNs;
                long captured = pcTrue + (long) (Math.abs(random.nextGaussian()) * MS);
                long pc = PC0 + captured / MS * MS;
                long jitter = (long) (-Math.log(1 - random.nextDouble()) * 2 * MS);
                int roll = random.nextInt(1000);
                if (roll < 2) jitter += (10 + random.nextInt(13)) * MS;
                else if (roll < 10) jitter += (4 + random.nextInt(6)) * MS;
                now = Math.max(now + 100_000, T0 + captured + jitter);
                p.vsync(LATCH0 + (now - LATCH0) / TICK * TICK, PRESENT0 + (now - LATCH0) / TICK * TICK, TICK);
                FramePacer.Slot slot = p.plan(now, pc);
                if (slot == FramePacer.DROP) continue;
                if (sent++ > 0) {
                    long strides = Math.round((pc - lastPc) / (double) frameNs), beats = Math.round((slot.presentNs - lastPresent) / (double) TICK);
                    assertTrue(beats >= 1, "같은 박자를 두 번 주었다");
                    if (strides != beats) off++;
                }
                lastPc = pc;
                lastPresent = slot.presentNs;
            }
            FramePacer.Stats s = p.stats();

            // 어긋나는 자리는 받이를 넘게 늦은 프레임(한 박자 길게)과 깊어진 받이를 당긴 자리(한 박자 짧게)뿐이다.
            // 프레임마다 새로 시작하던 때는 같은 흐름에서 10분에 700~970 이었다 (#285)
            assertTrue(off <= 20, "PC 간격 " + java.util.Arrays.toString(pattern) + ": 10분에 어긋난 간격 " + off + " — " + s);
            assertEquals(off, s.pushed + s.pulled, "밀림 " + s.pushed + " · 당겨 놓음 " + s.pulled);
            assertTrue(s.dropped <= 2, "버림 " + s.dropped);
        }
    }
}
