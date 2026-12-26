// Pocketop 이 쓴 파일 (상류에 없음). 목록은 android/moonlight/UPSTREAM.md
package com.limelight.binding.video;

/**
 * 디코더가 1초마다 주는 통계의 수 (앞 창과 지금 창, 약 2초). 디코더의 입력 스레드가 채워 넘기므로 글도 시스템에 묻는 값(망 바이트)도 담지 않는다:
 * 그 스레드가 늦으면 그때 받은 프레임이 디코더에 늦게 들어간다 (F-33). 넘긴 뒤에는 고치지 않는다.
 */
public final class PocketopPerf {
    /** 스트림 해상도 (px) */
    public int width, height;
    /** 디코더 이름 */
    public String decoder;
    /** 장/초: 잃은 것까지 모두, 받은 것, 화면으로 보낸 것 */
    public float totalFps, receivedFps, renderedFps;
    /** 잃은 프레임 (%) */
    public float lossPct;
    /** 제어 채널의 왕복 시간과 그 편차 (ms) */
    public int rttMs, rttVarianceMs;
    /** 스트림 PC 의 처리 시간 (ms, 캡처→인코딩). PC 가 알리지 않으면 NaN */
    public float hostMinMs = Float.NaN, hostMaxMs = Float.NaN, hostAvgMs = Float.NaN;
    /** 한 장을 디코딩한 시간의 평균 (ms) */
    public float decodeMs;

    /**
     * 한 창의 수를 옮겨 담는다.
     *
     * @param width   스트림 너비 (px)
     * @param height  스트림 높이 (px)
     * @param decoder 디코더 이름
     * @param stats   잰 창
     * @param fps     그 창의 초당 장 수
     * @param rttInfo {@code MoonBridge.getEstimatedRttInfo} 의 값 (위 32비트 왕복, 아래 32비트 편차)
     * @return 새로 만든 값
     */
    static PocketopPerf of(int width, int height, String decoder, VideoStats stats, VideoStatsFps fps, long rttInfo) {
        PocketopPerf p = new PocketopPerf();
        p.width = width;
        p.height = height;
        p.decoder = decoder;
        p.totalFps = fps.totalFps;
        p.receivedFps = fps.receivedFps;
        p.renderedFps = fps.renderedFps;
        p.lossPct = stats.totalFrames > 0 ? (float) stats.framesLost / stats.totalFrames * 100 : 0f;
        p.rttMs = (int) (rttInfo >> 32);
        p.rttVarianceMs = (int) rttInfo;
        if (stats.framesWithHostProcessingLatency > 0) {   // PC 는 0.1ms 단위로 알린다
            p.hostMinMs = (float) stats.minHostProcessingLatency / 10;
            p.hostMaxMs = (float) stats.maxHostProcessingLatency / 10;
            p.hostAvgMs = (float) stats.totalHostProcessingLatency / 10 / stats.framesWithHostProcessingLatency;
        }
        p.decodeMs = (float) stats.decoderTimeMs / stats.totalFramesReceived;
        return p;
    }
}
