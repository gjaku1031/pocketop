package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 게스트 커서 그림 (#314): 컴포지터 스냅샷 읽기, 배율·기준점. 데스크탑 화면에서 이 그림을 쓸지는 PocketopCursorTest */
class GuestCursorTest {
    /** 컴포지터 스냅샷 꼴 [serial, hidden, w, h, hx, hy, 픽셀…] */
    private static int[] snap(int serial, int w, int h, int hx, int hy, int... px) {
        int[] s = new int[GuestCursor.HEADER + px.length];
        s[0] = serial; s[2] = w; s[3] = h; s[4] = hx; s[5] = hy;
        System.arraycopy(px, 0, s, GuestCursor.HEADER, px.length);
        return s;
    }

    @Test
    void 스냅샷의_크기_기준점_픽셀을_읽는다() {
        int[] s = snap(7, 2, 1, 1, 0, 0xff000000, 0xffffffff);
        GuestCursor g = GuestCursor.parse(s, s.length);
        assertEquals(7, g.serial);
        assertFalse(g.hidden);
        assertEquals(2, g.w); assertEquals(1, g.h);
        assertEquals(1, g.hotX); assertEquals(0, g.hotY);
        assertArrayEquals(new int[]{0xff000000, 0xffffffff}, g.colors());
    }

    @Test
    void 숨김은_그림_없이_숨김이다() {
        int[] s = {3, 1, 0, 0, 0, 0};
        GuestCursor g = GuestCursor.parse(s, s.length);
        assertTrue(g.hidden);
        assertEquals(3, g.serial);
    }

    @Test
    void 꼴이_틀린_스냅샷은_모르는_것이다() {
        assertNull(GuestCursor.parse(new int[0], 0), "네이티브가 아무것도 주지 않음 (배열이 작음)");
        assertNull(GuestCursor.parse(new int[]{1, 0, 0, 0, 0, 0}, 6), "크기 0 (서비스가 너무 큰 그림 대신 보낸 것)");
        int[] short_ = snap(1, 2, 2, 0, 0, 0, 0, 0);
        assertNull(GuestCursor.parse(short_, short_.length), "픽셀이 모자람");
        assertNull(GuestCursor.parse(new int[]{1, 0, 129, 1, 0, 0}, 6), "한 변 상한 128 을 넘음");
    }

    @Test
    void 너무_큰_그림은_넘기지_않고_숨김은_늘_넘긴다() {
        assertTrue(GuestCursor.sendable(new int[]{1, 0, 128, 128, 0, 0}, 6));
        assertFalse(GuestCursor.sendable(new int[]{1, 0, 256, 256, 0, 0}, 6));
        assertTrue(GuestCursor.sendable(new int[]{1, 1, 256, 256, 0, 0}, 6));
        assertFalse(GuestCursor.sendable(new int[]{1, 0}, 2));
    }

    @Test
    void 알파가_곱해진_픽셀을_되돌린다() {
        assertEquals(0, GuestCursor.unpremultiply(0x00123456), "다 투명하면 색은 버린다");
        assertEquals(0xff102030, GuestCursor.unpremultiply(0xff102030));
        // 반투명 검은 그림자, 반투명 흰색 (알파 128 에 128 = 흰색 255)
        assertEquals(0x80000000, GuestCursor.unpremultiply(0x80000000));
        assertEquals(0x80ffffff, GuestCursor.unpremultiply(0x80808080));
        assertEquals(0x40ffffff, GuestCursor.unpremultiply(0x40ff4040), "곱해진 값이 알파보다 커도 255 에서 멈춘다");
    }

    @Test
    void 배율은_화면_대_게스트_출력이다() {
        assertEquals(1f, GuestCursor.scale(2560, 2560));
        assertEquals(1.5f, GuestCursor.scale(2560, 1706), 0.001f);
        assertEquals(1f, GuestCursor.scale(0, 2560), "화면이 아직 배치되지 않음");
        assertEquals(1f, GuestCursor.scale(2560, 0), "출력을 아직 넘기지 않음");
    }

    @Test
    void 상자는_배율만큼_키우고_기준점도_따라간다() {
        int[] px = new int[24 * 24];
        int[] s = snap(1, 24, 24, 3, 2);
        s = java.util.Arrays.copyOf(s, s.length + px.length);
        s[2] = 24; s[3] = 24; s[4] = 3; s[5] = 2;
        GuestCursor g = GuestCursor.parse(s, s.length);
        assertArrayEquals(new int[]{24, 24, 3, 2}, g.box(1f), "배율 1: 그림 그대로, 기준점 그대로");
        assertArrayEquals(new int[]{36, 36, 5, 3}, g.box(1.5f));
        assertArrayEquals(new int[]{24, 24, 3, 2}, g.box(0f), "배율을 모르면 1");
    }

    @Test
    void 그림_밖의_기준점은_가장자리로_당긴다() {
        int[] s = snap(1, 2, 2, 9, -1, 0, 0, 0, 0);
        assertArrayEquals(new int[]{2, 2, 1, 0}, GuestCursor.parse(s, s.length).box(1f));
    }
}
