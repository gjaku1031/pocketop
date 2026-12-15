package io.github.gjaku1031.pocketop.ui;

/**
 * 사용률 막대와 칩 아이콘(Claude 마스코트·톱니바퀴) 그리기 (#372): 데스크탑 위 막대의 칩·사용량 창·모니터링 창이 같은 모양을 쓴다.
 * 막대는 예전 모니터 사이드바 사용량(#35·#96)처럼 둥근 홈(SURFACE0) 위에 둥근 채움이다. 머신 값은 {@link TopBarMeter#level}
 * 단계에 따라 초록 → 노랑 → 빨강, Claude 사용량은 Claude 주황({@link #CLAUDE})이고 85% 를 넘으면 빨강 (사용자 12-05).
 * 그리기 목록({@link PaintOps}, #421)에 적는다. 안드로이드 API 를 쓰지 않는다.
 */
public final class MeterPaint {
    /** Claude 브랜드 주황 '클레이' #D97757 */
    public static final int CLAUDE = Palette.CLAUDE;

    private MeterPaint() { }

    /** 머신 사용률 % 의 색 */
    public static int color(double pct) {
        switch (TopBarMeter.level(pct)) {
            case 0: return Palette.GREEN;
            case 1: return Palette.YELLOW;
            default: return Palette.RED;
        }
    }

    /** Claude 사용률 % 의 색: 주황, 85% 부터 빨강 */
    public static int claudeColor(double pct) { return TopBarMeter.level(pct) == 2 ? Palette.RED : CLAUDE; }

    /** 둥근 막대 (머신 색) */
    public static void bar(PaintOps p, float l, float top, float r, float h, double pct) { bar(p, l, top, r, h, pct, color(pct)); }

    /** 둥근 막대: 홈 위에 pct% 만큼 fill 색 (모르면 홈만). 채움은 적어도 높이만큼 (0% 가 아닌 값이 보이게) */
    public static void bar(PaintOps p, float l, float top, float r, float h, double pct, int fill) {
        float rad = h / 2f;
        p.fillRound(l, top, r, top + h, rad, Palette.SURFACE0);
        if (Double.isNaN(pct) || pct <= 0) return;
        float w = (float) ((r - l) * Math.min(100, pct) / 100);
        p.fillRound(l, top, l + Math.max(h, w), top + h, rad, fill);
    }

    /**
     * Claude Code 픽셀 마스코트 (예전 사이드바·패널 줄의 Claude 로고 #44, 58099f73 에서 지운 ui/AgentLogo 의 CLAUDE_SHAPE).
     * 출처 herdr-app {@code defaults/icons/claude.svg} (Apache-2.0) 의 path 를 꼭짓점으로 풀었다 (직선뿐, 눈 두 칸은 evenodd 구멍).
     * 몸 칸은 viewBox 의 x 0~24, y 5~20
     */
    static final float[][] MASCOT = {
            {20.998f, 10.949f, 24f, 10.949f, 24f, 14.051f, 21f, 14.051f, 21f, 17.079f, 19.513f, 17.079f, 19.513f, 20f, 18f, 20f, 18f, 17.079f,
                    16.513f, 17.079f, 16.513f, 20f, 15f, 20f, 15f, 17.079f, 9f, 17.079f, 9f, 20f, 7.488f, 20f, 7.488f, 17.079f, 6f, 17.079f,
                    6f, 20f, 4.487f, 20f, 4.487f, 17.079f, 3f, 17.079f, 3f, 14.05f, 0f, 14.05f, 0f, 10.95f, 3f, 10.95f, 3f, 5f, 20.998f, 5f},
            {6f, 10.949f, 7.488f, 10.949f, 7.488f, 8.102f, 6f, 8.102f},
            {16.51f, 10.949f, 18f, 10.949f, 18f, 8.102f, 16.51f, 8.102f},
    };

    /** 마스코트 너비 : 높이 */
    public static final float MASCOT_ASPECT = 24f / 15f;

