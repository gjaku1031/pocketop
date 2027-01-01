package io.github.gjaku1031.pocketop.capability;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.capability.VideoChip.Decoder;

import org.junit.jupiter.api.Test;

import java.util.List;

class VideoChipTest {
    private static Decoder chip(String name, String... types) { return new Decoder(name, true, List.of(types)); }
    private static Decoder cpu(String name, String... types) { return new Decoder(name, false, List.of(types)); }

    @Test void 칩의_해독기가_있는_코덱만_정한_차례로() {
        assertEquals(List.of("h264", "hevc", "vp9", "av1"), VideoChip.of(List.of(
                chip("c2.exynos.av1.decoder", "video/av01"), chip("c2.exynos.vp9.decoder", "video/x-vnd.on2.vp9"),
                chip("c2.exynos.h264.decoder", "video/avc"), chip("c2.exynos.hevc.decoder", "video/HEVC"), cpu("c2.android.avc.decoder", "video/avc"))));
    }

    @Test void CPU_로_푸는_것과_잠긴_영상만_푸는_것은_세지_않는다() {
        assertEquals(List.of("h264"), VideoChip.of(List.of(chip("c2.qti.avc.decoder", "video/avc"), cpu("c2.android.av1-dav1d.decoder", "video/av01"),
                chip("c2.qti.hevc.decoder.secure", "video/hevc"), chip("c2.qti.dv.decoder", "video/dolby-vision"))));
        assertEquals(List.of(), VideoChip.of(List.of()));
    }
}
