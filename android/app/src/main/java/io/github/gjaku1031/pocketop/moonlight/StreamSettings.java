package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.pacesetter.ActualRefresh;
import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 스트림 한 번의 화질 설정. 해상도는 저장값이 없으면 모니터에서, 나머지는 저장된 값({@link MoonlightStream.Store})에서 온다.
 * 폰 화면의 문라이트 페이지({@code MoonlightPage})와 디버그 인텐트 {@code debug moon set <키> <값>} 가 같은 키로 바꾼다.
 */
public final class StreamSettings {
    /** 저장 키 ({@code debug moon set <키> <값>} 의 키와 같다) */
    public static final String KEY_FPS = "fps", KEY_BITRATE = "bitrate", KEY_CODEC = "codec", KEY_ULL = "ull", KEY_APP = "app",
            KEY_PACING = "pacing", KEY_MARGIN = "margin", KEY_SLACK = "slack",
            /** 해상도 "가로x세로". 없으면 모니터 해상도. Apollo 는 이 크기로 가상 디스플레이를 만들고, 다른 서버는 PC 화면을 이 크기로 줄인다 */
            KEY_RES = "res";

    /** 모니터를 모를 때의 크기: QHD */
    public static final int DEFAULT_WIDTH = 2560, DEFAULT_HEIGHT = 1440;
    /**
     * 모니터의 주사율을 모를 때 (전에는 모니터가 폰에서 늘 60Hz 로 붙었다, F-01). 그 모니터의 실제 주사율을 알면 그것으로
     * 받는다 ({@link #from}, {@link ActualRefresh})
     */
    public static final int DEFAULT_FPS = 60;
    /** Apollo 가 처음부터 갖는 앱. 가상 디스플레이는 앱과 무관하게 launch 의 virtualDisplay=1 로 켠다 */
    public static final String DEFAULT_APP = "Desktop";
    /**
     * 자체 페이서의 여유의 기본 (us). 11-29 실기(testufo 30초)에서 3·2·1ms 모두 버린 프레임 0, 두 박자 4~6 으로 같았고
     * 넣음→표시는 1ms 가 가장 짧았다 (≈43ms). 0 은 재 보지 않았다
     */
    public static final int DEFAULT_MARGIN_US = 1000;
    /**
     * 자체 페이서의 늦음 받이의 기본 (us). 값은 지연이다: 받이 1ms 에 넣음→표시 1ms.
     * 초저지연 디코더(기본 켬, F-32)의 12-01 실기 기록 아홉 회차를 페이서에 흘리면 (60초의 끊김 + 버림 평균 · 2 를 넘는 회차 ·
     * 넣음→모니터 표시): 10ms 는 0.9 · 10% · 43ms, 12ms 는 0.65 · 6% · 44.5ms, 14ms 는 0.45 · 2% · 45.7ms, 16ms 는 0.4 · 0% · 46.5ms,
     * 22ms 는 0.3 · 0% · 48.7ms (F-33). 초저지연을 끄면 디코더가 내놓는 때가 두 배로 흔들려 같은 끊김에 22~26ms 가 든다
     */
    public static final int DEFAULT_SLACK_US = 16_000;
    /**
     * 모니터에서 잰 주사율보다 이만큼(mHz) 느리게 스트림을 요청한다 (실측에서 정한 값). 똑같이 요청해도 PC 와 폰의 시계가
     * ±15ppm 쯤 달라 어느 쪽이 빠를지는 연결마다 다르다. 스트림이 빠른 쪽이면 늦음 받이가 한도까지 자라 거기 머물고(지연이 한 박자
     * 가까이 길다) 그때마다 한 장을 버린다. 느린 쪽이면 받이가 "늦게 나오는 프레임을 겨우 받는" 깊이까지 줄었다가 한 박자 밀리기를
     * 되풀이해, 지연이 그 망·디코더에서 가장 짧은 자리에 머문다. 3mHz 는 50ppm: 5분에 박자 하나가 빈다
     */
    public static final int MONITOR_FPS_UNDER_MILLIHZ = 3;

    /** 영상 코덱 설정. AUTO 는 정하지 않은 것이다 (저장값이 비었거나 모르는 값). */
    public enum Codec { AUTO, H264, HEVC, AV1 }

