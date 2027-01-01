package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class VideoNowTest {
    @Test void 켠_코덱과_요즘_푼_영상을_줄마다_하나씩_보인다() {
        assertEquals("영상 하드웨어 해독 켜짐: H.264, AV1", new VideoNow("h264 av1", "").text());
        assertEquals("""
                영상 하드웨어 해독 켜짐: H.264, HEVC, VP9, AV1
                지금: VP9 3840x2160, c2.exynos.vp9.decoder, 120장
                지난 영상: AV1 1920x1080, 폰의 CPU로 해독(하드웨어 해독기가 멈춤), 7장""", new VideoNow("h264 hevc vp9 av1",
                "now video/x-vnd.on2.vp9 3840x2160 chip c2.exynos.vp9.decoder 120\nended video/av01 1920x1080 cpu c2.android.av1-dav1d.decoder 7\n").text());
    }

    @Test void 모르는_꼴의_줄은_옮기지_않는다() {
        assertEquals("영상 하드웨어 해독 켜짐: VP9", new VideoNow("vp9 x", "now video/avc 1x1 chip a b 3\n\u001b[2J\n").text());
    }
}
