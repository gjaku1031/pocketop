package io.github.gjaku1031.pocketop.camera;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 게스트 웹캠 (#420): 돌릴 각·찍을 크기·자를 곳·설정 */
class FrameGeometryTest {
    @Test void 세로는_센서_방향만큼_돌린다() {
        assertEquals(90, FrameGeometry.rotation(90, false, 0), "후면 센서 90도");
        assertEquals(270, FrameGeometry.rotation(270, true, 0), "전면 센서 270도");
    }

    @Test void 가로는_오른쪽_옆면이_위일_때_바로_선다() {
        // 흔한 센서 방향(후면 90·전면 270)이면 가로에서는 돌리지 않는다
        assertEquals(0, FrameGeometry.rotation(90, false, FrameGeometry.LANDSCAPE_DEVICE_DEGREES));
        assertEquals(0, FrameGeometry.rotation(270, true, FrameGeometry.LANDSCAPE_DEVICE_DEGREES));
        assertEquals(180, FrameGeometry.rotation(270, false, 270), "드문 센서 방향도 0..359 로");
    }

    @Test void 가로에서_180도_뒤집으면_영상도_뒤집는다() {
        assertEquals(180, FrameGeometry.rotation(90, false, 90));
        assertEquals(180, FrameGeometry.rotation(270, true, 90));
        assertEquals(90, FrameGeometry.landscapeDevice(100, 270), "왼쪽 옆면이 위");
        assertEquals(270, FrameGeometry.landscapeDevice(260, 90), "오른쪽 옆면이 위");
        assertEquals(90, FrameGeometry.landscapeDevice(10, 90), "세로 가까이면 앞의 값");
        assertEquals(270, FrameGeometry.landscapeDevice(-1, 270), "모르면 앞의 값");
    }

    @Test void 쓰는_중에_방향을_바꾸면_장치_크기는_그대로_가운데에_넣는다() {
        // 사용자 실기 12-06: 1280x720 으로 연 Chrome 에서 세로를 골랐다 → 9:16 영상을 가운데, 양옆 검정
        assertArrayEquals(new int[] {438, 0, 404, 720}, FrameGeometry.box(1280, 720, true));
        // 세로 720x1280 으로 연 장치에서 가로를 고름 → 16:9 를 가운데, 위아래 검정
        assertArrayEquals(new int[] {0, 438, 720, 404}, FrameGeometry.box(720, 1280, false));
        // 방향이 같으면 꽉 채운다 (가로로 돌아오면 다시 꽉)
        assertArrayEquals(new int[] {0, 0, 1280, 720}, FrameGeometry.box(1280, 720, false));
        assertArrayEquals(new int[] {0, 0, 720, 1280}, FrameGeometry.box(720, 1280, true));
        for (int[] b : new int[][] {FrameGeometry.box(1280, 720, true), FrameGeometry.box(720, 1280, false), FrameGeometry.box(640, 480, true)})
            for (int v : b) assertEquals(0, v % 2, "색차가 반이라 모두 짝수");
    }

    @Test void 가운데_상자에_맞춰_찍을_크기와_자를_곳을_셈한다() {
        int[] b = FrameGeometry.box(1280, 720, true);
        // 전면 센서 270도, 세로: 404x720 상자 → 센서에서 720x404 이상
        int[] size = FrameGeometry.pickSize(new int[][] {{1920, 1080}, {1280, 720}, {640, 480}}, 270, b[2], b[3]);
        assertArrayEquals(new int[] {1280, 720}, size);
        int[] crop = FrameGeometry.crop(size[0], size[1], 270, b[2], b[3]);
        // 돌림 270: 센서 가로 → 상자 세로. 자른 것의 비가 상자(돌린 것)의 비와 같다 (1280x718 → 404x720)
        assertArrayEquals(new int[] {0, 0, 1280, 718}, crop);
        assertEquals((double) b[3] / b[2], (double) crop[2] / crop[3], 0.01, "돌린 뒤 9:16");
    }

    @Test void 필요한_원본_크기는_돌림을_따른다() {
        assertArrayEquals(new int[] {1280, 720}, FrameGeometry.need(0, 1280, 720));
        assertArrayEquals(new int[] {1280, 720}, FrameGeometry.need(90, 720, 1280), "세로 720x1280 은 센서에서 1280x720");
    }

    @Test void 찍을_크기는_덮는_것_가운데_비가_같고_작은_것() {
        int[][] sizes = {{4000, 3000}, {1920, 1080}, {1280, 720}, {1440, 1080}, {640, 480}};
        assertArrayEquals(new int[] {1280, 720}, FrameGeometry.pickSize(sizes, 0, 1280, 720));
        assertArrayEquals(new int[] {1280, 720}, FrameGeometry.pickSize(sizes, 90, 720, 1280));
        int[][] no169 = {{4000, 3000}, {1440, 1080}, {640, 480}};
        assertArrayEquals(new int[] {1440, 1080}, FrameGeometry.pickSize(no169, 0, 1280, 720), "같은 비가 없으면 덮는 것 가운데 작은 것");
        int[][] small = {{640, 480}, {320, 240}};
        assertArrayEquals(new int[] {640, 480}, FrameGeometry.pickSize(small, 0, 1280, 720), "덮는 것이 없으면 가장 큰 것");
    }

    @Test void 자르기는_가운데_짝수() {
        assertArrayEquals(new int[] {0, 0, 1280, 720}, FrameGeometry.crop(1280, 720, 0, 1280, 720), "같은 비면 자르지 않는다");
        assertArrayEquals(new int[] {0, 0, 1280, 720}, FrameGeometry.crop(1280, 720, 90, 720, 1280));
        assertArrayEquals(new int[] {0, 134, 1440, 810}, FrameGeometry.crop(1440, 1080, 0, 1280, 720), "4:3 에서 16:9 는 위아래를");
        int[] c = FrameGeometry.crop(1080, 1080, 0, 1280, 720);
        assertEquals(1080, c[2]);
        assertEquals(606, c[3], "짝수로 내림");
        assertEquals(0, c[1] % 2);
        int[] p = FrameGeometry.crop(1920, 1080, 90, 720, 1280);
        assertArrayEquals(new int[] {0, 0, 1920, 1080}, p, "세로도 센서 방향으로 16:9 면 그대로");
    }

    @Test void AE_범위는_15_30_을_먼저() {
        assertArrayEquals(new int[] {15, 30}, FrameGeometry.fpsRange(new int[][] {{30, 30}, {15, 30}, {7, 60}}));
        assertArrayEquals(new int[] {10, 30}, FrameGeometry.fpsRange(new int[][] {{30, 30}, {10, 30}, {7, 60}}), "없으면 아래가 15 에 가까운 것");
        assertArrayEquals(new int[] {24, 60}, FrameGeometry.fpsRange(new int[][] {{7, 60}, {24, 60}}), "위가 30 인 것이 없으면 좁은 것");
        assertNull(FrameGeometry.fpsRange(new int[][] {{60, 120}}));
    }

    @Test void 설정_글() {
        CameraChoice d = CameraChoice.of(null, null);
        assertEquals("front", d.key);
        assertFalse(d.portrait);
        assertNotEquals(CameraList.OFF, d.key);
        assertEquals(1280, d.width());
        assertEquals(720, d.height());
        CameraChoice b = CameraChoice.of("back", "portrait");
        assertEquals("back", b.key);
        assertEquals(720, b.width());
        assertEquals(1280, b.height());
        assertEquals("front", CameraChoice.of("이상한 값", "x").key, "모르는 글은 기본값");
        assertEquals("usb:2", CameraChoice.of("usb:2", "landscape").key);
        assertEquals(CameraList.OFF, CameraChoice.of("off", "landscape").key);
    }
}