    /**
     * 움직일 조각으로 나눈 마스코트 (#429, 데스크탑 위 막대): 몸(눈 구멍 그대로)·팔 둘·다리 두 짝·눈꺼풀. 눈꺼풀을 뺀 조각을 합치면
     * {@link #MASCOT} 와 같은 모양이다. 이음매가 비치지 않게 팔·다리는 몸 안으로 조금 겹친다 (같은 색). 눈꺼풀은 눈을 감을 때만 보인다.
     * 차례는 {@link #MASCOT_PART_NAMES} 와 같다
     */
    static final float[][][] MASCOT_PARTS = {
            {{3f, 5f, 21f, 5f, 21f, 17.079f, 3f, 17.079f}, MASCOT[1], MASCOT[2]},
            {{0f, 10.95f, 3.5f, 10.95f, 3.5f, 14.05f, 0f, 14.05f}},
            {{20.5f, 10.949f, 24f, 10.949f, 24f, 14.051f, 20.5f, 14.051f}},
            {{4.487f, 16.6f, 6f, 16.6f, 6f, 20f, 4.487f, 20f}, {15f, 16.6f, 16.513f, 16.6f, 16.513f, 20f, 15f, 20f}},
            {{7.488f, 16.6f, 9f, 16.6f, 9f, 20f, 7.488f, 20f}, {18f, 16.6f, 19.513f, 16.6f, 19.513f, 20f, 18f, 20f}},
            {{5.8f, 7.9f, 7.7f, 7.9f, 7.7f, 11.15f, 5.8f, 11.15f}, {16.3f, 7.9f, 18.2f, 7.9f, 18.2f, 11.15f, 16.3f, 11.15f}},
    };

    /** 마스코트 조각 이름 (위젯 PocketopMotion.qml 이 이 이름으로 움직인다, tools/rootfs/mac-desktop-test.sh 가 견준다) */
    static final String[] MASCOT_PART_NAMES = {"body", "armL", "armR", "legA", "legB", "lids"};

    /** 머신 칩 톱니바퀴의 조각 이름: 위젯이 CPU 가 바쁠 때 돌린다 (#429) */
    static final String SPIN = "spin";

    /**
     * Claude 마스코트를 왼쪽 끝 x, 세로 가운데 cy, 높이 h 로 그린다. 위젯이 따로 움직이도록 조각으로 나눠 적는다 ({@link #MASCOT_PARTS}, #429)
     */
    public static void claudeMascot(PaintOps p, float x, float cy, float h, int color) {
        float s = h / 15f, dy = cy - 12.5f * s;
        for (int i = 0; i < MASCOT_PARTS.length; i++) {
            p.part(MASCOT_PART_NAMES[i], x + 12f * s, cy);
            p.polygons(MASCOT_PARTS[i], x, dy, s, color);
        }
        p.part(null, 0, 0);
    }

    /**
     * 톱니바퀴 (머신 칩 머리, 사용자 12-07: 예전 프로세서 칩 대신): 너비 1 인 아이콘의 가운데 기준 (scale = 지름).
     * 이빨 {@value #GEAR_TEETH} 개 + 가운데 구멍 (evenodd). 한 번 만들어 두고 같은 배열을 쓴다
     */
    static final int GEAR_TEETH = 8;
    static final float[][] GEAR = gearShape();

    private static float[][] gearShape() {
        // 이빨 하나: 뿌리(반지름 0.36) ±16° → 끝(0.5) ±9°, 이빨 사이 뿌리 가운데에 점 하나 더 (둥글게)
        float[] rim = new float[GEAR_TEETH * 5 * 2];
        int k = 0;
        for (int i = 0; i < GEAR_TEETH; i++) {
            double c = i * 360.0 / GEAR_TEETH - 90;
            double[][] pts = {{0.36, c - 16}, {0.5, c - 9}, {0.5, c + 9}, {0.36, c + 16}, {0.36, c + 180.0 / GEAR_TEETH}};
            for (double[] q : pts) {
                rim[k++] = (float) (q[0] * Math.cos(Math.toRadians(q[1])));
                rim[k++] = (float) (q[0] * Math.sin(Math.toRadians(q[1])));
            }
        }
        float[] hole = new float[12 * 2];
        for (int i = 0; i < 12; i++) {
            hole[2 * i] = (float) (0.16 * Math.cos(Math.toRadians(i * 30)));
            hole[2 * i + 1] = (float) (0.16 * Math.sin(Math.toRadians(i * 30)));
        }
        return new float[][]{rim, hole};
    }

    /**
     * 톱니바퀴 아이콘 (머신 칩 머리): 가운데 cx·cy, 지름 s. 통째로 한 조각({@link #SPIN}, #429): 데스크탑 위 막대 위젯이
     * CPU 가 바쁠 때 가운데를 축으로 천천히 돌린다
     */
    public static void gear(PaintOps p, float cx, float cy, float s, int color) {
        p.part(SPIN, cx, cy);
        p.polygons(GEAR, cx, cy, s, color);
        p.part(null, 0, 0);
    }
}