    /**
     * 디코더가 내놓은 프레임을 화면으로 보내는 때. 기본은 자체 페이서다 (ADR-0016 의 2026-11-29 고침).
     * SurfaceFlinger 는 기준 화면의 박자(Pocketop 이 모니터로 건다, ADR-0025)에만 버퍼를 집어, 한 박자에 두 장이 가면 앞의 것이
     * 버려지고 다음 박자가 빈다 (F-22)
     */
    @NotShown("로그에만 나가는 글")
    public enum Pacing {
        /**
         * 최저 지연: 나오는 대로 바로 보낸다. 넣음→표시가 25ms 쯤 짧지만 프레임이 박자 경계를 넘나들 때마다 끊긴다.
         * 견줘 보려고 남겨 둔 값이다 ({@code debug moon set pacing latency})
         */
        LATENCY("최저 지연"),
        /**
         * 균형: 박자(Choreographer)마다 한 장씩 보낸다. 두 장까지 줄을 세운다 (상류의 균형).
         * 견줘 보려고 남겨 둔 값이다 ({@code debug moon set pacing balanced})
         */
        BALANCED("균형"),
        /**
         * 자체 페이서 (기본, {@link FramePacer}): 나오는 대로 보내되 프레임마다 다른 박자의 표시 시각표를 단다.
         * 이어진 프레임을 이어진 박자에 놓고, 늦게 나온 프레임은 늦음 받이({@link #pacingSlackUs})가 받는다
         */
        POCKETOP("자체 페이서");

        final String label;

        Pacing(String label) { this.label = label; }
    }

    /** fps 는 반올림한 값 (디코더·비트레이트 계산용). PC 에 요청하는 값은 {@link #refreshMilliHz} */
    public final int width, height, fps;
    /**
     * PC 에 요청하는 스트림 주사율 (mHz). 소수면 가상 디스플레이와 캡처가 그 주사율로 돈다 (Apollo 는 1000 이상을 mHz 로 읽는다).
     * 모니터의 실제 주사율(QHD 60 = 59.951Hz)에 맞춰 받는다: 스트림이 60.000fps 면 모니터가 20초에 한 장을 못 받아
     * 자체 페이서가 그만큼 버린다. 정해지는 순서는 {@link #from}
     */
    public final int refreshMilliHz;
    /**
     * refreshMilliHz 가 그 모니터에서 잰 주사율에서 온 것이다 (잰 값보다 {@link #MONITOR_FPS_UNDER_MILLIHZ}mHz 느리다).
     * {@code set fps} 로 정했거나 잰 값이 없어 기본(모니터의 이름 주사율, 모르면 60)이면 false
     */
    public final boolean fpsFromMonitor;
    /**
     * 모니터가 실제로 도는 주사율 (Hz, {@link ActualRefresh#hz}): 디코더가 화면 박자로 쓰고 PC 에 클라이언트 주사율로
     * 알린다. {@code Display} 가 말하는 값(60.000004)이 아니다 (F-39). 모르면 0
     */
    public final float monitorHz;
    /** Kbps. 0 이면 해상도·fps 로 정한다 (상류 기본값 계산, QHD 60 = 40,000) */
    public final int bitrateKbps;
    public final Codec codec;
    /**
     * 상류의 "초저지연" 설정. 꺼져 있으면 FEATURE_LowLatency 를 가진 디코더(S24U 포함)에는 표준 키 low-latency 만 가고,
     * 켜면 operating-rate 최대와 퀄컴 제조사 키(vendor.qti-ext-dec-picture-order.enable 등)도 함께 요청한다.
     * 기본은 켬 ({@code set ull off} 로 끈다): 표준 키만으로는 S24U 의 디코더가 QHD 60 한 장에 ≈9ms 를 쓰고, 켜면 ≈2ms 다 (F-32)
     */
    public final boolean ultraLowLatency;
    /** PC(Apollo)에서 띄울 앱 이름 */
    public final String app;
    public final Pacing pacing;
    /**
     * 자체 페이서의 닿는 여유 (us, {@code set margin <ms>}): SurfaceFlinger 가 버퍼를 집는 시각보다 이만큼은 앞서 보내야 그 박자에
     * 닿는다고 본다. 다른 페이싱에서는 쓰지 않는다.
     * 설정은 16ms 까지 받고, 실제로 쓰는 값은 한 박자를 넘지 않는다 ({@link FramePacer}: 박자가 120Hz 면 8.3ms)
     */
    public final int pacingMarginUs;
    /**
     * 자체 페이서의 늦음 받이 (us, {@code set slack <ms>}): 제때 온 프레임을 집는 시각보다 이만큼은 미리 와 있게 놓는다.
     * 그만큼 늦게 나온 프레임은 제 박자에 닿는다. 크면 끊김이 줄고 그만큼 지연이 는다 ({@link #DEFAULT_SLACK_US})
     */
    public final int pacingSlackUs;
    /** {@link #pacingSlackUs} 를 {@code set slack} 으로 정했다. 아니면 기본값(60Hz 의 것)이라 박자 길이에 비례해 쓴다 */
    public final boolean pacingSlackChosen;

