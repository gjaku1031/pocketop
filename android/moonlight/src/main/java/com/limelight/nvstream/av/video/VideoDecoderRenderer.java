// Pocketop 이 고친 파일 (modified for Pocketop, 2026-11 ~ 2026-12). 고친 곳은 "Deck:" 주석, 목록은 android/moonlight/UPSTREAM.md
// 원본: Artemis (https://github.com/ClassicOldSong/moonlight-android), GPL-3.0
package com.limelight.nvstream.av.video;

public abstract class VideoDecoderRenderer {
    public abstract int setup(int format, int width, int height, int redrawRate);

    public abstract void start();

    public abstract void stop();

    // This is called once for each frame-start NALU. This means it will be called several times
    // for an IDR frame which contains several parameter sets and the I-frame data.
    // Deck: 시각 인자를 µs 로 (#363, common-c 가 µs 로 준다. 본가 moonlight-android 0dc4c4fe 와 같은 줄)
    public abstract int submitDecodeUnit(byte[] decodeUnitData, int decodeUnitLength, int decodeUnitType,
                                         int frameNumber, int frameType, char frameHostProcessingLatency,
                                         long receiveTimeUs, long enqueueTimeUs);
    
    public abstract void cleanup();

    public abstract int getCapabilities();

    public abstract void setHdrMode(boolean enabled, byte[] hdrMetadata);
}
