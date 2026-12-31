package io.github.gjaku1031.pocketop.gui;

/**
 * 게스트의 소리를 폰의 박자에 맞춘다. 게스트는 제 시계로 소리를 만들어 보내고 폰은 제 시계로 내므로, 그대로 쓰면 밀려서 영상보다 늦어지거나
 * 모자라서 튄다 (지금 판은 게스트가 파이프에 쓰다 기다려 폰의 박자를 따랐다).
 * <ul>
 * <li>소리가 새로 시작하면 무음을 조금 앞세운다: 다음 묶음이 조금 늦어도 비지 않게. 소리가 이어지는데 비면 이 여유를 늘린다.</li>
 * <li>{@value #WINDOW_MS}ms 동안 가장 적게 남은 양을 본다. 여유보다 많으면 5ms 를 빼고, 바닥이 가까우면 5ms 를 더한다. 앞뒤를 겹쳐 이어 티 나지 않게 한다.</li>
 * <li>한꺼번에 밀려 온 것(앱이 멎었다 깸)은 지금 것이 될 때까지 통째로 버린다.</li>
 * </ul>
 * 문라이트 소리의 {@code AudioBacklog} 와 하는 일이 닮았지만, 그쪽은 짧게 흔들리는 망의 5ms 묶음을 다루고 모자란 쪽은 맡지 않는다.
 * 한 스레드에서만 부른다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class SoundPace {
    /** 한 번에 받는 가장 큰 묶음 (프레임) */
    static final int MAX = 1024;
    /** {@link #out} 의 크기 (표본): 묶음에 앞세울 무음이나 더할 5ms 까지 */
    static final int OUT = (MAX + 60 * 48) * 2;
    static final int WINDOW_MS = 10_000;

    private static final int MS = 48;
    /** 빼거나 더하는 양이자 겹쳐 잇는 길이 (프레임) */
    private static final int STEP = 5 * MS;
    /** 새로 시작할 때 앞세울 무음의 처음 값과 끝 값, 비었을 때 늘리는 양 (프레임) */
    private static final int LEAD = 20 * MS, LEAD_MAX = 60 * MS, LEAD_STEP = 10 * MS;
    /** 가장 적게 남은 양이 이보다 적으면 더하고, 여유보다 이만큼 많으면 뺀다 (프레임) */
    private static final int LOW = 6 * MS, SPARE = 15 * MS;
    /** 이보다 밀리면 통째로 버린다 (프레임) */
    static final int LATE = 130 * MS;

    /** 낼 것. {@link #take} 가 채운다 */
    final float[] out = new float[OUT];

    private int lead = LEAD, floor = Integer.MAX_VALUE, seen;
    /** 한꺼번에 밀려 온 것을 버리는 중 */
    private boolean dropping;
    private float left, right;
    private int dry, trimmed, padded, dropped;

    /**
     * 받은 묶음 하나를 다룬다.
     *
     * @param in      받은 소리 (왼쪽과 오른쪽이 번갈아)
     * @param frames  프레임 수. {@link #MAX} 까지
     * @param pending 폰에 남아 있는, 아직 나지 않은 프레임
     * @param joined  앞 묶음에 바로 이어진 소리인지. 아니면 쉬다가 새로 시작한 것이라 비어 있는 것이 당연하다
     * @return {@link #out} 에서 낼 표본의 수 (채널을 더해). 0 이면 버렸다
     */
    int take(float[] in, int frames, int pending, boolean joined) {
        if (dropping ? pending > lead + SPARE : pending > LATE) {
            dropping = true;
            dropped += frames;
            window();
            return 0;
        }
        boolean cut = dropping;
        dropping = false;
        if (pending <= 0) {
            if (joined && !cut) {
                dry++;
                lead = Math.min(LEAD_MAX, lead + LEAD_STEP);
            }
            window();
            java.util.Arrays.fill(out, 0, lead * 2, 0f);
            left = right = 0;
            return lead * 2 + put(in, 0, frames, lead);
        }
        if (cut) return put(in, 0, frames, 0);
        floor = Math.min(floor, pending);
        seen += frames;
        if (seen < WINDOW_MS * MS || frames < STEP * 2) return keep(in, frames);
        int least = floor;
        window();
        if (least > lead + SPARE) {
            trimmed++;
            // 앞 5ms 에서 그 다음 5ms 로 건너간다
            for (int i = 0; i < STEP * 2; i++) out[i] = mix(in[i], in[i + STEP * 2], i / 2);
            System.arraycopy(in, STEP * 4, out, STEP * 2, (frames - STEP * 2) * 2);
            return last((frames - STEP) * 2);
        }
        if (least < LOW) {
            padded++;
            // 5ms 를 낸 뒤 그 앞으로 돌아가 한 번 더 낸다
            System.arraycopy(in, 0, out, 0, STEP * 2);
            for (int i = 0; i < STEP * 2; i++) out[STEP * 2 + i] = mix(in[STEP * 2 + i], in[i], i / 2);
            System.arraycopy(in, STEP * 2, out, STEP * 4, (frames - STEP) * 2);
            return last((frames + STEP) * 2);
        }
        return keep(in, frames);
    }

    /** @return 지금까지 한 일 (로그와 dumpsys) */
    @Override public String toString() { return "dry=" + dry + " trimmed=" + trimmed + " padded=" + padded + " droppedMs=" + dropped / MS + " leadMs=" + lead / MS; }

    int dry() { return dry; }

    private void window() {
        floor = Integer.MAX_VALUE;
        seen = 0;
    }

    private int keep(float[] in, int frames) {
        System.arraycopy(in, 0, out, 0, frames * 2);
        return last(frames * 2);
    }

    /** 끊긴 자리: 앞서 낸 값에서 받은 소리로 5ms 에 걸쳐 옮겨 간다 */
    private int put(float[] in, int from, int frames, int at) {
        for (int i = 0; i < frames; i++) {
            float w = Math.min(1f, i / (float) STEP);
            out[(at + i) * 2] = left + (in[(from + i) * 2] - left) * w;
            out[(at + i) * 2 + 1] = right + (in[(from + i) * 2 + 1] - right) * w;
        }
        last((at + frames) * 2);
        return frames * 2;
    }

    private int last(int samples) {
        if (samples >= 2) {
            left = out[samples - 2];
            right = out[samples - 1];
        }
        return samples;
    }

    private static float mix(float a, float b, int frame) { return a + (b - a) * frame / STEP; }
}