    private StreamSettings(int width, int height, int refreshMilliHz, boolean fpsFromMonitor, float monitorHz, int bitrateKbps, Codec codec,
                           boolean ultraLowLatency, String app, Pacing pacing, int pacingMarginUs,
                           int pacingSlackUs, boolean pacingSlackChosen) {
        this.width = width;
        this.height = height;
        this.refreshMilliHz = refreshMilliHz;
        this.fpsFromMonitor = fpsFromMonitor;
        this.monitorHz = monitorHz;
        this.fps = Math.round(refreshMilliHz / 1000f);
        this.bitrateKbps = bitrateKbps;
        this.codec = codec;
        this.ultraLowLatency = ultraLowLatency;
        this.app = app;
        this.pacing = pacing;
        this.pacingMarginUs = pacingMarginUs;
        this.pacingSlackUs = pacingSlackUs;
        this.pacingSlackChosen = pacingSlackChosen;
    }

    /** 저장된 값에 모니터 크기를 합친다 (어느 모니터인지 모를 때). 크기를 모르면(0) QHD */
    static StreamSettings from(MoonlightStream.Store store, int monitorWidth, int monitorHeight) {
        return from(store, monitorWidth, monitorHeight, null, 0);
    }

    /**
     * 저장된 값에 모니터 크기를 합친다. 크기를 모르면(0) QHD.
     * 스트림 주사율: {@code set fps} 로 정한 값 → 그 모니터(monitorId, 모르면 null)에서 잰 주사율({@link #monitorFpsKey})보다
     * {@link #MONITOR_FPS_UNDER_MILLIHZ}mHz 느리게 → 모니터가 도는 주사율(monitorHz, 모르면 0)의 반올림 → 60.
     * 셋째는 박자가 이름 주사율 그대로(120.000)라 적어 두지 않은 때다 ({@link #monitorFps}): 그래도 120Hz 모니터에 60 을 요청하지 않게
     */
    static StreamSettings from(MoonlightStream.Store store, int monitorWidth, int monitorHeight, String monitorId, double monitorHz) {
        boolean known = monitorWidth > 0 && monitorHeight > 0;
        String app = store.setting(KEY_APP);
        int[] res = resOf(store.setting(KEY_RES));
        int chosen = milliHzOr(store.setting(KEY_FPS), 0);
        int measured = chosen == 0 && monitorId != null ? milliHzOr(store.setting(monitorFpsKey(monitorId)), 0) : 0;
        int nominal = monitorHz >= 10 ? (int) Math.round(monitorHz) * 1000 : DEFAULT_FPS * 1000;
        String margin = store.setting(KEY_MARGIN), slack = store.setting(KEY_SLACK);
        int marginUs = msToUsOr(margin, -1, 16), slackUs = msToUsOr(slack, -1, 60);
        return new StreamSettings(
                res != null ? res[0] : known ? monitorWidth : DEFAULT_WIDTH,
                res != null ? res[1] : known ? monitorHeight : DEFAULT_HEIGHT,
                chosen != 0 ? chosen : measured != 0 ? measured - MONITOR_FPS_UNDER_MILLIHZ : nominal,
                measured != 0,
                (float) Math.max(0, monitorHz),
                intOr(store.setting(KEY_BITRATE), 0, 0, 500_000),
                codecOf(store.setting(KEY_CODEC)),
                !"off".equals(store.setting(KEY_ULL)),
                app == null || app.isEmpty() ? DEFAULT_APP : app,
                pacingOf(store.setting(KEY_PACING)),
                marginUs >= 0 ? marginUs : DEFAULT_MARGIN_US,
                slackUs >= 0 ? slackUs : DEFAULT_SLACK_US, slackUs >= 0);
    }

