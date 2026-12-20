package io.github.gjaku1031.pocketop.terminal;

import java.util.Arrays;

/**
 * 글자 하나(UTF-16 한두 단위)의 폭 캐시: 한글·기호 같은 ASCII 가 아닌 글자는 칸마다 {@code Paint.measureText} 를 불러
 * 줄을 다시 기록하는 시간의 큰 몫이었다. 폭은 글꼴 설정과 굵게·기울임에만 달려 있으므로 그 둘로 찾는다.
 * 글꼴 설정이 바뀌면 {@link #clear}. 세 단위 이상(이모지 잇기 등)은 드물어 캐시하지 않는다. 메인 스레드 전용.
 */
public final class GlyphWidths {
    /** 글자 폭을 실제로 재는 쪽 (보통 {@code Paint.measureText}). */
    public interface Measure {
        /**
         * 글자 폭을 잰다.
         *
         * @param t 글자 배열
         * @param s 시작 자리
         * @param l 길이 (UTF-16 단위)
         * @return 폭 (px)
         */
        float of(char[] t, int s, int l);
    }

    private static final int CAP = 4096, MAX = CAP * 3 / 4;
    private final long[] keys = new long[CAP];   // 0 = 빈칸
    private final float[] widths = new float[CAP];
    private int size;

    /**
     * 글자 하나의 폭. 한두 단위면 캐시에서 찾고, 없으면 재서 넣는다 (꽉 차면 모두 비운다).
     *
     * @param t     글 버퍼
     * @param s     글자의 시작 자리
     * @param l     글자의 UTF-16 단위 수
     * @param style 굵게·기울임 비트 (0..3). 재는 쪽(m)의 Paint 는 그 모양으로 맞춰 둔 상태여야 한다
     * @param m     캐시에 없을 때 재는 쪽
     * @return 폭 (픽셀)
     */
    public float get(char[] t, int s, int l, int style, Measure m) {
        if (l < 1 || l > 2) return m.of(t, s, l);
        long key = 1L << 40 | (long) t[s] << 20 | (long) (l == 2 ? t[s + 1] : 0) << 4 | (style & 3) << 1 | (l - 1);
        int i = slot(key);
        while (keys[i] != 0) {
            if (keys[i] == key) return widths[i];
            i = (i + 1) & (CAP - 1);
        }
        float w = m.of(t, s, l);
        if (size >= MAX) { clear(); i = slot(key); }
        keys[i] = key;
        widths[i] = w;
        size++;
        return w;
    }

    /** 캐시를 비운다. 글꼴 설정(크기·글꼴·두께)이 바뀌면 부른다. */
    public void clear() {
        Arrays.fill(keys, 0L);
        size = 0;
    }

    int size() { return size; }

    private static int slot(long key) { return (int) ((key * 0x9E3779B97F4A7C15L) >>> 52); }
}
