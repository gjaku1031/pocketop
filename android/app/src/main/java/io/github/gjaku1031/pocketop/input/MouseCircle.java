package io.github.gjaku1031.pocketop.input;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 디버그 명령 {@code debug mouse circle} 의 원 궤적: 박자마다 원 위의 다음 자리까지의 상대 이동(모니터 px)을 낸다.
 * 사람이 원을 그리던 "마우스를 움직일 때" 측정 조건을 사람 없이 만든다. 지금 커서 자리에서 시작해 원을 돌고,
 * 끝나는 박자에 시작 자리로 돌아온다 (낸 이동의 합이 0). 시각은 박자의 시각(Choreographer frameTimeNanos)이라
 * 박자 하나가 늦으면 다음 이동이 그만큼 커진다 — 진짜 마우스처럼 시간에 따른 자리를 따른다.
 * <p>
 * 안드로이드 클래스를 쓰지 않는다 (단위 테스트). 박자를 받아 넣는 것은 {@link MouseController#circle}.
 */
@NotShown("디버그 인텐트의 답과 로그")
public final class MouseCircle {
    public static final double DEFAULT_SECONDS = 30, DEFAULT_RADIUS = 300, DEFAULT_TURNS = 1;
    public static final double MAX_SECONDS = 600, MAX_RADIUS = 2000, MAX_TURNS = 10;

    final double seconds, radius, turnsPerSecond;
    private long startNanos = -1;
    /** 지금까지 낸 이동의 합 (시작 자리 기준) */
    private double sumX, sumY;
    private int steps;
    private boolean done;

    private MouseCircle(double seconds, double radius, double turnsPerSecond) {
        this.seconds = seconds;
        this.radius = radius;
        this.turnsPerSecond = turnsPerSecond;
    }

    /**
     * 원 궤적을 만든다.
     *
     * @param seconds        도는 시간 (초, 0 넘고 {@link #MAX_SECONDS} 이하)
     * @param radius         반지름 (모니터 px, {@link #MAX_RADIUS} 이하)
     * @param turnsPerSecond 초당 바퀴 ({@link #MAX_TURNS} 이하)
     * @return 새 궤적 (아직 박자를 받지 않음)
     * @throws IllegalArgumentException 범위를 넘었다 (글은 답에 그대로 쓴다)
     */
    public static MouseCircle of(double seconds, double radius, double turnsPerSecond) {
        if (!(seconds > 0 && seconds <= MAX_SECONDS)) throw new IllegalArgumentException("초는 0 넘고 " + (int) MAX_SECONDS + " 이하");
        if (!(radius > 0 && radius <= MAX_RADIUS)) throw new IllegalArgumentException("반지름은 0 넘고 " + (int) MAX_RADIUS + "px 이하");
        if (!(turnsPerSecond > 0 && turnsPerSecond <= MAX_TURNS)) throw new IllegalArgumentException("초당 바퀴는 0 넘고 " + (int) MAX_TURNS + " 이하");
        return new MouseCircle(seconds, radius, turnsPerSecond);
    }

    /**
     * 이 박자(frameTimeNanos)에 낼 이동 {dx, dy}. 첫 박자가 시각 0 이고 이동 0 이다.
     * 시간이 다 된 박자는 시작 자리로 돌아오는 이동을 내고 {@link #done()} 이 된다.
     *
     * @param frameNanos 박자의 시각 (Choreographer 의 frameTimeNanos)
     * @return 이동 {dx, dy} (모니터 px), 끝난 뒤에는 null
     */
    public float[] step(long frameNanos) {
        if (done) return null;
        if (startNanos < 0) startNanos = frameNanos;
        double t = (frameNanos - startNanos) / 1e9, tx, ty;
        if (t >= seconds) {
            tx = 0; ty = 0; done = true;
        } else {
            double a = 2 * Math.PI * turnsPerSecond * t;
            // 시작 자리가 원의 오른쪽 끝: 중심은 커서의 왼쪽 반지름만큼. 화면 y 는 아래로라 시계 방향으로 돈다
            tx = radius * (Math.cos(a) - 1);
            ty = radius * Math.sin(a);
        }
        float dx = (float) (tx - sumX), dy = (float) (ty - sumY);
        sumX += dx; sumY += dy;
        steps++;
        return new float[]{dx, dy};
    }

    /** @return 시간이 다 되어 끝났는가 */
    public boolean done() { return done; }

    /** @return 낸 박자 수 (로그) */
    public int steps() { return steps; }

    /** @return 답·로그에 쓰는 한 줄 (초·반지름·빠르기) */
    public String describe() {
        return fmt(seconds) + "초, 반지름 " + fmt(radius) + "px, 초당 " + fmt(turnsPerSecond) + "바퀴";
    }

    private static String fmt(double v) { return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v); }
}
