// Pocketop 이 고친 파일 (modified for Pocketop, 2026-11 ~ 2026-12). 고친 곳은 "Pocketop:" 주석, 목록은 android/moonlight/UPSTREAM.md
// 원본: Artemis (https://github.com/ClassicOldSong/moonlight-android), GPL-3.0
package com.limelight.preferences;

/**
 * Pocketop: 상류 PreferenceConfiguration(1,000줄, SharedPreferences·프로필·UI 설정)을 가져오지 않고,
 * 가져온 디코더({@code MediaCodecDecoderRenderer})와 키 변환({@code KeyboardTranslator})이 읽는 필드만 남겨 다시 쓴 것.
 * 이름·상수 값은 상류와 같다. 값은 Pocketop 쪽({@code io.github.gjaku1031.pocketop.moonlight})이 채운다.
 */
public class PreferenceConfiguration {
    public enum FormatOption {
        AUTO,
        FORCE_AV1,
        FORCE_HEVC,
        FORCE_H264,
    }

    public static final int FRAME_PACING_MIN_LATENCY = 0;
    public static final int FRAME_PACING_BALANCED = 1;
    public static final int FRAME_PACING_CAP_FPS = 2;
    public static final int FRAME_PACING_MAX_SMOOTHNESS = 3;

    public float fps = 60;
    /** Kbps */
    public int bitrate;
    public FormatOption videoFormat = FormatOption.AUTO;
    public boolean enableUltraLowLatency;
    public boolean fullRange;
    public int framePacing = FRAME_PACING_MIN_LATENCY;
    /** 켜면 디코더가 1초마다 통계 글을 PerfOverlayListener 로 준다 */
    public boolean enablePerfOverlay;
    public boolean enablePerfLogging;
    /**
     * KeyboardTranslator 가 읽는다: 켜면 키보드 배열과 무관하게 눌린 자리의 QWERTY 키로 바꿔 보낸다 (PC 는 그 값을 미국 배열 스캔코드로 넣는다).
     * 상류 기본값(DEFAULT_FORCE_QWERTY = true)대로 켠다
     */
    public boolean forceQwerty = true;

    /**
     * 해상도·fps 에 맞는 기본 비트레이트(Kbps). 상류 getDefaultBitrate(String, String) 의 계산 그대로이고,
     * 문자열 대신 숫자를 받는다 (QHD 60 이면 40,000).
     */
    public static int getDefaultBitrate(int width, int height, int fps) {
        // This logic is shamelessly stolen from Moonlight Qt:
        // https://github.com/moonlight-stream/moonlight-qt/blob/master/app/settings/streamingpreferences.cpp

        // Don't scale bitrate linearly beyond 60 FPS. It's definitely not a linear
        // bitrate increase for frame rate once we get to values that high.
        double frameRateFactor = (fps <= 60 ? fps : (Math.sqrt(fps / 60.f) * 60.f)) / 30.f;

        // TODO: Collect some empirical data to see if these defaults make sense.
        // We're just using the values that the Shield used, as we have for years.
        int[] pixelVals = {
            640 * 360,
            854 * 480,
            1280 * 720,
            1920 * 1080,
            2560 * 1440,
            3840 * 2160,
            -1,
        };
        int[] factorVals = {
            1,
            2,
            5,
            10,
            20,
            40,
            -1
        };

        // Calculate the resolution factor by linear interpolation of the resolution table
        float resolutionFactor;
        int pixels = width * height;
        for (int i = 0; ; i++) {
            if (pixels == pixelVals[i]) {
                // We can bail immediately for exact matches
                resolutionFactor = factorVals[i];
                break;
            }
            else if (pixels < pixelVals[i]) {
                if (i == 0) {
                    // Never go below the lowest resolution entry
                    resolutionFactor = factorVals[i];
                }
                else {
                    // Interpolate between the entry greater than the chosen resolution (i) and the entry less than the chosen resolution (i-1)
                    resolutionFactor = ((float)(pixels - pixelVals[i-1]) / (pixelVals[i] - pixelVals[i-1])) * (factorVals[i] - factorVals[i-1]) + factorVals[i-1];
                }
                break;
            }
            else if (pixelVals[i] == -1) {
                // Never go above the highest resolution entry
                resolutionFactor = factorVals[i-1];
                break;
            }
        }

        return (int)Math.round(resolutionFactor * frameRateFactor) * 1000;
    }
}
