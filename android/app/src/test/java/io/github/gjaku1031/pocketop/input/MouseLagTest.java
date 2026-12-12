package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * 마우스 지연 재기 (#233): 이동마다 사건→받음→내보냄→모니터 표시를 적고, 표시 시각은 같은 트랜잭션에 갈아 끼운 버퍼의 fence 로 받는다.
 * 시계는 가짜다 (ms 단위로 옮긴다).
 */
class MouseLagTest {
    private static final long MS = 1_000_000L;
    private long now = 1000 * MS;
    private final MouseLag lag = new MouseLag(() -> now);

    /** 표의 한 줄 (머리 다섯 줄 뒤)의 앞 열 열 개: 단계마다의 시각 (#233) */
    private static String row(MouseLag.Result r, int i) {
        return String.join("\t", java.util.Arrays.copyOf(r.tsv().get(5 + i).split("\t"), 10));
    }

    /** 표의 한 줄의 뒤 열 다섯 개: 커서 자리, 옛 기록과 맞춘 열 셋 (그린 자리 = 커서 자리, 내다본 표시 시각 0) */
    private static String aim(MouseLag.Result r, int i) {
        String[] f = r.tsv().get(5 + i).split("\t");
        return String.join("\t", java.util.Arrays.copyOfRange(f, 10, 15));
    }

    /** 표의 한 줄의 끝 열 셋: 트랜잭션 완료 소식의 집힌 시각, 소식을 받은 때, fence 가 어땠나 (#256, v4) */
    private static String ack(MouseLag.Result r, int i) {
        String[] f = r.tsv().get(5 + i).split("\t");
        return String.join("\t", java.util.Arrays.copyOfRange(f, 15, f.length));
    }

    /** 이동 하나: 사건은 wait ms 전에 났고, 받자마자 path 로 내보낸다. 표시 시각을 잴 표본이면 그 번호 */
    private int move(long waitMs, char path) {
        lag.moved(now - waitMs * MS, now - waitMs * MS, 1, true);
        int id = lag.applied(path);
        lag.done(Float.NaN, Float.NaN);
        return id;
    }

    @Test
    void 기록하지_않을_때는_아무것도_적지_않는다() {
        lag.moved(now, now, 1, true);
        assertFalse(lag.pending());
        assertEquals(-1, lag.applied(MouseLag.LAYER));
        lag.done(Float.NaN, Float.NaN);

        lag.start("조건");
        assertEquals(0, lag.finish().moves());
    }

    @Test
    void 이동_하나의_단계를_적는다() {
        lag.start("모니터 앱 terminal");
        now += 100 * MS;
        lag.moved(now - 12 * MS, now - 20 * MS, 3, true);   // 박자에 모여 셋이 한 번에: 마지막 것이 12ms, 첫 것이 20ms 기다렸다
        assertTrue(lag.pending());
        now += MS;
        int id = lag.applied(MouseLag.LAYER);
        assertEquals(0, id);
        assertFalse(lag.pending(), "한 이동의 커서 갱신은 한 번만 적는다");
        assertEquals(-1, lag.applied(MouseLag.LAYER));
        lag.done(Float.NaN, Float.NaN);
        lag.shown(id, now + 25 * MS);

        MouseLag.Result r = lag.finish();

        assertEquals(1, r.moves());
        List<String> tsv = r.tsv();
        assertEquals("# pocketop mouse lag v5", tsv.get(0));
        assertEquals("# 조건: 모니터 앱 terminal", tsv.get(1));
assertEquals("seq\treal\tbatch\toldest_ns\tevent_ns\thandle_ns\tpath\tapply_ns\tshown_ns\thow\tx\ty\tdrawn_x\tdrawn_y\ttarget_ns\tlatch_ns\tack_ns\tfence",
                tsv.get(4));
        assertEquals("0\t1\t3\t" + 1080 * MS + "\t" + 1088 * MS + "\t" + 1100 * MS + "\tL\t" + 1101 * MS + "\t" + 1126 * MS + "\tD", row(r, 0));
        assertEquals("이동 1 (진짜 1 · 원 그리기 0), 표시 시각 잰 것 1 (같은 합성 0 · 못 잼 0)"
                + " | 사건→받음 평균 12.0 · 최대 12.0 ms | 받음→내보냄 평균 1.0 · 최대 1.0 ms"
                + " | 내보냄→모니터 표시 평균 25.0 · 최대 25.0 ms | 사건→모니터 표시 평균 38.0 · 최대 38.0 ms", r.summary());
    }

    @Test
    void 이동_뒤의_커서_자리를_그_이동에_적는다() {
        // #256: 커서는 늘 실제 자리에 그린다. 분석(mouse-lag.py)이 박자마다 화면에 나간 자리를 되살려 흔들림을 잰다
        lag.start("");
        now += 100 * MS;
        lag.moved(now - MS, now - MS, 1, true);
        int id = lag.applied(MouseLag.LAYER);
        lag.done(500.25f, 300f);
        lag.shown(id, now + 21 * MS);
        lag.done(1, 1);   // 처리 중인 이동이 없다: 적지 않는다

        MouseLag.Result r = lag.finish();

        assertEquals("500.3\t300.0\t500.3\t300.0\t0", aim(r, 0), "옛 기록의 '그린 자리' 열에는 같은 자리를, 내다본 표시 시각은 0");
        assertEquals(6, r.tsv().size());
    }

    @Test
    void 버튼이_바뀐_때와_그_자리를_적는다() {
        // #256 클릭 자리 = 보이는 자리: 누른 때·뗀 때의 커서 자리(= PC·데스크탑으로 간 자리)를 적어, 그 순간 화면에 나가 있던 자리와 견준다
        lag.start("");
        now += 100 * MS;
        lag.moved(now - MS, now - MS, 1, true);
        lag.applied(MouseLag.LAYER);
        lag.done(500f, 300f);
        now += 50 * MS;
        lag.buttons(now - MS, 1, 500f, 300f);
        now += 30 * MS;
        lag.buttons(now - MS, 0, 500f, 300f);

        MouseLag.Result r = lag.finish();

        assertEquals(1, r.moves(), "버튼 줄은 이동으로 세지 않는다");
        assertEquals("1\t3\t1\t" + 1149 * MS + "\t" + 1149 * MS + "\t" + 1150 * MS + "\t-\t0\t0\t-", row(r, 1));
        assertEquals("500.0\t300.0\t500.0\t300.0\t0", aim(r, 1));
        assertEquals("2\t3\t0\t" + 1179 * MS + "\t" + 1179 * MS + "\t" + 1180 * MS + "\t-\t0\t0\t-", row(r, 2));
        assertTrue(r.summary().contains(", 버튼 바뀜 2"), r.summary());
    }

    @Test
    void 트랜잭션_완료_소식으로는_자리마다_재고_집힌_시각을_적는다() {
        // #256: 완료 소식은 버퍼를 건드리지 않아 촘촘히 재도 서로 덮지 않는다. 집힌 시각이 같은 것끼리가 한 합성이다
        lag.probeGap(0);
        lag.start("");
        now += 100 * MS;
        int a = move(1, MouseLag.LAYER);
        now += MS;
        int b = move(1, MouseLag.LAYER);
        now += MS;
        int c = move(1, MouseLag.LAYER);
        assertEquals(List.of(0, 1, 2), List.of(a, b, c));
        lag.shown(a, 1130 * MS, 1113 * MS, 1132 * MS, MouseLag.FENCE_OK);
        lag.shown(b, 1130 * MS, 1113 * MS, 1132 * MS, MouseLag.FENCE_OK);
        lag.shown(c, -3, 1113 * MS, 1132 * MS, MouseLag.FENCE_PENDING);

        MouseLag.Result r = lag.finish();

        assertTrue(row(r, 0).endsWith("\t" + 1130 * MS + "\tD"));
        assertEquals(1113 * MS + "\t" + 1132 * MS + "\tv", ack(r, 0));
        assertEquals(1113 * MS + "\t" + 1132 * MS + "\tv", ack(r, 1));
        assertTrue(row(r, 2).endsWith("\t" + 1130 * MS + "\tS"), "fence 를 못 받았다: 앞 표본과 같은 합성으로 적는다 (집힌 시각이 가른다)");
        assertEquals(1113 * MS + "\t" + 1132 * MS + "\tp", ack(r, 2));
    }

    @Test
    void 처리_중인_이동이_없으면_커서_갱신을_적지_않는다() {
        // 터미널 출력·한글 조합처럼 마우스와 무관한 다시 그리기가 앞 이동의 것으로 적히지 않게
        lag.start("");
        lag.moved(now, now, 1, true);
        lag.done(Float.NaN, Float.NaN);
        now += 500 * MS;

        assertFalse(lag.pending());
        assertEquals(-1, lag.applied(MouseLag.LAYER));

        assertTrue(row(lag.finish(), 0).endsWith("\t-\t0\t0\t-"), "커서 갱신이 나가지 않은 이동 (화면 끝, 숨은 커서)");
    }

    @Test
    void 표시_시각은_간격을_두고_잰다() {
        // 버퍼 갈아 끼우기를 박자 하나에 둘 넘게 하지 않는다: 그 사이의 이동은 내보낸 때까지만 적는다
        lag.start("");
        now += 100 * MS;
        assertEquals(0, move(1, MouseLag.LAYER));
        now += 4 * MS;
        assertEquals(-1, move(1, MouseLag.LAYER));
        now += 4 * MS;
        assertEquals(-1, move(1, MouseLag.LAYER), "8ms: 아직");
        now += MS;
        assertEquals(3, move(1, MouseLag.LAYER), "9ms 뒤");
        lag.shown(0, now + 10 * MS);
        lag.shown(3, now + 27 * MS);

        MouseLag.Result r = lag.finish();

        assertTrue(row(r, 1).endsWith("\tL\t" + 1104 * MS + "\t0\t-"));
        assertTrue(row(r, 3).endsWith("\tD"));
        assertTrue(r.summary().contains("표시 시각 잰 것 2 "));
    }

    @Test
    void fence_가_없는_표본은_앞_표본과_같은_합성으로_본다() {
        // 한 합성에 버퍼 둘: 표시 fence 는 앞의 것이 받고, 뒤의 것은 "fence 없음" 을 먼저 받는다
        lag.start("");
        now += 100 * MS;
        int a = move(1, MouseLag.LAYER);
        now += 9 * MS;
        int b = move(1, MouseLag.LAYER);
        lag.shown(b, -1);
        lag.shown(a, 1130 * MS);

        MouseLag.Result r = lag.finish();

        assertTrue(row(r, 0).endsWith("\t" + 1130 * MS + "\tD"));
        assertTrue(row(r, 1).endsWith("\t" + 1130 * MS + "\tS"), "둘 다 그 합성에 표시됐다");
        assertTrue(r.summary().contains("표시 시각 잰 것 2 (같은 합성 1 · 못 잼 0)"));
        assertTrue(r.summary().contains("내보냄→모니터 표시 평균 25.5 · 최대 30.0 ms"));
    }

    @Test
    void 앞_표본의_표시가_제_내보냄보다_먼저면_못_잰_것이다() {
        // 앞 합성이 이미 나간 뒤에 내보낸 갱신: 그 시각을 빌리면 지연이 음수가 된다
        lag.start("");
        now += 100 * MS;
        int a = move(1, MouseLag.LAYER);
        lag.shown(a, 1110 * MS);
        now += 30 * MS;
        int b = move(1, MouseLag.LAYER);
        lag.shown(b, -1);
        now += 30 * MS;
        move(1, MouseLag.LAYER);   // fence 가 끝내 오지 않았다

        MouseLag.Result r = lag.finish();

        assertTrue(row(r, 1).endsWith("\t0\t?"));
        assertTrue(row(r, 2).endsWith("\t0\t?"));
        assertTrue(r.summary().contains("표시 시각 잰 것 1 (같은 합성 0 · 못 잼 2)"));
    }

    @Test
    void 내보냄보다_이른_fence_시각은_믿지_않는다() {
        lag.start("");
        now += 100 * MS;
        int a = move(1, MouseLag.LAYER);
        lag.shown(a, 1090 * MS);

        assertTrue(row(lag.finish(), 0).endsWith("\tL\t" + 1100 * MS + "\t0\t?"));
    }

    @Test
    void 원_그리기는_받은_때부터_센다() {
        // 원 그리기의 사건 시각은 그 박자의 시각이라 입력이 기다린 시간이 없다
        lag.start("");
        now += 100 * MS;
        lag.moved(now - 3 * MS, now - 3 * MS, 1, false);
        int id = lag.applied(MouseLag.LAYER);
        lag.done(Float.NaN, Float.NaN);
        lag.shown(id, now + 40 * MS);

        MouseLag.Result r = lag.finish();

        assertTrue(row(r, 0).startsWith("0\t0\t1\t"));
        assertEquals("이동 1 (진짜 0 · 원 그리기 1), 표시 시각 잰 것 1 (같은 합성 0 · 못 잼 0)"
                + " | 사건→받음 표본 없음 | 받음→내보냄 평균 0.0 · 최대 0.0 ms"
                + " | 내보냄→모니터 표시 평균 40.0 · 최대 40.0 ms | 받음→모니터 표시 평균 40.0 · 최대 40.0 ms", r.summary());
    }

    @Test
    void 멈춘_뒤의_이동은_적지_않지만_표시_시각은_받는다() {
        lag.start("");
        now += 100 * MS;
        int a = move(1, MouseLag.LAYER);
        lag.stop();
        now += 20 * MS;
        assertEquals(-1, move(1, MouseLag.LAYER));
        lag.shown(a, now);

        MouseLag.Result r = lag.finish();

        assertEquals(1, r.moves());
        assertTrue(row(r, 0).endsWith("\tD"));
    }

    @Test
    void 이동이_없으면_요약이_까닭을_적는다() {
        lag.start("");
        assertTrue(lag.finish().summary().startsWith("이동 0 — 기록하는 동안 마우스가 움직이지 않았다"));
    }

    @Test
    void 새_기록은_앞_기록을_버린다() {
        lag.start("앞");
        move(1, MouseLag.LAYER);
        lag.start("뒤");
        now += 100 * MS;
        move(2, MouseLag.LAYER);

        MouseLag.Result r = lag.finish();

        assertEquals(1, r.moves());
        assertEquals("# 조건: 뒤", r.tsv().get(1));
    }
}
