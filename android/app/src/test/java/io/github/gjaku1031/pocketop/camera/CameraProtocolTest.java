package io.github.gjaku1031.pocketop.camera;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** 게스트 훅 camera.c 와의 소켓 규약 (#420): 요청 줄 읽기, 답 줄, 프레임 머리 */
class CameraProtocolTest {
    private static InputStream in(String s) { return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)); }

    @Test void 요청_줄을_차례로_읽는다() throws IOException {
        InputStream in = in("open chrome\non\r\noff\n");
        assertEquals("open chrome", CameraProtocol.readLine(in));
        assertEquals("on", CameraProtocol.readLine(in), "줄 끝 공백·CR 은 뗀다");
        assertEquals("off", CameraProtocol.readLine(in));
        assertNull(CameraProtocol.readLine(in), "연결 끝");
    }

    @Test void 줄바꿈_없이_끝난_줄도_읽는다() throws IOException {
        InputStream in = in("off");
        assertEquals("off", CameraProtocol.readLine(in));
        assertNull(CameraProtocol.readLine(in));
    }

    @Test void 너무_긴_줄은_망가진_연결() {
        assertThrows(IOException.class, () -> CameraProtocol.readLine(in("open " + "x".repeat(200) + "\n")));
    }

    @Test void 열기_줄의_프로그램_이름() {
        assertEquals("chrome", CameraProtocol.openProgram("open chrome"));
        assertEquals("?", CameraProtocol.openProgram("open"), "이름을 모르면 ?");
        assertNull(CameraProtocol.openProgram("on"));
        assertNull(CameraProtocol.openProgram("opener x"));
    }

    @Test void 믿을_수_없는_이름은_보여도_되는_글자만_짧게() {
        assertEquals("chrome", CameraProtocol.openProgram("open chr\u202eome\u0007\n"), "방향을 뒤집는 글자와 제어 문자");
        assertEquals("a".repeat(24), CameraProtocol.openProgram("open " + "a".repeat(100)));
        assertEquals("?", CameraProtocol.openProgram("open \u202e\u2066"));
        assertEquals("화상 회의", CameraProtocol.openProgram("open 화상 회의"));
    }

    @Test void 데몬의_찍기_요청() {
        assertEquals(new CameraProtocol.Stream(1280, 720, "chrome"), CameraProtocol.stream("stream 1280 720 chrome"));
        assertEquals(new CameraProtocol.Stream(720, 1280, "Web Content"), CameraProtocol.stream("stream 720 1280 Web Content"));
        assertEquals(new CameraProtocol.Stream(1280, 720, "?"), CameraProtocol.stream("stream 1280 720"));
        for (String bad : new String[] {"stream", "stream ", "stream 1280", "stream 1280 720p x", "stream 99999 99999 x", "stream -1280 720 x", "streams 1280 720 x", "open x"})
            assertNull(CameraProtocol.stream(bad), bad);
    }

    @Test void 답_줄() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CameraProtocol.answer(out, CameraProtocol.size(1280, 720));
        CameraProtocol.answer(out, "ok");
        assertEquals("size 1280 720\nok\n", out.toString("UTF-8"));
    }

    @Test void 머리는_hook_의_dcam_head_와_같다() {
        // struct dcam_head { uint32_t magic, width, height, size; } 작은 끝, magic = "DCAM"
        assertArrayEquals(new byte[] {'D', 'C', 'A', 'M', 0x00, 0x05, 0, 0, (byte) 0xd0, 0x02, 0, 0, 0, 0, 0, 0},
                CameraProtocol.endHead(1280, 720), "스트림 끝은 크기 0");
        byte[] h = CameraProtocol.head(720, 1280, 720 * 1280 * 3 / 2);
        assertEquals(CameraProtocol.HEAD, h.length);
        assertEquals(FrameSender.HEAD, CameraProtocol.HEAD, "네이티브가 쓰는 머리 길이와 같다");
        assertArrayEquals(new byte[] {0x00, 0x18, 0x15, 0x00}, java.util.Arrays.copyOfRange(h, 12, 16), "크기 1382400");
    }
}
