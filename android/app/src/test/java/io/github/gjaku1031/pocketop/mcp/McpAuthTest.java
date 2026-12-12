package io.github.gjaku1031.pocketop.mcp;

import static org.junit.jupiter.api.Assertions.*;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

/** MCP 소켓의 첫 줄 (ADR-0048) */
class McpAuthTest {
    @TempDir File dir;
    private final McpAuth auth = new McpAuth();

    private String token() throws IOException {
        File f = new File(dir, "mcp.token");
        auth.write(f);
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())));
        return Files.readString(f.toPath()).trim();
    }

    @Test void 다리는_붙는다() throws IOException {
        assertTrue(auth.check("deck-mcp 1 " + token(), List::of).ok());
        assertTrue(auth.check("deck-mcp 1 " + token(), List::of).ok(), "다시 써도 같은 토큰");
    }

    @Test void 토큰_없이_바로_부르면_거절한다() throws Exception {
        for (String first : new String[] {null, "", "deck-mcp 1 ", "deck-mcp 1 " + "0".repeat(64), token(), "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"}) {
            McpAuth.Answer a = auth.check(first, () -> fail("토큰이 틀리면 보지 않는다"));
            assertFalse(a.ok());
            assertEquals(-32001, new JSONObject(a.line()).getJSONObject("error").getInt("code"));
        }
    }

    @Test void 지난_프로세스의_토큰은_쓰지_못한다() throws IOException {
        assertFalse(new McpAuth().check("deck-mcp 1 " + token(), List::of).ok());
    }

    @Test void 확장이_띄운_것이면_토큰이_맞아도_거절한다() throws IOException {
        assertEquals(McpAuth.EXTENSION, auth.check("deck-mcp 1 " + token(), () -> List.of("example.a")).line());
    }

    @Test void 누가_띄웠는지_못_읽으면_받고_알린다() throws IOException {
        McpAuth.Answer a = auth.check("deck-mcp 1 " + token(), () -> { throw new IOException("막힘"); });
        assertTrue(a.ok());
        assertNotNull(a.unknown());
    }
}
