package io.github.gjaku1031.pocketop.moonlight;

/**
 * 밀린 소리 줄이기: 망이 멈췄다 몰려온 소리와, 폰의 소리 시계가 스트림 PC 보다 느려 쌓이는 소리를 한 묶음(5ms)씩 티 안 나게 뺀다.
 * <p>
 * 들어오는 빠르기와 나가는 빠르기가 같아서, 한 번 밀린 양은 상류가 버리는 문턱({@value #LIMIT_MS}ms) 바로 아래에서 줄지 않는다.
 * 그대로 두면 소리가 화면보다 늦고, 시계가 조금만 달라도 묶음이 하나씩 버려져 "딱" 소리가 난다.
 * <p>
 * 밀린 양은 흔들리는 망에서 출력이 비는 것을 막아 주기도 한다. 그래서 쓰이지 않은 만큼만 뺀다.
 * <ul>
 * <li>{@value #SLOT_MS}ms 칸마다 가장 적게 밀린 양을 적고, {@value #SLOTS}칸(1분) 내내 {@link #marginMs() 여유}보다 한 묶음 넘게 남아
 *     있었을 때만 한 묶음 뺀다. 상류 Nightjar 는 2초만 보는데, 그러면 몇 초에 한 번 늦는 망에서 출력이 비는 일이 스무 배 넘게 는다.
 * <li>출력이 비면 여유를 한 묶음 늘리고, {@value #CLEAN_MS}ms 동안 비지 않으면 한 묶음 줄인다. 줄인 뒤에 다시 비면 그 아래로는
 *     줄이지 않는다. 여유는 소리를 일부러 늦추지 않는다: 이미 밀린 것 가운데 남겨 둘 양이다. 그래서 지연은 이것이 없을 때보다 늘지 않는다.
 * <li>멈춤에서 온 빔(그 무렵에 문턱을 넘겨 버린 것이 있다)은 여유로 막을 수 없어 세지 않는다 (사용자 12-06: 멈춤을 가리는 지연 큰 받이는 만들지 않는다).
 * <li>밀린 양이 저절로 줄고 있으면(폰의 시계가 빠르다) 빼지 않는다.
 * </ul>
 * 공짜는 아니다: 몇 분에 한 번만 크게 늦는 망에서는 여유를 배울 때까지 출력이 몇 번 더 비고, 다시 크게 멈추면 줄여 둔 만큼(15ms 안팎) 더 오래 빈다.
 * <p>
 * 뺀 자리와 밀려서 버린 자리는 앞뒤를 겹쳐 잇는다 ({@link #take}).
 * <p>
 * 다듬기의 본은 Nightjar 의 커밋 {@code 2e5434b1a} ({@code AudioBufferPolicy.DriftTrim} 과 {@code crossfade})이다
 * (android/moonlight/UPSTREAM.md). 견준 표는 {@code AudioBacklogTest}.
 * <p>
 * 소리 스레드 하나만 부른다 ({@link #marginMs} 는 아무 데서나). 만든 뒤로는 할당하지 않고 잠그지 않는다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class AudioBacklog {
    /** 상류 {@code AndroidAudioRenderer.playDecodedAudio} 가 묶음을 버리는 문턱 (ms). 상류의 40 과 같아야 한다 */
    static final int LIMIT_MS = 40;
    /** 밀린 양의 바닥을 재는 칸의 길이 (ms) */
    static final int SLOT_MS = 2_000;
    /** 바닥을 보는 칸 수. 이만큼 다 차기 전에는 빼지 않는다 */
    static final int SLOTS = 30;
    /** 처음 여유와 가장 큰 여유 (ms). 가장 큰 여유 + 두 묶음이 버리는 문턱이라, 그 문턱에 닿기 전에 뺀다 */
    static final int MARGIN_MS = 10, MARGIN_MAX_MS = 30;
    /** 이만큼 비지 않으면 여유를 한 묶음 줄인다 (ms) */
    static final int CLEAN_MS = 20 * 60_000;
    /** 밀린 양이 줄고 있는지 볼 때 1분의 앞과 뒤에서 견주는 칸 수 */
    private static final int ENDS = 5;
    /** 빔은 1초마다 읽은 수로 안다. 이만큼 앞의 버림까지 같은 멈춤으로 보고, 이만큼 뒤에 가른다 (ms) */
    private static final int BEFORE_DRY_MS = 2_000, AFTER_DRY_MS = 1_000;
    private static final int EMPTY = Integer.MAX_VALUE;

    /** 묶음 하나를 어떻게 할지 */
    enum Fate {
        /** 소리로 낸다 */
        PLAY,
        /** 밀린 소리를 줄이려고 뺀다 */
        TRIM,
        /** 문턱을 넘게 밀렸다: 상류가 버린다 */
        LATE
    }

    private final int packetMs, channels;

    /** 칸마다 가장 적게 밀린 양 (돌려 쓰는 줄). 한 묶음을 빼면 지난 칸도 그만큼 내려, 지금의 양으로 고쳐 둔다 */
    private final int[] lows = new int[SLOTS];
    private int filled, next;
    private int slotLow = EMPTY, slotMs;
    /** 받은 소리의 길이로 센 시각 (ms) */
    private long now;

    private volatile int margin = MARGIN_MS;
    private int marginFloor = MARGIN_MS;
    private boolean shrunk;
    private int underruns = -1;
    private long cleanSince, dryAt, lateAt = -BEFORE_DRY_MS - 1;
    private boolean dry;

    /** 내지 않은 첫 묶음: 마지막으로 낸 소리에 이어지는 것이라, 다음에 낼 묶음의 앞을 여기서부터 겹친다 */
    private final short[] skipped;
    private boolean joining;

    /**
     * @param sampleRate      1초의 샘플 수
     * @param samplesPerFrame 묶음 하나의 샘플 수 (채널마다)
     * @param channels        채널 수
     */
    AudioBacklog(int sampleRate, int samplesPerFrame, int channels) {
        this.packetMs = Math.max(1, samplesPerFrame * 1000 / sampleRate);
        this.channels = channels;
        this.skipped = new short[samplesPerFrame * channels];
    }

    /** 밀린 소리 가운데 줄이지 않고 남겨 두는 양 (ms) */
    int marginMs() { return margin; }

    /**
     * 받은 묶음 하나를 낼지 정한다. 앞의 묶음을 내지 않았으면 낼 묶음의 앞을 그 묶음에서부터 서서히 바꿔(그 자리에서 고친다)
     * 파형이 끊기지 않게 한다.
     *
     * @param pcm       받은 소리 (채널이 번갈아 든 16비트)
     * @param pendingMs 이 묶음 뒤로 밀린 소리의 길이
     * @param underruns 지금까지 출력이 빈 수. 모르면 음수
     * @return {@link Fate#PLAY} 일 때만 낸다
     */
    Fate take(short[] pcm, int pendingMs, int underruns) {
        Fate fate = decide(pendingMs, underruns);
        if (fate == Fate.PLAY) {
            if (joining) fadeFrom(skipped, pcm, channels);
            joining = false;
        } else if (!joining) {
            System.arraycopy(pcm, 0, skipped, 0, Math.min(pcm.length, skipped.length));
            joining = true;
        }
        return fate;
    }

    private Fate decide(int pendingMs, int underruns) {
        now += packetMs;
        noteUnderruns(underruns);
        if (pendingMs >= LIMIT_MS) {
            lateAt = now;
            lower();   // 버리는 것도 밀린 양을 한 묶음 줄인다. 멈춤 앞의 칸은 이것으로 쓸모없이 낮아지지만 1분 뒤면 다 밀려난다
            return Fate.LATE;
        }
        slotLow = Math.min(slotLow, pendingMs);
        slotMs += packetMs;
        if (slotMs < SLOT_MS) return Fate.PLAY;
        lows[next] = slotLow;
        next = (next + 1) % SLOTS;
        if (filled < SLOTS) filled++;
        slotLow = EMPTY;
        slotMs = 0;
        settleMargin();
        if (!spare()) return Fate.PLAY;
        lower();
        return Fate.TRIM;
    }

    /** 1분 내내 여유보다 한 묶음 넘게 남아 있었고, 저절로 줄고 있지 않은지 */
    private boolean spare() {
        if (filled < SLOTS) return false;
        return low(0, SLOTS) >= margin + packetMs && low(0, ENDS) <= low(SLOTS - ENDS, SLOTS);
    }

    /** 가장 오래된 칸을 0 으로 셌을 때 from 부터 to 앞까지의 칸에서 가장 적은 양 (줄이 다 찼을 때만) */
    private int low(int from, int to) {
        int low = EMPTY;
        for (int i = from; i < to; i++) low = Math.min(low, lows[(next + i) % SLOTS]);
        return low;
    }

    private void lower() {
        // 아직 안 찬 자리는 채울 때 덮어쓴다
        for (int i = 0; i < SLOTS; i++) lows[i] -= packetMs;
        if (slotLow != EMPTY) slotLow -= packetMs;
    }

    private void noteUnderruns(int count) {
        if (count < 0 || count == underruns) return;
        boolean first = underruns < 0;   // 처음 읽은 수는 소리가 오기 전에 빈 것이다
        underruns = count;
        if (first) return;
        cleanSince = now;
        if (dry) return;
        dry = true;
        dryAt = now;
    }

    /** 칸이 찰 때마다: 출력이 비었으면 여유를 늘리고, 오래 비지 않았으면 줄인다 */
    private void settleMargin() {
        if (dry && now - dryAt >= AFTER_DRY_MS) {
            dry = false;
            if (lateAt < dryAt - BEFORE_DRY_MS) {
                margin = Math.min(MARGIN_MAX_MS, margin + packetMs);
                if (shrunk) marginFloor = margin;
                shrunk = false;
            }
        } else if (now - cleanSince >= CLEAN_MS && margin > marginFloor) {
            margin = Math.max(marginFloor, margin - packetMs);
            cleanSince = now;
            shrunk = true;
        }
    }

    /**
     * pcm 의 앞을 from 의 소리로 시작해 pcm 의 소리로 서서히 바꾼다. 첫 샘플은 from 그대로, 마지막 샘플은 거의 pcm 이다.
     *
     * @param from     앞서 낸 소리에 이어지는 묶음
     * @param pcm      고칠 묶음
     * @param channels 채널 수
     */
    static void fadeFrom(short[] from, short[] pcm, int channels) {
        int frames = Math.min(from.length, pcm.length) / channels;
        for (int f = 0, i = 0; f < frames; f++) {
            for (int c = 0; c < channels; c++, i++) pcm[i] = (short) ((from[i] * (frames - f) + pcm[i] * f) / frames);
        }
    }
}
