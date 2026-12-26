package io.github.gjaku1031.pocketop.moonlight;

import com.limelight.binding.video.PocketopPerf;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.Locale;

/**
 * 디코더의 1초 통계 한 번 ({@link PocketopPerf})과 그 1초에 앱이 주고받은 바이트. 통계 스레드가 만든다: 디코더의 입력 스레드는 수만 넘긴다 (F-33).
 *
 * @param now      디코더가 준 수
 * @param netBytes 지난 통계 뒤로 앱이 주고받은 바이트. 처음이거나 폰이 알려 주지 않으면 {@link #UNKNOWN}
 */
record StreamPerf(PocketopPerf now, long netBytes) {
    static final long UNKNOWN = -1;

    /** 로그의 stats 줄과 디버그 답에 쓰는 한 줄. 이 꼴을 로그를 읽는 사람과 도구가 안다 */
    @NotShown("로그와 디버그 답")
    String text() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "%dx%d %.1ffps 디코더=%s 받음=%.1f 그림=%.1f 손실=%.2f%%",
                now.width, now.height, now.totalFps, now.decoder, now.receivedFps, now.renderedFps, now.lossPct));
        if (netBytes != UNKNOWN) sb.append(String.format(Locale.US, " 망=%.2fM/s", netBytes / 1024f / 1024f));
        sb.append(String.format(Locale.US, " rtt=%dms(편차 %d)", now.rttMs, now.rttVarianceMs));
        if (!Float.isNaN(now.hostAvgMs)) sb.append(String.format(Locale.US, " PC처리=%.1f/%.1f/%.1fms", now.hostMinMs, now.hostMaxMs, now.hostAvgMs));
        return sb.append(String.format(Locale.US, " 디코드=%.2fms", now.decodeMs)).toString();
    }

    /**
     * 폰 사용량 패널의 수. 로그 줄에 적는 자리까지만 준다: 패널과 로그가 다른 수를 보이지 않게
     *
     * @param phoneMs 폰 안 지연 (ms), 모르면 NaN
     * @return 패널에 보일 수
     */
    StreamUsage usage(float phoneMs) {
        return new StreamUsage(round(now.renderedFps, 10), round(now.lossPct, 100), now.rttMs, round(now.hostAvgMs, 10), phoneMs);
    }

    private static float round(float v, int unit) { return Float.isNaN(v) ? v : (float) Math.round(v * unit) / unit; }
}
