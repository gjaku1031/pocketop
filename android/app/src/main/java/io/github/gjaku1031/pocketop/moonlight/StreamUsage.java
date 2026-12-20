package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 폰 사용량 패널에 보일 문라이트 스트림의 지금 수. 모두 Pocketop 이 이미 쓰는 통계에서 온다:
 * 디코더의 1초 성능 줄(상류 MediaCodecDecoderRenderer 가 만들고 PocketopMoonlight 의 stats 줄이 적는 것),
 * 프레임 흐름({@link FrameTrace}). 모르는 값은 NaN. 끊김 누계(자체 페이서)는 앞 판에서 모니터 줄과 함께 뺐다.
 *
 * @param fps       화면으로 보낸 장/초 (최근 1~2초, 성능 줄의 '그림')
 * @param lossPct   잃은 프레임 % (같은 창)
 * @param rttMs     제어 채널 왕복 시간
 * @param hostMs    스트림 PC 의 처리 시간 평균 (캡처→인코딩, Apollo 만 알린다)
 * @param phoneMs   받음→표시 평균 (폰 안: 프레임 모으기·디코드·박자 기다림·SurfaceFlinger, {@link FrameTrace#recentPhoneMs})
 */
public record StreamUsage(float fps, float lossPct, float rttMs, float hostMs, float phoneMs) {
    /**
     * 어림 지연 (ms): PC 처리 + 망(왕복의 절반) + 폰 안. tools/debug/moon-latency.py 의 구간 나눔과 같다.
     * 망이나 폰 안을 모르면 NaN. PC 처리를 모르면(Sunshine) 0 으로 친다
     *
     * @return 어림 지연 (ms), 또는 NaN
     */
    public float latencyMs() {
        if (Float.isNaN(rttMs) || Float.isNaN(phoneMs)) return Float.NaN;
        return (Float.isNaN(hostMs) ? 0 : hostMs) + rttMs / 2 + phoneMs;
    }

    /** 디코더 성능 줄에서 읽은 수 (못 읽은 것은 NaN) */
    record Perf(float fps, float lossPct, float rttMs, float hostMs) { }

    @NotShown("성능 줄을 읽는 값")
    private static final Pattern RENDERED = Pattern.compile("그림=([\\d.]+)"), LOSS = Pattern.compile("손실=([\\d.]+)%"),
            RTT = Pattern.compile("rtt=(\\d+)ms"), HOST = Pattern.compile("PC처리=[\\d.]+/[\\d.]+/([\\d.]+)ms");

    /**
     * 디코더의 1초 성능 줄 (MediaCodecDecoderRenderer 의 Pocketop 줄: {@code 2560x1440 60.0fps 디코더=… 받음=60.0 그림=60.0 손실=0.00% …
     * rtt=3ms(편차 1) PC처리=2.1/4.0/2.8ms 디코드=2.10ms}) → 수. 빈 줄이면 모두 NaN
     */
    static Perf perf(String line) {
        return new Perf(num(RENDERED, line), num(LOSS, line), num(RTT, line), num(HOST, line));
    }

    private static float num(Pattern p, String line) {
        if (line == null) return Float.NaN;
        Matcher m = p.matcher(line);
        if (!m.find()) return Float.NaN;
        try {
            return Float.parseFloat(m.group(1));
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }
}
