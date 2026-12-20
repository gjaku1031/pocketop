package io.github.gjaku1031.pocketop.gui;

import io.github.gjaku1031.pocketop.media.VolumeSync;

/**
 * 게스트 출력 음량을 되돌리는 배수: 소리가 두 번 깎이지 않게 한다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 * <p>
 * 음량의 진짜 값은 폰 미디어 음량이고 게스트 'Pocketop' 출력의 음량은 그것을 비출 뿐이다 ({@link VolumeSync}). 그런데 pulseaudio 는
 * 출력 음량만큼 소리를 줄여 파이프에 쓴다 (module-pipe-sink 는 하드웨어 음량이 없어 소프트웨어로 곱한다: 날값 v 이면 (v/{@link VolumeSync#NORM})³).
 * 그래서 {@link AudioOut} 이 받은 소리에 그 역수를 곱해 게스트에서 깎인 만큼을 되돌린다. 파이프가 float 라 되돌려도 잃는 것이 없다.
 * <p>
 * 새 음량을 아는 때와 소리에 그 음량이 실린 때가 어긋난다 (게스트 pactl 을 읽는 데 수백 ms, 파이프·pulse 의 버퍼). 그 사이에
 * 소리가 커지지 않게, 배수는 늘 최근 음량 가운데 큰 쪽으로 계산한다:
 * <ul>
 * <li>음량이 올라가면 바로 따른다 (배수가 작아진다: 아직 옛 음량의 소리면 잠깐 작게 날 뿐).</li>
 * <li>내려가면 {@link #LOWER_AFTER_MS} 뒤에 따른다 (그때까지 새 음량의 소리는 잠깐 작게 난다).</li>
 * </ul>
 * 여러 스레드에서 부른다 (Binder 스레드가 {@link #set}, 소리 스레드가 {@link #factor}).
 */
final class GuestGain {
    /** 음량이 내려간 것을 따르기까지 (ms): 파이프·pulse 의 버퍼를 지난 소리에 새 음량이 실려 있을 만큼 */
    static final long LOWER_AFTER_MS = 400;

    /** 배수를 계산하는 음량 (날값) */
    private int applied = VolumeSync.NORM;
    /** 내려갈 음량과 그때. 없으면 -1 */
    private int lower = -1;
    private long lowerAt;

    /**
     * 게스트 출력의 지금 음량을 알린다.
     *
     * @param raw 날값 (0 ~ {@link VolumeSync#NORM}, KDE 는 150% 까지)
     * @param now 지금 (ms, 늘어나기만 하는 시계)
     */
    synchronized void set(int raw, long now) {
        raw = Math.max(0, raw);
        if (raw >= applied) { applied = raw; lower = -1; return; }
        // 기다리는 내림이 있어도 다시 센다: 새로 내린 음량의 소리가 버퍼를 다 지날 때까지 (끌어내리는 동안은 잠깐 작게 난다)
        lowerAt = now + LOWER_AFTER_MS;
        lower = raw;
    }

    /**
     * 받은 소리에 곱할 배수.
     *
     * @param now 지금 (ms)
     * @return 배수 (게스트 음량이 100% 면 1, 0 이면 0: 소리가 없다)
     */
    synchronized float factor(long now) {
        if (lower >= 0 && now >= lowerAt) { applied = lower; lower = -1; }
        return undo(applied);
    }

    /**
     * pulseaudio 소프트웨어 음량의 역수.
     *
     * @param raw 날값
     * @return (NORM/raw)³, raw 가 0 이하면 0
     */
    static float undo(int raw) {
        if (raw <= 0) return 0f;
        if (raw == VolumeSync.NORM) return 1f;
        double r = (double) VolumeSync.NORM / raw;
        return (float) (r * r * r);
    }
}
