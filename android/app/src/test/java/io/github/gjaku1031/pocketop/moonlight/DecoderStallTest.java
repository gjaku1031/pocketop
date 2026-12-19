package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 디코더 멈춤 감시 (상류 Nightjar 6c48bc70 의 판정): 멈춤 → 요청, 평소 → 요청 없음, 되살아남 → 정리, 요청이 쏟아지지 않음 */
class DecoderStallTest {
    /** 60fps 한 프레임 (ns) */
    private static final long FRAME_NS = 16_666_667L;

    private DecoderStall stall;
    private long nowNs;
    /** 디코더에 준 타임스탬프 (µs): 넣을 때마다 커진다 */
    private long ptsUs;
    /** 요청한 횟수 */
    private int asked;

    @BeforeEach
    void start() {
        stall = new DecoderStall();
        stall.reset();
        nowNs = 1_000_000_000L;
        ptsUs = 0;
        asked = 0;
    }

    /** 한 프레임 뒤 P 프레임 하나를 넣으려 한다. 멈춤이면 넣지 않고 요청한 것으로 센다. 넣었으면 그 타임스탬프, 아니면 -1 */
    private long input() {
        return input(FRAME_NS);
    }

    private long input(long afterNs) {
        nowNs += afterNs;
        if (stall.check(nowNs) != null) {
            asked++;
            return -1;
        }
        ptsUs += afterNs / 1000;
        stall.queued(ptsUs, false);
        return ptsUs;
    }

    /** 요청한 키프레임이 온다 */
    private long keyframe() {
        nowNs += FRAME_NS;
        ptsUs += FRAME_NS / 1000;
        stall.queued(ptsUs, true);
        return ptsUs;
    }

    /** 디코더가 곧바로 내놓고, 렌더 스레드가 다음 것을 기다렸다 빈손으로 돌아온다 (평소의 한 프레임) */
    private DecoderStall.Recovery out(long pts) {
        DecoderStall.Recovery r = stall.output(pts, nowNs);
        stall.emptyPoll();
        return r;
    }

    /** 평소의 흐름 n 장: 넣은 프레임이 바로 나온다 */
    private void flowing(int n) {
        for (int i = 0; i < n; i++) {
            long pts = input();
            if (pts >= 0) out(pts);
        }
    }

    /** 디코더가 입력만 받는다: n 장을 넣고 내놓지 않는다 (렌더 스레드는 빈손으로 돈다) */
    private void swallowing(int n) {
        for (int i = 0; i < n; i++) input();
    }

    @Test
    void 평소에는_요청하지_않는다() {
        flowing(60 * 600);   // 60fps 10분
        assertEquals(0, asked);
        assertEquals(0, stall.requests());
        assertEquals(0, stall.inDecoder());
    }

    @Test
    void 디코더가_몇_장을_물고_있어도_나오기만_하면_평소다() {
        // 디코더가 늘 세 장 뒤에서 내놓는다 (참조·재정렬로 늦게 내놓는 디코더)
        long[] held = new long[3];
        for (int i = 0; i < 60 * 60; i++) {
            long pts = input();
            if (i >= 3) out(held[i % 3]);
            held[i % 3] = pts;
        }
        assertEquals(0, asked);
        assertEquals(3, stall.inDecoder());
    }

    @Test
    void 출력이_멈추면_문턱을_넘을_때_한_번_요청한다() {
        flowing(30);
        // 60fps 에서 0.25초 = 15장. 마지막 출력 뒤 첫 입력부터 재므로 16번째 입력에서 넘는다
        swallowing(15);
        assertEquals(0, asked, "0.25초가 안 됐다");
        swallowing(1);
        assertEquals(1, asked);
        assertEquals(1, stall.requests());
    }

    @Test
    void 요청은_같은_멈춤에서_되풀이되지_않는다() {
        flowing(30);
        swallowing(60 * 10);   // 10초 동안 계속 멈춰 있다 (요청한 키프레임까지 삼킨 것과 같다)
        assertEquals(1, asked);
    }

    @Test
    void 다시_나온_뒤_또_멈추면_또_요청한다() {
        flowing(30);
        swallowing(20);
        assertEquals(1, asked);
        out(keyframe());
        flowing(30);
        swallowing(20);
        assertEquals(2, asked);
    }

