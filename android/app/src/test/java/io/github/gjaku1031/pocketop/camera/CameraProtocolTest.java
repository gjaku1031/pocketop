package io.github.gjaku1031.pocketop.camera;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** 게스트와의 소켓 규약 (#420): 요청 줄 읽기, 프레임 머리 */
class CameraProtocolTest {
    private static InputStream in(String s) { return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)); }

    @Test void 요청_줄을_차례로_읽는다() throws IOException {
        InputStream in = in("stream 1280 720 chrome\nsizes\r\noff\n");
        assertEquals("stream 1280 720 chrome", CameraProtocol.readLine(in));
        assertEquals("sizes", CameraProtocol.readLine(in), "줄 끝 공백·CR 은 뗀다");
        assertEquals("off", CameraProtocol.readLine(in));
        assertNull(CameraProtocol.readLine(in), "연결 끝");
    }

    @Test void 줄바꿈_없이_끝난_줄도_읽는다() throws IOException {
        InputStream in = in("off");
        assertEquals("off", CameraProtocol.readLine(in));
        assertNull(CameraProtocol.readLine(in));
    }

    @Test void 너무_긴_줄은_망가진_연결() {
        assertThrows(IOException.class, () -> CameraProtocol.readLine(in("stream " + "x".repeat(200) + "\n")));
    }

    @Test void 믿을_수_없는_이름은_보여도_되는_글자만_짧게() {
        assertEquals("chrome", CameraProtocol.stream("stream 1280 720 chr\u202eome\u0007\n").program(), "방향을 뒤집는 글자와 제어 문자");
        assertEquals("a".repeat(24), CameraProtocol.stream("stream 1280 720 " + "a".repeat(100)).program());
        assertEquals("?", CameraProtocol.stream("stream 1280 720 \u202e\u2066").program());
        assertEquals("화상 회의", CameraProtocol.stream("stream 1280 720 화상 회의").program());
    }

    @Test void 데몬의_찍기_요청() {
        assertEquals(new CameraProtocol.Stream(1280, 720, "chrome"), CameraProtocol.stream("stream 1280 720 chrome"));
        assertEquals(new CameraProtocol.Stream(720, 1280, "Web Content"), CameraProtocol.stream("stream 720 1280 Web Content"));
        assertEquals(new CameraProtocol.Stream(1280, 720, "?"), CameraProtocol.stream("stream 1280 720"));
        for (String bad : new String[] {"stream", "stream ", "stream 1280", "stream 1280 720p x", "stream 99999 99999 x", "stream -1280 720 x", "streams 1280 720 x", "open x"})
            assertNull(CameraProtocol.stream(bad), bad);
    }

    @Test void 머리는_규약과_같다() {
        // docs/avf/PROTOCOL.md "카메라": 표시 DCAM, 가로, 세로, 크기 (작은 끝 32비트)
        assertArrayEquals(new byte[] {'D', 'C', 'A', 'M', 0x00, 0x05, 0, 0, (byte) 0xd0, 0x02, 0, 0, 0, 0, 0, 0},
                CameraProtocol.endHead(1280, 720), "스트림 끝은 크기 0");
        byte[] h = CameraProtocol.head(720, 1280, 720 * 1280 * 3 / 2);
        assertEquals(CameraProtocol.HEAD, h.length);
        assertEquals(FrameSender.HEAD, CameraProtocol.HEAD, "네이티브가 쓰는 머리 길이와 같다");
        assertArrayEquals(new byte[] {0x00, 0x18, 0x15, 0x00}, java.util.Arrays.copyOfRange(h, 12, 16), "크기 1382400");
    }
}
