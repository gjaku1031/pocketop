package io.github.gjaku1031.pocketop.ui;

/**
 * 폰 타일의 긴 글(라벨·작은 글씨)이 타일 안에서 옆으로 흐르는 자리 (#448).
 * 안드로이드 클래스를 쓰지 않는다: 너비 판단과 흐름 위치만 계산하고, 그리기는 {@link TileGrid} 가 한다.
 */
final class TileMarquee {
    private TileMarquee() {}

    /** 처음과 끝에서 멈추는 시간: 첫 글자와 마지막 글자를 읽을 틈 */
    static final long PAUSE_MS = 1_500;

    /** 글자를 줄여 넣을 때의 가장 작은 배율: 이보다 줄이면 폰을 손에 들고 읽기 어렵다 */
    static final float MIN_SCALE = 0.78f;

    /** 조금 넘치는 글은 글자를 줄여 다 보인다 (#27: 영어 이름이 잘려 보였다). 줄여도 넘치면 1: 본디 크기로 흐른다 */
    static float scale(float textW, float boxW) {
        float s = textW <= 0 ? 1f : boxW / textW;
        return s >= 1f || s < MIN_SCALE ? 1f : s;
    }

    /** 글 너비가 안쪽 너비를 넘을 때만 흐른다. 꼭 맞으면 가운데에 그대로 */
    static boolean flows(float textW, float boxW) { return textW > boxW; }

    /** 시각 ms 에 글을 왼쪽으로 민 양(px). 흐르지 않는 글은 0 */
    static float shift(float textW, float boxW, float pxPerSec, long ms) {
        if (!flows(textW, boxW)) return 0f;
        long t = phase(textW, boxW, pxPerSec, ms) - PAUSE_MS;
        if (t <= 0) return 0f;
        return Math.min(textW - boxW, t / 1000f * pxPerSec);
    }

    /**
     * 시각 ms 에서 다음에 자리가 바뀔 때까지 남은 ms: 흐르는 중이면 0(매 프레임), 멈춤 중이면 멈춤이 끝날 때까지,
     * 흐르지 않는 글은 -1(다시 그릴 일 없음). 멈춤 동안 매 프레임 다시 그리지 않게 한다 (#448 리뷰: UI 스레드가 입력 잡기도 맡음)
     */
    static long waitMs(float textW, float boxW, float pxPerSec, long ms) {
        if (!flows(textW, boxW)) return -1;
        long travel = travelMs(textW, boxW, pxPerSec), p = phase(textW, boxW, pxPerSec, ms);
        if (p < PAUSE_MS) return PAUSE_MS - p;
        if (p < PAUSE_MS + travel) return 0;
        return 2 * PAUSE_MS + travel - p;
    }

    /** 넘치는 양을 다 흐르는 데 걸리는 ms */
    private static long travelMs(float textW, float boxW, float pxPerSec) {
        return (long) Math.ceil((textW - boxW) / pxPerSec * 1000f);
    }

    /** 한 바퀴(처음 멈춤 + 흐름 + 끝 멈춤) 안으로 접은 시각 */
    private static long phase(float textW, float boxW, float pxPerSec, long ms) {
        return Math.floorMod(ms, PAUSE_MS + travelMs(textW, boxW, pxPerSec) + PAUSE_MS);
    }
}
