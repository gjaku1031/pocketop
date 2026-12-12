package io.github.gjaku1031.pocketop.pacesetter;

import java.util.Arrays;

/**
 * 박자 길이 재기 (#217): Choreographer 가 박자마다 알려 주는 박자 길이에서 그 화면의 실제 주사율을 읽는다.
 * <p>
 * 기준 화면이 모니터인 동안(ADR-0025) 이 값이 모니터의 실제 주사율이다 (QHD 60 은 59.951Hz). 스트림을 그 주사율로 받아야
 * 박자마다 한 장이 된다: {@code Display} 의 주사율(60.000004)로 받으면 20초에 한 장이 남는다.
 * 박자 소식이 말하는 길이는 SurfaceFlinger 가 화면의 vsync 를 재서 맞춘 값이라 그대로 맞다 (12-01 실기: 16.6804ms, 영상의 실제
 * 표시 시각 4000 박자로 잰 16.68041ms 와 같다). 소식의 표시 시각 사이를 박자 수로 나누는 것은 오히려 20~40ppm 흔들렸다
 * (16.6807~16.6811ms). 그래서 최근 소식들의 가운데값을 쓴다: 기준 화면이 막 바뀐 때의 튀는 값 몇 개를 거른다.
 * <p>
 * 안드로이드 클래스를 쓰지 않는다 (단위 테스트). 소식은 Choreographer 스레드들이, 읽는 것은 메인이 해 모두 잠그고 한다.
 */
final class BeatMeter {
    /** 이만큼의 소식을 본 뒤에 답한다 (60Hz 로 0.5초) */
    static final int MIN_BEATS = 30;
    /** 가운데값을 고르는 소식 수 */
    private static final int WINDOW = 64;
    /**
     * 소식이 말하는 박자 길이가 재던 것과 이만큼(1/N, 16.68ms 에 8µs) 넘게 다르면 기준 화면이나 모드가 바뀐 것이다: 처음부터.
     * 모니터(16.680ms)와 폰(16.646ms)이 34µs 다르고, 같은 화면에서 소식의 길이는 1µs 안에서 오간다
     */
    private static final long CHANGED_PART = 2000;

    private final long[] recent = new long[WINDOW];
    private int count;
    private long periodNs;

    /** 박자 소식 하나가 말하는 박자 길이 (모르면 0: 그 소식은 쓰지 않는다) */
    synchronized void beat(long modelPeriodNs) {
        if (modelPeriodNs <= 0) return;
        if (count > 0) {
            long last = recent[(count - 1) % WINDOW];
            if (Math.abs(modelPeriodNs - last) > last / CHANGED_PART) reset();
        }
        recent[count++ % WINDOW] = modelPeriodNs;
        if (count < MIN_BEATS) return;
        long[] sorted = Arrays.copyOf(recent, Math.min(count, WINDOW));
        Arrays.sort(sorted);
        periodNs = sorted[sorted.length / 2];
    }

    /** 잰 박자 길이 (ns). 아직 못 쟀으면 0 */
    synchronized long periodNs() {
        return periodNs;
    }

    /** 잊는다 (기준 화면이 바뀌었다) */
    synchronized void reset() {
        count = 0;
        periodNs = 0;
    }
}