    /**
     * 모니터에서 잰 주사율을 두는 저장 키. monitorId 는 모니터와 모드를 가르는 글이다 (운영: EDID 의 제조사·제품·이름과 해상도,
     * {@code MonitorPresentation}). {@code set} 명령의 키가 아니다: 사람이 정하는 값은 {@link #KEY_FPS} 다
     */
    static String monitorFpsKey(String monitorId) { return "monitor-fps:" + monitorId; }

    /**
     * 새로 잰 주사율을 저장해야 하나: 저장된 것이 없거나 3mHz(50ppm, 5분에 한 장) 넘게 다를 때.
     * 잴 때마다 끝자리가 1mHz 쯤 오간다 (59.9506Hz 는 59.950 과 59.951 의 경계다): 그 차이로 덮어쓰지 않는다.
     * 덮어쓰면 PC 세션에 이어 붙을 때마다 요청한 주사율이 세션의 것과 1mHz 달라진다
     */
    static boolean monitorFpsChanged(String stored, String measured) {
        int was = milliHzOr(stored, 0), now = milliHzOr(measured, 0);
        return now != 0 && (was == 0 || Math.abs(was - now) > 3);
    }

    /**
     * 키에 맞는 값인지 (set 명령이 저장하기 전에 본다). 빈 값은 "기본으로 되돌림" 이라 늘 맞다
     *
     * @param key   설정 키
     * @param value 저장할 값
     * @return 맞으면 참
     */
    public static boolean valid(String key, String value) {
        if (value.isEmpty()) return isKey(key);
        switch (key) {
            case KEY_FPS: return milliHzOr(value, -1) > 0;
            case KEY_BITRATE: return intOr(value, -1, 0, 500_000) >= 0;
            case KEY_CODEC: return value.equals("auto") || value.equals("h264") || value.equals("hevc") || value.equals("av1");
            case KEY_ULL: return value.equals("on") || value.equals("off");
            case KEY_APP: return true;
            case KEY_PACING: return value.equals("latency") || value.equals("balanced") || value.equals("pocketop");
            case KEY_MARGIN: return msToUsOr(value, -1, 16) >= 0;
            case KEY_SLACK: return msToUsOr(value, -1, 60) >= 0;
            case KEY_RES: return resOf(value) != null;
            default: return false;
        }
    }

    private static boolean isKey(String key) {
        return key.equals(KEY_FPS) || key.equals(KEY_BITRATE) || key.equals(KEY_CODEC) || key.equals(KEY_ULL) || key.equals(KEY_APP)
                || key.equals(KEY_PACING) || key.equals(KEY_MARGIN) || key.equals(KEY_SLACK) || key.equals(KEY_RES);
    }

    /** "1920x1080" 을 {가로, 세로} 로. 짝수·가로 320~7680·세로 240~4320 이 아니면 null (디코더·캡처가 홀수 크기를 싫어한다) */
    static int[] resOf(String s) {
        if (s == null || !s.trim().matches("\\d{3,4}x\\d{3,4}")) return null;
        String[] p = s.trim().split("x");
        int w = Integer.parseInt(p[0]), h = Integer.parseInt(p[1]);
        if (w < 320 || w > 7680 || h < 240 || h > 4320 || w % 2 != 0 || h % 2 != 0) return null;
        return new int[]{w, h};
    }

    private static Codec codecOf(String s) {
        if ("h264".equals(s)) return Codec.H264;
        if ("hevc".equals(s)) return Codec.HEVC;
        if ("av1".equals(s)) return Codec.AV1;
        return Codec.AUTO;
    }

    private static Pacing pacingOf(String s) {
        if ("latency".equals(s)) return Pacing.LATENCY;
        if ("balanced".equals(s)) return Pacing.BALANCED;
        return Pacing.POCKETOP;
    }

