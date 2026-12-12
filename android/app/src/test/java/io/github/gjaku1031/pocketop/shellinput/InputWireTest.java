package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 입력 문을 오가는 바이트 (ADR-0037): 상주가 쓴 것을 앱이 그대로 읽는다 */
class InputWireTest {
    private final List<String> got = new ArrayList<>();
    private final InputWire.Sink sink = new InputWire.Sink() {
        @Override public void event(int device, int type, int code, int value, long timeNs) { got.add("E " + device + " " + type + " " + code + " " + value + " " + timeNs); }
        @Override public void state(int state, int open, int grabbed, int chords) { got.add("S " + state + " " + open + " " + grabbed + " k" + chords); }
        @Override public void device(int index, int kind, boolean present, String descriptor) { got.add("D " + index + " " + kind + " " + present + " '" + descriptor + "'"); }
        @Override public void counts(int[] counts) { got.add("C " + java.util.Arrays.toString(counts)); }
    };

    private static InputWire.Out sample() {
        InputWire.Out out = new InputWire.Out();
        out.device(200, InputWire.KEYBOARD | InputWire.MOUSE, true, TAG);
        out.event(200, InputWire.EV_KEY, 0x2ff, 1, 0x0102030405060708L);
        out.event(0, InputWire.EV_REL, 1, -120, -1L);
        out.state(InputWire.HOLDING, 300, 2, 258);
        out.device(3, InputWire.MOUSE, false, "");
        return out;
    }

    private static final String TAG = "0123456789abcdef0123456789abcdef01234567";
    private static final List<String> SAMPLE = List.of("D 200 3 true '" + TAG + "'", "E 200 1 767 1 72623859790382856", "E 0 2 1 -120 -1", "S 1 255 2 k2", "D 3 2 false ''");

    @Test void 쓴_것을_그대로_읽는다() throws IOException {
        InputWire.Out out = sample();
        assertEquals(InputWire.DEVICE_HEAD_BYTES * 2 + TAG.length() + InputWire.EVENT_BYTES * 2 + InputWire.STATE_BYTES, out.length());
        new InputWire.Decoder().feed(out.bytes(), 0, out.length(), sink);
        assertEquals(SAMPLE, got, "장치 수는 255 에서 멈춘다");
    }

    @Test void 한_바이트씩_와도_읽는다() throws IOException {
        InputWire.Out out = sample();
        InputWire.Decoder d = new InputWire.Decoder();
        for (int i = 0; i < out.length(); i++) d.feed(out.bytes(), i, 1, sink);
        assertEquals(SAMPLE, got);
    }

    @Test void 많이_모아도_잃지_않는다() throws IOException {
        InputWire.Out out = new InputWire.Out();
        for (int i = 0; i < 1000; i++) out.event(1, InputWire.EV_REL, 0, i, i);
        new InputWire.Decoder().feed(out.bytes(), 0, out.length(), sink);
        assertEquals(1000, got.size());
        assertEquals("E 1 2 0 999 999", got.get(999));
        out.clear();
        assertEquals(0, out.length());
    }

    @Test void 누적_수는_여덟_개가_차례대로_온다() throws IOException {
        InputWire.Out out = new InputWire.Out();
        out.counts(new int[]{1, 2, 3, 4, 5, 6, 7, 0x7fffffff});
        out.state(InputWire.IDLE, 0, 0, 0);
        assertEquals(InputWire.COUNTS_BYTES + InputWire.STATE_BYTES, out.length());
        InputWire.Decoder d = new InputWire.Decoder();
        for (int i = 0; i < out.length(); i++) d.feed(out.bytes(), i, 1, sink);
        assertEquals(List.of("C [1, 2, 3, 4, 5, 6, 7, 2147483647]", "S 0 0 0 k0"), got);
    }

    @Test void 장치의_이름표가_ASCII_가_아니거나_너무_길면_모르는_것으로_보낸다() throws IOException {
        InputWire.Out out = new InputWire.Out();
        out.device(1, InputWire.KEYBOARD, true, "가나다");
        out.device(2, InputWire.KEYBOARD, true, "a".repeat(InputWire.MAX_DESCRIPTOR + 1));
        out.device(3, InputWire.KEYBOARD, true, "a b");
        out.device(4, InputWire.KEYBOARD, true, "a".repeat(InputWire.MAX_DESCRIPTOR));
        new InputWire.Decoder().feed(out.bytes(), 0, out.length(), sink);
        assertEquals(List.of("D 1 1 true ''", "D 2 1 true ''", "D 3 1 true ''", "D 4 1 true '" + "a".repeat(InputWire.MAX_DESCRIPTOR) + "'"), got);
    }

    @Test void 이름표가_정한_길이보다_길다고_하면_더_읽지_않는다() {
        InputWire.Decoder d = new InputWire.Decoder();
        byte[] b = {InputWire.DEVICE, 0, 1, 1, (byte) (InputWire.MAX_DESCRIPTOR + 1), 'a', 'b'};
        assertThrows(IOException.class, () -> d.feed(b, 0, b.length, sink));
        assertEquals(List.of(), got);
    }

    @Test void 모르는_머리가_오면_더_읽지_않는다() {
        InputWire.Decoder d = new InputWire.Decoder();
        byte[] b = {InputWire.STATE, 0, 0, 0, 0, 'x', InputWire.STATE, 1, 1, 1, 0};
        assertThrows(IOException.class, () -> d.feed(b, 0, b.length, sink));
        assertEquals(List.of("S 0 0 0 k0"), got);
    }
}
