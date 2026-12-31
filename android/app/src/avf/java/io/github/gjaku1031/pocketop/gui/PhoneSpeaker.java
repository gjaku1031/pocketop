package io.github.gjaku1031.pocketop.gui;

import android.content.Context;

import io.github.gjaku1031.pocketop.media.VolumeSync;

/** 폰의 스피커({@link AudioOut})에 내는 {@link DesktopSound.Speaker}. 소리가 처음 올 때 연다: 소리를 쓰지 않으면 폰의 소리 장치도 건드리지 않는다 */
final class PhoneSpeaker extends AudioOut implements DesktopSound.Speaker {
    /** 폰에 쌓을 수 있는 양 (ms): {@link SoundPace} 가 이보다 앞에서 버리므로 쓰다가 기다리지 않는다 */
    private static final int ROOM_MS = SoundPace.LATE / 48 + 60;
    /** 이만큼 쌓이면 내기 시작한다 (ms): 앞세우는 무음보다 짧아야 바로 난다 */
    private static final int START_MS = 10;

    private boolean opened;

    /**
     * 아직 열지 않는다.
     *
     * @param c 아무 Context
     */
    PhoneSpeaker(Context c) { super(c, AUTO); }

    @Override public void play(float[] samples, int n) {
        if (!opened) open(ROOM_MS, START_MS);
        opened = true;
        write(samples, n);
    }

    @Override public int pending() { return opened ? pendingFrames() : 0; }

    /** 앞의 음량으로 되돌리면 새 출력(100%)의 소리가 커진다. 메인이 새로 읽어 다시 알린다 */
    @Override public void fresh() { guestVolume(VolumeSync.NORM); }
}