    /**
     * ms 글("3", "1.5")을 us 로. 숫자가 아니거나 0~maxMs 밖이면 fallback. 닿는 여유의 16ms 는 받는 글의 범위일 뿐이고,
     * 실제 상한은 그때의 박자 길이다 ({@link FramePacer} 가 자른다)
     */
    private static int msToUsOr(String s, int fallback, int maxMs) {
        if (s == null || !s.trim().matches("\\d{1,2}(\\.\\d{1,3})?")) return fallback;
        double v = Double.parseDouble(s.trim());
        return v <= maxMs ? (int) Math.round(v * 1000) : fallback;
    }

    /** 숫자가 아니거나 범위 밖이면 fallback */
    private static int intOr(String s, int fallback, int min, int max) {
        if (s == null) return fallback;
        try {
            int v = Integer.parseInt(s.trim());
            return v >= min && v <= max ? v : fallback;
        } catch (NumberFormatException e) { return fallback; }
    }

    /** fps 글("60", "59.951")을 mHz 로. 숫자가 아니거나 10~240 밖이면 fallback */
    static int milliHzOr(String s, int fallback) {
        if (s == null || !s.trim().matches("\\d{1,3}(\\.\\d{1,3})?")) return fallback;
        try {
            double v = Double.parseDouble(s.trim());
            return v >= 10 && v <= 240 ? (int) Math.round(v * 1000) : fallback;
        } catch (NumberFormatException e) { return fallback; }
    }

    /**
     * PC 에 알리는 클라이언트 주사율 (Hz × 100, {@code setClientRefreshRateX100}): 모니터가 도는 주사율의 정수 Hz 반올림.
     * 잰 주사율을 쓰기(F-39) 전에는 Display 의 60.000004 를 써 6000 이었다. 잰 59.951 을 그대로 넘기면 5995 가 되는데, PC 쪽이 이 값을 어디에 쓰는지
     * 모르니 이름 주사율(60·120)로 둔다. 디코더의 화면 박자(pocketopSetRenderTarget)는 잰 값 그대로다. 모르면 스트림 fps
     */
    static int clientRefreshX100(float monitorHz, int fps) {
        return Math.round(monitorHz > 0 ? monitorHz : fps) * 100;
    }

    /**
     * 그 서버에 요청할 주사율 (Hz). 상류는 소수를 mHz 정수(59948)로 바꿔 보내는데 그렇게 읽는 것은 Apollo 뿐이다. Sunshine 은 그대로
     * 초당 59948장으로 읽어 한 장에 줄 비트가 거의 없어진다 (F-145, UPSTREAM.md U-82). 그래서 다른 서버에는 정수를 보내고 소수는 {@link #clientRefreshX100(boolean, float)} 로 알린다
     */
    float askedHz(boolean apollo) { return apollo ? refreshMilliHz / 1000f : fps; }

    /** 그 서버에 알릴 클라이언트 주사율 (Hz × 100). Sunshine 은 요청한 정수와 1% 안이면 이 값으로 보낸다 (F-145). Apollo 는 {@link #clientRefreshX100(float, int)} */
    int clientRefreshX100(boolean apollo, float monitorHz) { return apollo ? clientRefreshX100(monitorHz, fps) : Math.round(refreshMilliHz / 10f); }

    @NotShown("로그와 디버그 답의 한 줄")
    @Override public String toString() {
        String hz = refreshMilliHz % 1000 == 0 ? String.valueOf(fps) : String.format(java.util.Locale.US, "%.3f", refreshMilliHz / 1000.0);
        String scaled = pacingSlackChosen ? "" : ", 받이 60Hz 기준이고 박자에 비례";
        return width + "x" + height + "@" + hz + (fpsFromMonitor ? "(모니터에서 잰 값 − " + MONITOR_FPS_UNDER_MILLIHZ + "mHz)" : "") + " " + (bitrateKbps == 0 ? "비트레이트 자동" : bitrateKbps + "Kbps")
                + " 코덱=" + codec + " 초저지연=" + (ultraLowLatency ? "켬" : "끔") + " 앱=" + app + " 페이싱=" + pacing.label
                + (pacing == Pacing.POCKETOP ? String.format(java.util.Locale.US, "(닿는 여유 %.1fms, 늦음 받이 %.0fms%s)", pacingMarginUs / 1000.0, pacingSlackUs / 1000.0, scaled) : "");
    }
}
