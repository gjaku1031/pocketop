package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.pacesetter.MonitorRate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 스트림 화질 설정의 기본값과 저장된 값 읽기 (#84) */
class StreamSettingsTest {
    private final FakeStreamEngine store = new FakeStreamEngine();

    @Test
    void 저장된_값이_없으면_모니터_해상도_60fps_자동_비트레이트_Desktop_이다() {
        StreamSettings s = StreamSettings.from(store, 2560, 1440);

        assertEquals(2560, s.width);
        assertEquals(1440, s.height);
        assertEquals(60, s.fps);
        assertEquals(0, s.bitrateKbps, "0 = 해상도·fps 로 정함");
        assertEquals(StreamSettings.Codec.AUTO, s.codec);
        assertTrue(s.ultraLowLatency, "기본은 켬 (F-32: 꺼 두면 디코드가 한 장에 9ms)");
        assertEquals("Desktop", s.app);
    }

    @Test
    void 모니터_크기를_모르면_QHD_로_요청한다() {
        StreamSettings s = StreamSettings.from(store, 0, 0);

        assertEquals(2560, s.width);
        assertEquals(1440, s.height);
    }

    @Test
    void 저장된_값을_읽고_범위_밖이거나_숫자가_아니면_기본값을_쓴다() {
        store.setSetting("fps", "120");
        store.setSetting("bitrate", "80000");
        store.setSetting("codec", "hevc");
        store.setSetting("ull", "on");
        StreamSettings s = StreamSettings.from(store, 2560, 1440);
        assertEquals(120, s.fps);
        assertEquals(80000, s.bitrateKbps);
        assertEquals(StreamSettings.Codec.HEVC, s.codec);
        assertTrue(s.ultraLowLatency);

        store.setSetting("fps", "9999");
        store.setSetting("bitrate", "많이");
        store.setSetting("codec", "vp9");
        s = StreamSettings.from(store, 2560, 1440);
        assertEquals(60, s.fps);
        assertEquals(0, s.bitrateKbps);
        assertEquals(StreamSettings.Codec.AUTO, s.codec);
    }

    @Test
    void 초저지연_디코더는_off_를_저장했을_때만_꺼진다() {
        store.setSetting("ull", "off");
        assertFalse(StreamSettings.from(store, 2560, 1440).ultraLowLatency);

        // 기본이 끔이던 때 저장한 "on" 도 켬이다
        store.setSetting("ull", "on");
        assertTrue(StreamSettings.from(store, 2560, 1440).ultraLowLatency);

        store.setSetting("ull", null);
        assertTrue(StreamSettings.from(store, 2560, 1440).ultraLowLatency);
    }

    @Test
    void fps_는_소수로도_줄_수_있고_PC_에는_밀리헤르츠로_요청한다() {
        // 모니터의 실제 주사율(QHD 60 은 59.951Hz)에 스트림을 맞춰 보려는 값 (#135)
        store.setSetting("fps", "59.951");
        StreamSettings s = StreamSettings.from(store, 2560, 1440);

        assertEquals(60, s.fps, "디코더·비트레이트 계산은 반올림한 fps 로");
        assertEquals(59951, s.refreshMilliHz);
        assertTrue(s.toString().contains("@59.951 "), s.toString());
    }

    @Test
    void fps_가_정수면_밀리헤르츠도_그_정수배다() {
        StreamSettings s = StreamSettings.from(store, 2560, 1440);
        assertEquals(60000, s.refreshMilliHz);
        assertTrue(s.toString().contains("@60 "), s.toString());

        store.setSetting("fps", "120");
        assertEquals(120000, StreamSettings.from(store, 2560, 1440).refreshMilliHz);
    }

    @Test
    void 페이싱은_기본이_자체_페이서이고_균형_최저_지연으로_바꿀_수_있다() {
        // 기본은 프레임마다 박자의 시각표를 다는 자체 페이서다 (#151·#217, ADR-0016)
        StreamSettings s = StreamSettings.from(store, 2560, 1440);
        assertEquals(StreamSettings.Pacing.POCKETOP, s.pacing);
        assertTrue(s.toString().contains("페이싱=자체 페이서(닿는 여유 1.0ms, 늦음 받이 16ms, 받이 60Hz 기준이고 박자에 비례)"), s.toString());

        store.setSetting("pacing", "balanced");
        s = StreamSettings.from(store, 2560, 1440);
        assertEquals(StreamSettings.Pacing.BALANCED, s.pacing);
        assertTrue(s.toString().contains("페이싱=균형"), s.toString());

        store.setSetting("pacing", "latency");
        s = StreamSettings.from(store, 2560, 1440);
        assertEquals(StreamSettings.Pacing.LATENCY, s.pacing);
        assertTrue(s.toString().contains("페이싱=최저 지연"), s.toString());

        store.setSetting("pacing", "pocketop");
        assertEquals(StreamSettings.Pacing.POCKETOP, StreamSettings.from(store, 2560, 1440).pacing);

        store.setSetting("pacing", "이상한 값");
        assertEquals(StreamSettings.Pacing.POCKETOP, StreamSettings.from(store, 2560, 1440).pacing, "모르는 값은 기본으로");
    }

    @Test
    void 자체_페이서의_여유는_기본_1ms_이고_ms_로_줄_수_있다() {
        StreamSettings s = StreamSettings.from(store, 2560, 1440);
        assertEquals(1000, s.pacingMarginUs, "여유의 기본은 1ms (#151 실기에서 가장 짧고 끊김은 같았다)");

        store.setSetting("margin", "1.5");
        s = StreamSettings.from(store, 2560, 1440);
        assertEquals(1500, s.pacingMarginUs);
        assertTrue(s.toString().contains("페이싱=자체 페이서(닿는 여유 1.5ms, 늦음 받이 16ms, 받이 60Hz 기준이고 박자에 비례)"), s.toString());
        assertFalse(s.pacingSlackChosen, "여유는 정해도 받이는 기본값이라 박자에 비례 (#270)");

        store.setSetting("margin", "0");
        assertEquals(0, StreamSettings.from(store, 2560, 1440).pacingMarginUs);
        store.setSetting("margin", "17");
        assertEquals(1000, StreamSettings.from(store, 2560, 1440).pacingMarginUs, "16ms 를 넘는 여유는 받지 않는다 (실제 상한은 박자 길이: FramePacer)");

        assertTrue(StreamSettings.valid("pacing", "pocketop"));
        assertTrue(StreamSettings.valid("pacing", "balanced"));
        assertTrue(StreamSettings.valid("margin", "2"));
        assertTrue(StreamSettings.valid("margin", "0.5"));
        assertTrue(StreamSettings.valid("margin", ""), "빈 값 = 기본으로 되돌림");
        assertFalse(StreamSettings.valid("margin", "17"));
        assertFalse(StreamSettings.valid("margin", "-1"));
        assertFalse(StreamSettings.valid("margin", "3ms"));
    }

    @Test
    void 자체_페이서의_늦음_받이는_기본_16ms_이고_ms_로_줄_수_있다() {
        StreamSettings s = StreamSettings.from(store, 2560, 1440);
        assertEquals(StreamSettings.DEFAULT_SLACK_US, s.pacingSlackUs);
        assertTrue(s.toString().contains("페이싱=자체 페이서(닿는 여유 1.0ms, 늦음 받이 16ms, 받이 60Hz 기준이고 박자에 비례)"), s.toString());
        assertFalse(s.pacingSlackChosen, "기본 받이는 박자 길이에 비례해 쓴다 (#270). 닿는 여유는 늘 그대로");

        store.setSetting("slack", "16");
        assertTrue(StreamSettings.from(store, 2560, 1440).pacingSlackChosen, "기본과 같은 값이라도 정했으면 그대로 쓴다");
        assertTrue(StreamSettings.from(store, 2560, 1440).toString().contains("늦음 받이 16ms)"));

        store.setSetting("slack", "30");
        assertEquals(30_000, StreamSettings.from(store, 2560, 1440).pacingSlackUs);
        store.setSetting("slack", "0");
        assertEquals(0, StreamSettings.from(store, 2560, 1440).pacingSlackUs, "0 = 닿기만 하면 그 박자 (#151 의 모양)");
        store.setSetting("slack", "61");
        assertEquals(StreamSettings.DEFAULT_SLACK_US, StreamSettings.from(store, 2560, 1440).pacingSlackUs, "60ms 를 넘는 받이는 받지 않는다");

        assertTrue(StreamSettings.valid("slack", "26"));
        assertTrue(StreamSettings.valid("slack", ""), "빈 값 = 기본으로 되돌림");
        assertFalse(StreamSettings.valid("slack", "61"));
        assertFalse(StreamSettings.valid("slack", "많이"));
        assertFalse(StreamSettings.valid("clock", "phone"), "박자를 고르는 설정은 없앴다 (#217)");
    }

    @Test
    void 스트림_주사율은_정한_값_다음에_그_모니터에서_잰_값보다_조금_느리게_다음에_60_이다() {
        store.setSetting(StreamSettings.monitorFpsKey("모니터A"), "59.951");

        StreamSettings s = StreamSettings.from(store, 2560, 1440, "모니터A", 0);
        assertEquals(59948, s.refreshMilliHz, "잰 값보다 3mHz 느리게: 스트림이 모니터보다 빠른 쪽이 되지 않게");
        assertEquals(60, s.fps, "디코더·비트레이트 계산은 반올림한 값으로");
        assertTrue(s.fpsFromMonitor);
        assertTrue(s.toString().contains("@59.948(모니터에서 잰 값 − 3mHz)"), s.toString());

        assertEquals(60000, StreamSettings.from(store, 2560, 1440, "모니터B", 0).refreshMilliHz, "다른 모니터의 값은 쓰지 않는다");
        assertEquals(60000, StreamSettings.from(store, 2560, 1440).refreshMilliHz, "모니터를 모르면 60");
        s = StreamSettings.from(store, 2560, 1440, "모니터C@120", 119.998);
        assertEquals(120000, s.refreshMilliHz, "적어 둔 값이 없으면 모니터가 도는 주사율의 반올림 (120Hz 모니터에 60 을 요청하지 않게, #270)");
        assertEquals(119.998f, s.monitorHz, 1e-3f);
        assertFalse(s.fpsFromMonitor);

        store.setSetting("fps", "120");
        s = StreamSettings.from(store, 2560, 1440, "모니터A", 0);
        assertEquals(120000, s.refreshMilliHz);
        assertFalse(s.fpsFromMonitor);
    }

    @Test
    void 잰_박자를_주사율_글로_바꾸되_모드에서_벗어난_박자는_버린다() {
        float[] none = new float[0], race = {120f, 144f};
        assertEquals("59.951", fps(16_680_400L, 60.000004f, none, 0));
        assertEquals("59.951", fps(16_680_400L, 0, null, 0), "모드를 모르면 60 으로 견준다");
        assertEquals("59.951", fps(16_680_400L, 60f, race, 60), "경주에 진 모니터 (SF 도 60)");
        assertNull(fps(8_340_200L, 60f, none, 120), "대체 주사율이 없는 모드의 두 배로 도는 박자 (폰 화면의 것)");
        assertEquals("119.901", fps(8_340_200L, 60f, race, 120),
                "연결 순간 경주로 120Hz 에 붙은 모니터: 모드는 60 이라도 SF 가 확인한 대체 주사율 120 과 1% 안이면 받는다 (#270, F-39)");
        assertNull(fps(8_340_200L, 60f, race, 0), "SF 확인이 없으면 대체 주사율의 박자를 받지 않는다 (#270 리뷰: 120Hz 폰의 박자일 수 있다)");
        assertNull(fps(8_340_200L, 60f, race, 60), "SF 가 60 이라 하면 120 박자는 모니터의 것이 아니다");
        assertEquals("143.988", fps(6_945_000L, 60f, race, 144));
        assertNull(fps(6_945_000L, 60f, race, 120), "SF 가 확인한 것은 120 뿐");
        assertNull(fps(16_390_000L, 60f, race, 120), "61Hz: 어느 것과도 1% 넘게 다르다");
        assertNull(fps(9_000_000L, 60f, race, 120), "111Hz: 어느 것과도 1% 넘게 다르다");
        assertNull(fps(0, 60f, race, 120));
        // 맞은 주사율의 길이를 그대로 말하는 박자는 잰 값이 아니다 (#285: 화면이 쉬거나 24·30fps 영상일 때 SurfaceFlinger 가 그렇게 말한다)
        assertNull(fps(16_666_667L, 60.000004f, race, 60));
        assertNull(fps(16_666_666L, 0, none, 0));
        assertNull(fps(8_333_333L, 60f, race, 120), "120 의 길이 그대로도 잰 값이 아니다");
        assertEquals("59.994", fps(16_668_334L, 60f, race, 60), "100ppm 다른 것은 잰 값이다");

        assertTrue(StreamSettings.monitorFpsChanged(null, "59.951"));
        assertFalse(StreamSettings.monitorFpsChanged("59.951", "59.950"), "끝자리가 오가는 것으로는 덮어쓰지 않는다");
        assertTrue(StreamSettings.monitorFpsChanged("59.951", "59.940"));
        assertFalse(StreamSettings.monitorFpsChanged("59.951", null));
    }

    @Test
    void 여유는_다른_페이싱의_설정_글에는_나오지_않는다() {
        store.setSetting("margin", "2");
        store.setSetting("pacing", "balanced");
        assertFalse(StreamSettings.from(store, 2560, 1440).toString().contains("여유"));
        store.setSetting("pacing", "latency");
        assertFalse(StreamSettings.from(store, 2560, 1440).toString().contains("여유"));
    }

    @Test
    void 저장하기_전에_키와_값을_확인한다() {
        assertTrue(StreamSettings.valid("fps", "59.951"));
        assertFalse(StreamSettings.valid("fps", "9.99"));
        assertFalse(StreamSettings.valid("fps", "60.5.1"));
        assertFalse(StreamSettings.valid("fps", "60d"), "자바가 받는 꼬리 글자(60d, 0x1p6)는 받지 않는다");
        assertTrue(StreamSettings.valid("pacing", "balanced"));
        assertTrue(StreamSettings.valid("pacing", "latency"));
        assertFalse(StreamSettings.valid("pacing", "smooth"));
        assertTrue(StreamSettings.valid("pacing", ""), "빈 값 = 기본으로 되돌림");
        assertTrue(StreamSettings.valid("fps", "60"));
        assertFalse(StreamSettings.valid("fps", "5"));
        assertTrue(StreamSettings.valid("bitrate", "0"));
        assertFalse(StreamSettings.valid("bitrate", "-1"));
        assertTrue(StreamSettings.valid("codec", "av1"));
        assertFalse(StreamSettings.valid("codec", "HEVC"));
        assertTrue(StreamSettings.valid("ull", "off"));
        assertFalse(StreamSettings.valid("ull", "yes"));
        assertTrue(StreamSettings.valid("app", "Steam Big Picture"));
        assertTrue(StreamSettings.valid("fps", ""), "빈 값 = 기본으로 되돌림");
        assertFalse(StreamSettings.valid("resolution", ""));
    }

    @Test
    void 해상도를_정하면_모니터_대신_그_크기를_요청한다() {
        store.setSetting(StreamSettings.KEY_RES, "1920x1080");
        StreamSettings s = StreamSettings.from(store, 2560, 1440);
        assertEquals(1920, s.width);
        assertEquals(1080, s.height);
    }

    @Test
    void 해상도는_짝수이고_범위_안이어야_한다() {
        assertTrue(StreamSettings.valid(StreamSettings.KEY_RES, "3840x2160"));
        assertTrue(StreamSettings.valid(StreamSettings.KEY_RES, ""), "비우면 모니터 해상도로");
        assertFalse(StreamSettings.valid(StreamSettings.KEY_RES, "1921x1080"));
        assertFalse(StreamSettings.valid(StreamSettings.KEY_RES, "100x100"));
        assertFalse(StreamSettings.valid(StreamSettings.KEY_RES, "1920*1080"));
    }

    @Test
    void PC_에_알리는_클라이언트_주사율은_정수_Hz_다() {
        // #270 리뷰: 60Hz 모니터의 잰 값 59.951 로 5995 가 되던 것을 #270 전처럼 6000 으로
        assertEquals(6000, StreamSettings.clientRefreshX100(59.951f, 60));
        assertEquals(6000, StreamSettings.clientRefreshX100(60.000004f, 60));
        assertEquals(12000, StreamSettings.clientRefreshX100(119.998f, 120));
        assertEquals(12000, StreamSettings.clientRefreshX100(0f, 120), "모르면 스트림 fps");
    }

    @Test
    void 소수_주사율은_Apollo_에만_그대로_요청하고_다른_서버에는_정수와_백_배_값으로() {
        store.setSetting(StreamSettings.KEY_FPS, "59.948");
        StreamSettings s = StreamSettings.from(store, 2560, 1440);
        assertEquals(59.948f, s.askedHz(true), 0.0001f);
        assertEquals(6000, s.clientRefreshX100(true, 59.951f));
        assertEquals(60f, s.askedHz(false), "소수면 상류가 59948 로 보내고 Sunshine 은 초당 59948장으로 읽는다");
        assertEquals(5995, s.clientRefreshX100(false, 59.951f));
    }

    @Test
    void 다른_서버에_알리는_주사율은_요청과_같은_갈래다() {
        store.setSetting(StreamSettings.KEY_FPS, "60");
        StreamSettings s = StreamSettings.from(store, 2560, 1440);
        assertEquals(6000, s.clientRefreshX100(false, 119.998f), "120Hz 모니터에서 60 을 골랐다: 1% 밖이면 Sunshine 이 버린다");
    }

    /** 박자를 도는 주사율 module 과 같이 이름 주사율에 견준 뒤 적을 글로 (#408: 견주기는 {@link MonitorRate}, 적을 글은 ActualRefresh.measuredFps) */
    private static String fps(long beatNs, float modeHz, float[] alternativeHz, double sfHz) {
        return io.github.gjaku1031.pocketop.pacesetter.ActualRefresh.measuredFps(beatNs, MonitorRate.nominalHz(beatNs, modeHz, alternativeHz, sfHz));
    }
}
