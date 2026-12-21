package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.ClipData;

import org.junit.jupiter.api.Test;

/** IClipboard.setPrimaryClip 의 판마다 다른 모양 중 아는 것만 고른다 (#407) */
class ShellClipboardTest {
    @Test void 아는_네_모양() {
        assertTrue(ShellClipboard.shapeOk(ClipData.class, new Class<?>[]{ClipData.class, String.class}));
        assertTrue(ShellClipboard.shapeOk(ClipData.class, new Class<?>[]{ClipData.class, String.class, int.class}));
        assertTrue(ShellClipboard.shapeOk(ClipData.class, new Class<?>[]{ClipData.class, String.class, String.class, int.class}));
        assertTrue(ShellClipboard.shapeOk(ClipData.class, new Class<?>[]{ClipData.class, String.class, String.class, int.class, int.class}));
    }

    @Test void 모르는_모양은_부르지_않는다() {
        assertFalse(ShellClipboard.shapeOk(ClipData.class, new Class<?>[]{ClipData.class}));
        assertFalse(ShellClipboard.shapeOk(ClipData.class, new Class<?>[]{String.class, String.class}));
        assertFalse(ShellClipboard.shapeOk(ClipData.class, new Class<?>[]{ClipData.class, String.class, String.class}));
        assertFalse(ShellClipboard.shapeOk(ClipData.class, new Class<?>[]{ClipData.class, String.class, int.class, int.class}));
        assertFalse(ShellClipboard.shapeOk(ClipData.class, new Class<?>[]{ClipData.class, String.class, String.class, int.class, String.class}));
        assertFalse(ShellClipboard.shapeOk(ClipData.class, new Class<?>[]{ClipData.class, String.class, String.class, int.class, int.class, int.class}));
    }

    @Test void 읽기는_패키지부터_같은_꼴이다() {
        assertTrue(ShellClipboard.shapeOk(null, new Class<?>[]{String.class}));
        assertTrue(ShellClipboard.shapeOk(null, new Class<?>[]{String.class, int.class}));
        assertTrue(ShellClipboard.shapeOk(null, new Class<?>[]{String.class, String.class, int.class}));
        assertTrue(ShellClipboard.shapeOk(null, new Class<?>[]{String.class, String.class, int.class, int.class}));
        assertFalse(ShellClipboard.shapeOk(null, new Class<?>[]{}));
        assertFalse(ShellClipboard.shapeOk(null, new Class<?>[]{int.class}));
        assertFalse(ShellClipboard.shapeOk(null, new Class<?>[]{String.class, String.class, int.class, int.class, boolean.class}));
    }
}
