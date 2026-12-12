package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 프레임 흐름 기록 (#135): 끊김이 스트림 PC·망·디코더(와 박자를 기다리는 줄) 가운데 어디서 생겼는지 수로 가른다.
 * 시각은 모두 테스트가 준다 (60fps 스트림). 표시 쪽(SurfaceFlinger 가 버린 프레임)은 여기서 세지 않는다.
 */
class FrameTraceTest {
    private static final long MS = 1_000_000L;
    /** 60fps 의 한 프레임 */
    private static final long FRAME_NS = 1_000_000_000L / 60;

    private final FrameTrace trace = new FrameTrace(60);
    private long lastNs;

    /** k 번째 프레임이 제때 왔다: PC 가 찍은 시각·받은 시각·디코더에 넣은 시각이 모두 한 프레임 간격 */
    private void arrive(int k) { arrive(k, k * FRAME_NS / MS, k * FRAME_NS); }

    private void arrive(int k, long pcMs, long receivedNs) {
        trace.queued(pts(k), k, pcMs, 0, receivedNs / MS, receivedNs + MS);
        lastNs = Math.max(lastNs, receivedNs + MS);
    }

    private static long pts(int k) { return 1000L * (k + 1); }

    /** 디코더에 넣고 10ms 뒤 화면으로 보냈다 */
    private void show(int k) {
        long releasedNs = k * FRAME_NS + 11 * MS;
        trace.released(pts(k), releasedNs);
        lastNs = Math.max(lastNs, releasedNs);
    }

    private FrameTrace.Summary summary() { return trace.summary(lastNs, 0); }

    @Test
    void 고르게_온_프레임은_어느_단계에도_끊김이_없다() {
        for (int k = 0; k < 120; k++) { arrive(k); show(k); }

        FrameTrace.Summary s = summary();

        assertEquals(120, s.frames);
        assertEquals(0, s.pcLong);
        assertEquals(0, s.receivedLong);
        assertEquals(0, s.receivedBunched);
        assertEquals(0, s.notReleased);
        assertEquals(0, s.releasedLong);
        assertEquals(0, s.releasedBunched);
        assertEquals(10.0, s.heldAvgMs, 0.01);
        assertEquals(10.0, s.heldMaxMs, 0.01);
    }

    @Test
    void 스트림_PC_가_한_장을_건너뛰면_PC_간격에_잡힌다() {
        for (int k = 0; k < 60; k++) {
            // 30번째 뒤로 PC 가 찍은 시각도 받은 시각도 한 프레임씩 밀린다: PC 가 그 한 장을 만들지 않았다
            int slot = k < 30 ? k : k + 1;
            arrive(k, slot * FRAME_NS / MS, slot * FRAME_NS);
        }

        FrameTrace.Summary s = summary();

        assertEquals(1, s.pcLong);
        assertEquals(1, s.receivedLong);
        assertEquals(0, s.receivedBunched);
    }

    @Test
    void 망에서_늦게_온_프레임은_PC_간격은_고르고_받은_간격만_벌어졌다_몰린다() {
        for (int k = 0; k < 60; k++) {
            long late = k == 30 ? 14 * MS : 0;
            arrive(k, k * FRAME_NS / MS, k * FRAME_NS + late);
        }

        FrameTrace.Summary s = summary();

        assertEquals(0, s.pcLong);
        assertEquals(1, s.receivedLong);
        assertEquals(1, s.receivedBunched);
    }

    @Test
    void 디코더가_내놓지_않았거나_줄에서_버린_프레임은_화면으로_안_보낸_수에_든다() {
        for (int k = 0; k < 60; k++) {
            arrive(k);
            if (k != 30) show(k);
        }

        FrameTrace.Summary s = summary();

        assertEquals(1, s.notReleased);
        assertEquals(1, s.releasedLong);
    }

    @Test
    void 아직_디코더_안에_있는_마지막_프레임은_안_보낸_것으로_세지_않는다() {
        for (int k = 0; k < 60; k++) {
            arrive(k);
            if (k < 58) show(k);
        }

        assertEquals(0, summary().notReleased);
    }

    @Test
    void 박자를_기다린_시간은_넣음에서_내보냄까지에_든다() {
        for (int k = 0; k < 60; k++) {
            arrive(k);
            // 균형 페이싱: 디코더가 내놓은 뒤에도 다음 박자까지 줄에서 기다린다 (여기서는 30번째만 12ms 더)
            long releasedNs = k * FRAME_NS + 11 * MS + (k == 30 ? 12 * MS : 0);
            trace.released(pts(k), releasedNs);
            lastNs = Math.max(lastNs, releasedNs);
        }

        FrameTrace.Summary s = summary();

        assertEquals(22.0, s.heldMaxMs, 0.01);
        assertEquals(10.0 + 12.0 / 60, s.heldAvgMs, 0.01);
        assertEquals(1, s.releasedLong, "늦게 나간 자리의 간격이 벌어진다");
        assertEquals(1, s.releasedBunched, "그다음 프레임은 바짝 붙어 나간다");
    }

    @Test
    void 요약은_지정한_시간_안의_프레임만_센다() {
        for (int k = 0; k < 600; k++) {
            // 앞쪽 5초에만 PC 가 건너뛴 자리가 있다
            int slot = k < 100 ? k : k + 1;
            arrive(k, slot * FRAME_NS / MS, slot * FRAME_NS);
        }

        assertEquals(1, trace.summary(lastNs, 0).pcLong);
        assertEquals(0, trace.summary(lastNs, 2_000_000_000L).pcLong);
        assertEquals(120, trace.summary(lastNs, 2_000_000_000L).frames, 2);
    }

    @Test
    void 모르는_프레임의_소식은_버린다() {
        arrive(0);

        trace.released(999_999, 5 * MS);

        assertEquals(1, summary().frames);
        assertEquals("0,0,0,1000000,0,0,0,0,1000000", trace.csv().split("\n")[1]);
    }

    @Test
    void 가장_최근_것만_남기고_오래된_프레임은_밀려난다() {
        int n = trace.capacity + 100;
        for (int k = 0; k < n; k++) { arrive(k); show(k); }

        assertEquals(4096, trace.capacity);
        assertEquals(trace.capacity, summary().frames);
        String[] lines = trace.csv().split("\n");
        assertEquals(trace.capacity + 1, lines.length);
        assertTrue(lines[1].startsWith("100,"), lines[1]);
        assertTrue(lines[lines.length - 1].startsWith((n - 1) + ","), lines[lines.length - 1]);
    }

    @Test
    void csv_는_프레임마다_한_줄이고_없는_시각은_0_이다() {
        arrive(0);
        show(0);
        arrive(1);

        String[] lines = trace.csv().split("\n");

        assertEquals("frame,pc_ms,received_ms,queued_ns,released_ns,latch_ns,present_ns,host_us,assembled_ns", lines[0]);
        assertEquals("0,0,0,1000000,11000000,0,0,0,1000000", lines[1]);
        assertEquals("1,16,16,17666666,0,0,0,0,2000000", lines[2]);
    }

    @Test
    void 페이서가_정한_박자를_프레임에_적는다() {
        // 자체 페이서가 정한 박자의 집는 시각과 표시 시각 (#173·#217): 기준 화면이 모니터면 표시 시각이 모니터에 나오는 시각이다
        arrive(0);
        trace.planned(pts(0), 20 * MS, 37 * MS);
        show(0);
        arrive(1);
        trace.planned(pts(1), 36 * MS, 53 * MS);
        show(1);
        arrive(2);
        show(2);                                   // 박자를 몰라 시각표 없이 보낸 프레임
        trace.planned(999_999, 1 * MS, 2 * MS);    // 모르는 프레임: 버린다

        String[] lines = trace.csv().split("\n");
        assertTrue(lines[1].contains(",20000000,37000000,"), lines[1]);
        assertTrue(lines[2].contains(",36000000,53000000,"), lines[2]);
        assertTrue(lines[3].endsWith(",0,0,0,3000000"), lines[3]);
    }

    @Test
    void 프레임의_PC_시각을_ns_로_돌려주고_모르는_프레임은_모른다고_한다() {
        arrive(0, 34_916, 0);
        arrive(1, 34_933, FRAME_NS);

        assertEquals(34_933 * MS, trace.pcNs(pts(1)));
        assertEquals(34_916 * MS, trace.pcNs(pts(0)));
        assertEquals(FramePacer.NO_PC_TIME, trace.pcNs(999_999));
    }

    @Test
    void 칸_수는_요청한_fps_에_비례해_68초를_간직한다() {
        // #270: 60fps 기준 4096장이면 120fps 에서 34초뿐이라 moon-frames.sh 60 이 34초만 봤다
        assertEquals(4096, FrameTrace.capacityFor(60));
        assertEquals(4096, FrameTrace.capacityFor(30), "60fps 아래로는 줄이지 않는다");
        assertEquals(8192, FrameTrace.capacityFor(120));
        assertEquals(9831, FrameTrace.capacityFor(144));
        assertEquals(16384, FrameTrace.capacityFor(240));

        FrameTrace at120 = new FrameTrace(120);
        for (int k = 0; k < 8192 + 10; k++) at120.queued(pts(k), k, k * 25L / 3, 0, k * 25L / 3, k * FRAME_NS / 2);
        assertEquals(8192, at120.summary(0, 0).frames);
        assertEquals(68.3, at120.summary(0, 0).seconds, 0.1);
    }

    @Test
    void 스트림_PC_가_실제로_보내는_주사율을_이어진_프레임의_PC_시각에서_잰다() {
        // PC 세션에 이어 붙어 요청(59.951)이 듣지 않고 60.000fps 로 온다 (#217): PC 시각은 ms 단위라 20초는 봐야 한다
        for (int k = 0; k < 1100; k++) arrive(k, k * 1000L / 60, k * FRAME_NS);
        assertEquals(0, trace.streamCadence().periodNs, "20초(1200장)가 이어지기 전에는 모른다");

        for (int k = 1100; k < 1300; k++) arrive(k, k * 1000L / 60, k * FRAME_NS);
        FrameTrace.Cadence c = trace.streamCadence();
        assertEquals(1e9 / 60, c.periodNs, 1_000);
        assertEquals(1299, c.pairs);
        assertEquals("PC 프레임 간격 1299개 가운데 100% 가 16.8ms 근처, 박자 16.667ms (60.000 Hz)", c.toString());
    }

    /** fps 를 요청한 기록에 sessionHz 세션의 프레임 n 장 (PC 시각은 ms 눈금으로 내림) */
    private static FrameTrace session(int fps, double sessionHz, int n) {
        FrameTrace t = new FrameTrace(fps);
        for (int k = 0; k < n; k++) {
            long ns = Math.round(k * 1e9 / sessionHz);
            t.queued(pts(k), k, ns / MS, 0, ns / MS, ns);
        }
        return t;
    }

    @Test
    void 이십초_검사는_장_수가_아니라_시간으로_기다린다() {
        // #389: 1200장이면 120fps 에서 10초, 144fps 에서 8.3초뿐이라 ms 눈금의 오차가 커진다. 요청한 fps 로 20초
        assertEquals(0, session(120, 120, 2300).streamCadence().periodNs, "120fps 에 2300장(19초)은 아직");
        assertEquals(1e9 / 120, session(120, 120, 2500).streamCadence().periodNs, 1_000);
        assertEquals(0, session(144, 144, 2800).streamCadence().periodNs, "144fps 에 2800장(19.4초)은 아직");
        assertEquals(1e9 / 144, session(144, 144, 2900).streamCadence().periodNs, 1_000);
    }

    @Test
    void 이십초_검사는_요청과_가까운_다른_주사율의_세션을_잰다() {
        // #389: 요청의 1.5배 안의 세션은 간격이 "긴 것" 이 아니라 구간이 이어진다 — 120↔144, 120↔100, 60↔59.94
        assertEquals(1e9 / 120, session(144, 120, 3000).streamCadence().periodNs, 1_000, "144 요청 · 120Hz 세션");
        assertEquals(1e9 / 144, session(120, 144, 3000).streamCadence().periodNs, 1_000, "120 요청 · 144Hz 세션");
        assertEquals(1e9 / 100, session(120, 100, 3000).streamCadence().periodNs, 1_000, "120 요청 · 100Hz 세션");
        assertEquals(1e9 / 120, session(100, 120, 3000).streamCadence().periodNs, 1_000, "100 요청 · 120Hz 세션");
        // 1.5배 넘게 느린 세션은 모든 간격이 "긴 것" 이라 답하지 못한다: 빠른 확인(RelaunchDecision.Watch) 몫
        assertEquals(0, session(144, 60, 3000).streamCadence().periodNs, "144 요청 · 60Hz 세션");
        assertEquals(0, session(120, 60, 3000).streamCadence().periodNs, "120 요청 · 60Hz 세션");
    }

    @Test
    void 요청_박자로_이어진_구간은_간격_셋과_그_합으로_본다() {
        long at144 = 1_000_000_000_000L / 143_970, at120 = 1_000_000_000_000L / 119_995, at100 = 1_000_000_000_000L / 100_000;
        assertTrue(FrameTrace.beatRun(new long[]{7, 7, 6}, at144, RelaunchDecision.BEAT_PERCENT), "144Hz 는 6·7ms 로 찍힌다");
        assertTrue(FrameTrace.beatRun(new long[]{8, 9, 8}, at120, RelaunchDecision.BEAT_PERCENT), "120Hz 는 8·9ms");
        assertFalse(FrameTrace.beatRun(new long[]{8, 8, 9, 8, 8, 9}, at144, RelaunchDecision.BEAT_PERCENT), "120Hz 세션은 144 박자가 아니다 (#389 실기)");
        assertFalse(FrameTrace.beatRun(new long[]{7, 7, 6, 7, 7, 7}, at120, RelaunchDecision.BEAT_PERCENT), "144Hz 세션은 120 박자가 아니다");
        assertFalse(FrameTrace.beatRun(new long[]{9, 9, 8, 9, 9, 8}, at100, RelaunchDecision.BEAT_PERCENT), "120Hz 세션은 100 박자가 아니다");
        assertFalse(FrameTrace.beatRun(new long[]{8, 9}, at120, RelaunchDecision.BEAT_PERCENT), "간격 둘로는 모자란다");
        assertFalse(FrameTrace.beatRun(new long[]{8, 0, 9, 8}, at120, RelaunchDecision.BEAT_PERCENT), "끊긴 자리(0)를 넘지 않는다");
        // 간격마다도 본다: 165Hz 세션이 장을 건너뛴 6·12·12ms 는 합이 100Hz 의 셋(30ms)이지만 100 박자가 아니다
        assertFalse(FrameTrace.beatRun(new long[]{6, 12, 12}, at100, RelaunchDecision.BEAT_PERCENT));
        // 합도 본다: 165Hz(6.06ms)의 6·6·6 은 간격마다는 144 박자의 폭(5.8~8.1ms) 안이지만 합 18ms 가 144 의 셋(19.4~22.3ms) 밖
        assertFalse(FrameTrace.beatRun(new long[]{6, 6, 6, 7, 6, 6}, at144, RelaunchDecision.BEAT_PERCENT));
    }

    @Test
    void 스트림_PC_가_쉰_자리는_주사율에_넣지_않는다() {
        // 0.5초 쉰 자리가 낀 1300장: 통째로 나누면 59.3fps 로 읽힌다. 이어진 구간(뒤의 1250장)만으로 잰다
        for (int k = 0; k < 1300; k++) arrive(k, k * 1000L / 60 + (k >= 50 ? 500 : 0), k * FRAME_NS);

        assertEquals(1e9 / 60, trace.streamCadence().periodNs, 1_000);
    }

    @Test
    void 이어진_구간이라도_간격이_한_값에_모이지_않으면_주사율로_보지_않는다() {
        // 60 을 요청했는데 PC 가 8·17ms 를 반씩 섞어 보낸다 (120Hz 세션에서 도는 90fps 게임 같은 것): 어느 것도 "긴 것"(25ms)이 아니라
        // 구간은 끊기지 않지만 평균 12.5ms(80fps)는 어느 화면 주사율도 아니다. 20초 검사도 빠른 확인과 같은 기준으로 판정하지 않는다
        long pc = 0;
        for (int k = 0; k < 1300; k++) {
            arrive(k, pc, k * FRAME_NS);
            pc += k % 2 == 0 ? 8 : 17;
        }
        FrameTrace.Cadence c = trace.streamCadence();
        assertFalse(c.steady(), c.toString());
        assertTrue(c.toString().contains("(흩어짐: 80% 미만)"), c.toString());
    }

    /** gaps 를 차례로 되풀이해 n 개의 간격 */
    private static long[] repeat(int n, long... gaps) {
        long[] out = new long[n];
        for (int i = 0; i < n; i++) out[i] = gaps[i % gaps.length];
        return out;
    }

    private static final long ASKED_120_NS = 1_000_000_000_000L / 119_971;

    @Test
    void PC_시각의_ms_눈금은_한_값에_모인_것으로_본다() {
        // 120Hz 는 8·9ms 가 2:1 로 찍힌다 (12-06 실기 기록 7개 모두): ±10% 만이면 66% 라 1ms 눈금을 더한다
        FrameTrace.Cadence at120 = FrameTrace.cadence(repeat(240, 8, 8, 9), 240);
        assertTrue(at120.steady(), at120.toString());
        assertEquals(8.333, at120.periodNs / 1e6, 0.001);
        assertFalse(at120.farFrom(ASKED_120_NS, RelaunchDecision.FAR_PERCENT), "요청과 같은 주사율");

        FrameTrace.Cadence at60 = FrameTrace.cadence(repeat(240, 17, 16, 17), 240);
        assertEquals(16.667, at60.periodNs / 1e6, 0.001);
        assertTrue(at60.farFrom(ASKED_120_NS, RelaunchDecision.FAR_PERCENT), "120 을 요청했는데 60Hz 세션");
        assertFalse(at60.farFrom(1_000_000_000_000L / 59_951, RelaunchDecision.FAR_PERCENT), "60 을 요청했으면 같은 주사율 (0.1% 차이는 20초 검사 몫)");

        assertTrue(at120.farFrom(1_000_000_000_000L / 59_951, RelaunchDecision.FAR_PERCENT), "60 을 요청했는데 120Hz 세션");
        // #389: 1.5배 안의 다른 주사율도 다른 갈래다 (144 를 요청했는데 120Hz 세션, 120 을 요청했는데 144Hz 세션)
        assertTrue(at120.farFrom(1_000_000_000_000L / 143_970, RelaunchDecision.FAR_PERCENT), "144 를 요청했는데 120Hz 세션");
        assertTrue(FrameTrace.cadence(repeat(240, 7, 7, 7, 6, 7, 7), 240).farFrom(ASKED_120_NS, RelaunchDecision.FAR_PERCENT), "120 을 요청했는데 144Hz 세션");
        assertFalse(at120.farFrom(1_000_000_000_000L / 119_400, RelaunchDecision.FAR_PERCENT), "0.5% 차이는 20초 검사 몫");
        assertEquals(0, FrameTrace.cadence(repeat(59, 17, 16, 17), 59).periodNs, "짝이 60개보다 적으면 모른다");
    }

    @Test
    void 멈춘_화면의_간격은_다른_주사율로_판정하지_않는다() {
        // 12-06 07:37 실기: 120Hz 세션의 멈춘 데스크탑에 17.5fps, 짧은 쪽 간격 48ms. 예전 판정(간격 아래 10%)은 20.8fps 세션으로 읽어
        // 이어 붙은 세션을 쓸데없이 다시 띄웠다. 바뀔 때만 와서 간격이 흩어진다: 판정하지 않는다
        FrameTrace.Cadence scattered = FrameTrace.cadence(repeat(240, 48, 50, 8, 58, 100, 49, 17, 66, 150, 50, 9, 83), 240);
        assertFalse(scattered.steady(), scattered.toString());
        assertFalse(scattered.farFrom(ASKED_120_NS, RelaunchDecision.FAR_PERCENT));

        // 아주 멈추면 다시 보내는 간격이 한 값에 모이기도 한다 (60Hz 세션 90~99ms 에 82%, 363-branch 기록): 모였지만 화면 주사율로 보기엔 느리다
        FrameTrace.Cadence resend = FrameTrace.cadence(repeat(240, 91, 90, 97, 92, 98, 91, 96, 92, 99, 90), 240);
        assertTrue(resend.steady(), resend.toString());
        assertFalse(resend.displayLike());
        assertFalse(resend.farFrom(ASKED_120_NS, RelaunchDecision.FAR_PERCENT));
        assertTrue(resend.toString().endsWith("— 화면 주사율로 보기엔 느림 (멈춘 화면의 재전송)"), resend.toString());

        // 120Hz 세션의 멈춘 화면이 48~50ms 에 모여도 (20Hz) 마찬가지
        assertFalse(FrameTrace.cadence(repeat(240, 48, 50, 49, 50), 240).farFrom(ASKED_120_NS, RelaunchDecision.FAR_PERCENT));
    }

    @Test
    void 최근_프레임의_PC_박자로_이어_붙은_60Hz_세션을_알아본다() {
        // 120fps 를 요청했는데 60Hz 세션에 이어 붙었다 (#270): 모든 간격이 요청의 두 배라 20초 검사는 답하지 못한다
        FrameTrace asked120 = new FrameTrace(120);
        for (int k = 0; k < 60; k++) asked120.queued(pts(k), k, k * 1000L / 60, 0, k * 17L, k * FRAME_NS);
        assertFalse(asked120.recentCadence().steady(), "이어진 짝이 60개보다 적으면 모른다");
        assertEquals("번호가 이어진 PC 프레임 간격 59개 (모자람)", asked120.recentCadence().toString());
        for (int k = 60; k < 400; k++) asked120.queued(pts(k), k, k * 1000L / 60, 0, k * 17L, k * FRAME_NS);
        FrameTrace.Cadence c = asked120.recentCadence();
        assertEquals(240, c.pairs, "최근 240장만 본다");
        assertTrue(c.farFrom(ASKED_120_NS, RelaunchDecision.FAR_PERCENT), c.toString());
        assertEquals(0, asked120.streamCadence().periodNs);

        // 120Hz 세션이 드문드문 바뀐다 (박자 하나·둘·셋 건너): 간격이 흩어져 판정하지 않는다
        FrameTrace sparse = new FrameTrace(120);
        long pc = 0;
        for (int k = 0; k < 400; k++) {
            pc += (k % 4 == 0 ? 8 : k % 4 == 1 ? 17 : k % 4 == 2 ? 25 : 8);
            sparse.queued(pts(k), k, pc, 0, pc, pc * MS);
        }
        assertFalse(sparse.recentCadence().farFrom(ASKED_120_NS, RelaunchDecision.FAR_PERCENT), sparse.recentCadence().toString());

        // 번호가 건너뛴 자리(잃은 프레임)는 짝으로 세지 않는다
        FrameTrace lossy = new FrameTrace(120);
        for (int k = 0; k < 400; k++) lossy.queued(pts(k), k * 2, k * 25L / 3, 0, 0, k * MS);
        assertFalse(lossy.recentCadence().steady());
    }

    @Test
    void 요약_한_줄에_단계마다의_수가_있다() {
        Flow f = new Flow(60);
        for (int k = 0; k < 120; k++) { f.hostMs = k == 50 ? 5.1 : 5; f.add(); f.t.released(f.pts, f.queuedNs + 10 * MS); }

        assertEquals("프레임 흐름 2.0초 120장 | PC 간격 긴 것 0 | 받음 긴 것 0 · 몰림 0"
                + " | 넣음→내보냄 10.0/10.0 ms(평균/최대), 화면으로 안 보냄 0, 내보냄 긴 것 0 · 몰림 0"
                + " | 탓: PC 건너뜀 0 · PC 늦음 0 (최대 5.1 ms) · 디코더에 막힘 0 (기다림 합 0 · 최대 0.0 ms) · 망 늦음 0 · 망 몰림 0", f.summary().toString());
    }

    /** 프레임이 PC → 망 → 디코더 자리로 흐르는 모형. 한 스레드가 받고 넣으므로, 넣지 못하고 기다리는 동안 다음 장을 받지 못한다 */
    private static final class Flow {
        final FrameTrace t;
        final double frameMs;
        double hostMs = 5, netMs = 3, waitMs;
        double pcMs = 1_000;
        int number;
        long pts, queuedNs;

        Flow(int fps) { t = new FrameTrace(fps); frameMs = 1000.0 / fps; }

        void add() {
            double received = Math.max(pcMs + hostMs + netMs, queuedNs / 1e6);
            pts = Math.max(pts + 1, (long) ((received + 0.5) * 1000));
            queuedNs = pts * 1000 + (long) (waitMs * MS);
            t.queued(pts, number++, (long) pcMs, (int) Math.round(hostMs * 10), (long) received, queuedNs);
            pcMs += frameMs;
        }

        void add(int n) { for (int i = 0; i < n; i++) add(); }

        FrameTrace.Summary summary() { return t.summary(queuedNs, 0); }
    }

    private static void blamed(FrameTrace.Summary s, int skipped, int late, int decoder, int net) {
        assertEquals(java.util.List.of(skipped, late, decoder, net), java.util.List.of(s.pcSkipped, s.pcLate, s.decoderLate, s.netLate), s.toString());
    }

    @Test
    void 망이_묶어_건네면_망_탓이다() {
        Flow f = new Flow(120);
        f.add(100);
        // 30ms 막혔다가 밀린 것이 한꺼번에 온다
        for (double held : new double[]{30, 22, 14, 6}) { f.netMs = 3 + held; f.add(); }
        f.netMs = 3;
        f.add(100);

        blamed(f.summary(), 0, 0, 0, 1);
        assertTrue(f.summary().netBunched >= 3, f.summary().toString());
    }

    @Test
    void PC_가_한_장을_오래_만들면_늦게_받았어도_PC_탓이다() {
        Flow f = new Flow(120);
        f.add(100);
        for (double held : new double[]{30, 22, 14, 6}) { f.hostMs = 5 + held; f.add(); }
        f.hostMs = 5;
        f.add(100);

        blamed(f.summary(), 0, 1, 0, 0);
        assertEquals(0, f.summary().netBunched, "밀렸던 것이 몰려 온 것도 PC 의 것이다");
        assertEquals(35, f.summary().hostMaxMs, 0.01);
    }

    @Test
    void 디코더가_자리를_안_줘_못_받은_것은_디코더_탓이다() {
        Flow f = new Flow(120);
        f.add(100);
        f.waitMs = 30;
        f.add();
        f.waitMs = 0;
        f.add(100);

        blamed(f.summary(), 0, 0, 1, 0);
        assertEquals(0, f.summary().netBunched);
        assertEquals(30, f.summary().stallMaxMs, 0.01);
        assertEquals(30, f.summary().stallSumMs, 0.01);
    }

    @Test
    void PC_가_건너뛴_것과_망이_잃은_것을_번호로_가른다() {
        Flow skipped = new Flow(120), lost = new Flow(120);
        for (Flow f : new Flow[]{skipped, lost}) {
            f.add(100);
            f.pcMs += 2 * f.frameMs;
        }
        lost.number += 2;
        skipped.add(100);
        lost.add(100);

        blamed(skipped.summary(), 1, 0, 0, 0);
        blamed(lost.summary(), 0, 0, 0, 1);
    }

    @Test
    void PC_가_쓴_시간을_모르면_망_탓으로_둔다() {
        FrameTrace t = new FrameTrace(60);
        for (int k = 0; k < 60; k++) {
            long ns = (k * 16L + (k >= 30 ? 200 : 0)) * MS;
            t.queued(ns / 1000, k, k * 16L, 0, ns / MS, ns);
        }
        FrameTrace.Summary s = t.summary(2_000 * MS, 0);
        blamed(s, 0, 0, 0, 1);
        assertEquals(1, s.netHoles);
    }

    @Test
    void 프레임이_없으면_빈_요약이다() {
        assertEquals(0, summary().frames);
        assertEquals("frame,pc_ms,received_ms,queued_ns,released_ns,latch_ns,present_ns,host_us,assembled_ns\n", trace.csv());
    }

    @Test
    void 최근_받음에서_표시까지의_평균은_정한_박자의_표시_시각으로_세고_없으면_보낸_시각으로() {
        // 받은 시각은 ms 로 잘려 1ms 안쪽이 더 붙는다 (받은 시각 0 은 모르는 것으로 본다: 첫 프레임은 1번)
        for (int k = 1; k <= 4; k++) { arrive(k); show(k); }
        assertEquals(11, trace.recentPhoneMs(lastNs, 1_000_000_000L), 1.0, "정한 박자가 없으면 보낸 시각까지");
        trace.planned(pts(4), 4 * FRAME_NS + 20 * MS, 4 * FRAME_NS + 41 * MS);
        assertEquals((3 * 11 + 41) / 4.0, trace.recentPhoneMs(lastNs, 1_000_000_000L), 1.0);
        // 창 밖(디코더에 넣은 시각이 창보다 앞)은 세지 않는다: 4번만
        assertEquals(41, trace.recentPhoneMs(4 * FRAME_NS + MS, 1), 1.0);
    }

    @Test
    void 화면으로_보낸_프레임이_없으면_받음에서_표시까지는_모른다() {
        arrive(1);
        assertTrue(Double.isNaN(trace.recentPhoneMs(lastNs, 1_000_000_000L)));
        assertTrue(Double.isNaN(new FrameTrace(60).recentPhoneMs(0, 1_000_000_000L)));
    }

    @Test
    void 받음_구멍은_간직한_프레임의_PC_시각과_받은_시각으로_찾는다() {
        // #305: PC 는 16ms 마다, 폰은 100번째 앞에서 0.22초 못 받았다
        FrameTrace t = new FrameTrace(60);
        for (int k = 0; k < 200; k++) t.queued(pts(k), k, 1_000 + k * 16L, 0, 5_000 + k * 16L + (k >= 100 ? 220 : 0), k * FRAME_NS);
        java.util.List<WifiNap.Hole> h = t.netHoles();
        assertEquals(1, h.size());
        assertEquals(5_000 + 99 * 16L, h.get(0).atMs);
        assertEquals(236, h.get(0).lengthMs);
    }
}