    @Test
    void 잠깐_늦게_나온_것은_멈춤이_아니다() {
        flowing(30);
        // 0.2초(12장) 동안 나오지 않다가 몰아서 나온다
        long[] late = new long[12];
        for (int i = 0; i < late.length; i++) late[i] = input();
        for (long pts : late) out(pts);
        flowing(30);
        assertEquals(0, asked);
    }

    @Test
    void 시작해서_한_장도_나오기_전에는_보지_않는다() {
        swallowing(60 * 5);
        assertEquals(0, asked);
    }

    @Test
    void 드물게_오는_프레임은_멈춤이_아니다() {
        flowing(30);
        // 화면이 멈춰 스트림 PC 가 0.15초마다 보낸다: 입력 사이가 0.1초를 넘으면 처음부터 다시 잰다
        for (int i = 0; i < 40; i++) input(150_000_000L);
        assertEquals(0, asked);
    }

    @Test
    void 몰려_온_몇_장은_멈춤이_아니다() {
        flowing(30);
        // 망이 0.3초를 쉬었다 열 장을 몰아 준다: 장 수가 12 에 못 미친다
        input(300_000_000L);
        for (int i = 0; i < 10; i++) input(1_000_000L);
        assertEquals(0, asked);
    }

    @Test
    void 화면으로_보내는_쪽이_막힌_것은_디코더_멈춤이_아니다() {
        flowing(30);
        // 렌더 스레드가 releaseOutputBuffer 에 묶여 디코더를 들여다보지 못한다 (빈손으로 돌아온 적이 없다)
        long pts = input();
        stall.output(pts, nowNs);
        swallowing(60);
        assertEquals(0, asked);
    }

    @Test
    void 되살아나면_나오지_않은_앞_프레임을_정리한다() {
        flowing(30);
        swallowing(16);                      // 15장을 삼키고 16번째에서 요청 (그 장은 넣지 않는다)
        assertEquals(1, asked);
        assertEquals(15, stall.inDecoder());
        long key = keyframe();
        DecoderStall.Recovery r = out(key);
        assertNotNull(r);
        assertTrue(r.onKeyframe);
        assertEquals(15, r.skipped);
        assertEquals(0, stall.inDecoder(), "삼킨 15장이 디코더 안의 수로 남지 않는다");
        flowing(60);
        assertEquals(0, stall.inDecoder());
        assertEquals(1, asked);
    }

    @Test
    void 키프레임까지_삼키고_뒤_프레임에서_되살아나도_정리한다() {
        flowing(30);
        swallowing(16);
        keyframe();                          // 요청한 키프레임도 나오지 않는다
        long next = input();
        DecoderStall.Recovery r = out(next);
        assertNotNull(r);
        assertFalse(r.onKeyframe);
        assertEquals(16, r.skipped, "삼킨 15장과 키프레임");
        assertEquals(0, stall.inDecoder());
    }

    @Test
    void 요청_전의_옛_출력은_되살아남이_아니다() {
        flowing(30);
        long stale = input();                // 이 프레임은 늦게 나온다
        swallowing(15);
        assertEquals(1, asked);
        keyframe();
        assertNull(out(stale), "요청한 키프레임보다 앞의 것");
        assertEquals(15, stall.inDecoder());
    }

    @Test
    void 넣은_적_없는_타임스탬프는_되살아남이_아니다() {
        flowing(30);
        swallowing(16);
        long key = keyframe();
        assertNull(stall.output(key + 7, nowNs), "코덱이 지어낸 타임스탬프");
        assertNotNull(stall.output(key, nowNs));
    }

    @Test
    void 받지_않은_키프레임은_다음_키프레임이_대신한다() {
        flowing(30);
        swallowing(16);
        long refused = keyframe();
        stall.rejected(refused);
        assertEquals(15, stall.inDecoder());
        long key = keyframe();
        DecoderStall.Recovery r = out(key);
        assertNotNull(r);
        assertTrue(r.onKeyframe);
        assertEquals(15, r.skipped);
    }

    @Test
    void 디코더를_다시_설정하면_처음부터_본다() {
        flowing(30);
        swallowing(16);
        assertEquals(1, asked);
        stall.reset();                       // 복구(flush·restart)나 Surface 교체
        assertEquals(0, stall.inDecoder());
        swallowing(60);                      // 새 디코더가 아직 한 장도 내놓지 않았다
        assertEquals(1, asked);
        out(keyframe());
        flowing(30);
        swallowing(16);
        assertEquals(2, asked);
        assertEquals(2, stall.requests());
    }
}
