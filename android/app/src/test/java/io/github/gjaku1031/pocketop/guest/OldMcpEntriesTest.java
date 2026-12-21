package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** 옛 MCP 항목 치우기의 앱 쪽 (ADR-0070): 파일을 흘려 읽어 다리 경로를 찾고, 판마다 몇 번까지만 해 본다 */
class OldMcpEntriesTest {
    private static boolean mentions(String text) throws IOException {
        return OldMcpEntries.mentions(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test void 다리_경로가_있으면_찾는다() throws IOException {
        assertTrue(mentions("{\"mcpServers\":{\"pocketop\":{\"command\":\"/usr/local/bin/pocketop-mcp\"}}}"));
        assertTrue(mentions("{\"old\":{\"command\":\"" + OldMcpEntries.BRIDGES[1] + "\"}} 가나다"), "이름을 바꾸기 전의 다리");
        assertFalse(mentions("{\"mcpServers\":{\"mine\":{\"command\":\"/usr/local/bin/pocketop\"}}}"), "명령줄 pocketop 은 다리가 아니다");
        assertFalse(mentions(""));
    }

    /** 덩어리(8KB) 경계에 걸친 경로도 찾는다: 한 바이트씩 주는 흐름과 경계 바로 앞뒤 */
    @Test void 덩어리_경계에_걸쳐도_찾는다() throws IOException {
        String bridge = OldMcpEntries.BRIDGES[0];
        for (int at = 8192 - bridge.length(); at <= 8192 + 1; at++) {
            char[] pad = new char[at];
            Arrays.fill(pad, 'x');
            assertTrue(mentions(new String(pad) + bridge + "\"}"), "자리 " + at);
        }
        byte[] text = ("{\"a\":\"" + bridge + "\"}").getBytes(StandardCharsets.US_ASCII);
        InputStream slow = new InputStream() {
            int i;
            @Override public int read() { return i < text.length ? text[i++] : -1; }
            @Override public int read(byte[] b, int off, int len) { if (i >= text.length) return -1; b[off] = text[i++]; return 1; }
        };
        assertTrue(OldMcpEntries.mentions(slow));
    }

    @Test void 큰_파일도_통째로_읽지_않고_끝까지_본다() throws IOException {
        int size = 20 << 20;
        InputStream big = new InputStream() {
            int i;
            final byte[] tail = OldMcpEntries.BRIDGES[1].getBytes(StandardCharsets.US_ASCII);
            @Override public int read() {
                if (i >= size + tail.length) return -1;
                int c = i < size ? 'x' : tail[i - size];
                i++;
                return c;
            }
            @Override public int read(byte[] b, int off, int len) {
                int n = 0;
                for (int c; n < len && (c = read()) >= 0; n++) b[off + n] = (byte) c;
                return n == 0 ? -1 : n;
            }
        };
        assertTrue(OldMcpEntries.mentions(big));
    }

    @Test void 해_본_수는_판마다_센다() {
        assertEquals(0, OldMcpEntries.tries(null, 7));
        assertEquals(2, OldMcpEntries.tries("7 2", 7));
        assertEquals(0, OldMcpEntries.tries("6 3", 7), "판이 바뀌면 다시 센다");
        assertEquals(0, OldMcpEntries.tries("깨짐", 7));
        assertEquals(0, OldMcpEntries.tries("7 x", 7));
    }
}
