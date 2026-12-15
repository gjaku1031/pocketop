package io.github.gjaku1031.pocketop.mcp;

import static org.junit.jupiter.api.Assertions.*;

import io.github.gjaku1031.pocketop.guest.GuestCaller;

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
    private final McpAuth auth = new McpAuth(by -> by.terminal() != null && by.terminal().extension().equals("terminal"),
            by -> by.terminal() == null && by.extensions().equals(List.of("ssh")));

    private String token() throws IOException {
        File f = new File(dir, "mcp.token");
        auth.write(f);
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())));
        return Files.readString(f.toPath()).trim();
    }

    @Test void 다리는_붙는다() throws IOException {
        assertTrue(auth.check("pocketop-mcp 1 " + token(), () -> by(null)).ok());
        assertTrue(auth.check("pocketop-mcp 1 " + token(), () -> by(null)).ok(), "다시 써도 같은 토큰");
    }

    @Test void 토큰_없이_바로_부르면_거절한다() throws Exception {
        for (String first : new String[] {null, "", "pocketop-mcp 1 ", "pocketop-mcp 1 " + "0".repeat(64), token(), "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"}) {
            McpAuth.Answer a = auth.check(first, () -> fail("토큰이 틀리면 보지 않는다"));
            assertFalse(a.ok());
            assertEquals(-32001, new JSONObject(a.line()).getJSONObject("error").getInt("code"));
        }
    }

    @Test void 지난_프로세스의_토큰은_쓰지_못한다() throws IOException {
        assertFalse(new McpAuth(by -> true, by -> true).check("pocketop-mcp 1 " + token(), () -> by(null)).ok());
    }

    @Test void 확장이_띄운_것이면_토큰이_맞아도_거절한다() throws IOException {
        assertEquals(McpAuth.EXTENSION, auth.check("pocketop-mcp 1 " + token(), () -> by(null, "example.a")).line());
    }

    @Test void 누가_띄웠는지_못_읽으면_받고_알린다() throws IOException {
        McpAuth.Answer a = auth.check("pocketop-mcp 1 " + token(), () -> { throw new IOException("막힘"); });
        assertTrue(a.ok());
        assertNotNull(a.unknown());
    }

    private static GuestCaller.Callers by(String terminal, String... extensions) { return new GuestCaller.Callers(List.of(extensions), terminal == null ? null : new GuestCaller.Terminal(terminal, List.of()), true); }

    @Test void 허락받은_터미널_안에서_띄운_것만_붙는다() throws IOException {
        String hello = "pocketop-mcp 1 " + token();
        assertTrue(auth.check(hello, () -> by("terminal", "terminal")).ok());
        assertEquals(McpAuth.EXTENSION, auth.check(hello, () -> by(null, "terminal")).line(), "그 확장의 서비스");
        assertEquals(McpAuth.EXTENSION, auth.check(hello, () -> by("example.a", "example.a")).line(), "허락받지 않은 확장의 터미널");
        assertEquals(McpAuth.NO_TOKEN, auth.check("pocketop-mcp 1 x", () -> by("terminal", "terminal")).line());
    }

    @Test void 서버의_에이전트는_허락받은_확장의_중계로만_붙는다() throws IOException {
        String hello = "pocketop-mcp 1 " + token() + " server dev-1";
        McpAuth.Answer a = auth.check(hello, () -> by(null, "ssh"));
        assertTrue(a.ok());
        assertEquals("dev-1", a.server());
        assertNull(auth.check("pocketop-mcp 1 " + token(), () -> by(null)).server(), "우분투의 Claude 는 서버가 아니다");
        assertEquals(McpAuth.EXTENSION, auth.check(hello, () -> by(null)).line(), "사람의 프로그램이 서버 이름을 댐");
        assertEquals(McpAuth.EXTENSION, auth.check(hello, () -> by(null, "example.a")).line(), "허락받지 않은 확장");
        assertEquals(McpAuth.EXTENSION, auth.check(hello, () -> by("terminal", "terminal")).line(), "터미널의 허락으로는 서버를 대지 못한다");
        assertEquals(McpAuth.EXTENSION, auth.check("pocketop-mcp 1 " + token(), () -> by(null, "ssh")).line(), "그 확장도 서버 이름 없이는 거절");
        McpAuth.Answer unread = auth.check(hello, () -> { throw new IOException("막힘"); });
        assertFalse(unread.ok(), "조상을 못 읽으면 받지 않는다");
        for (String bad : new String[] {" server ", " server -x", " server a b", " server " + "a".repeat(65), " servers dev", "x"})
            assertEquals(McpAuth.NO_TOKEN, auth.check("pocketop-mcp 1 " + token() + bad, () -> by(null, "ssh")).line(), bad);
        assertEquals(McpAuth.NO_TOKEN, auth.check("pocketop-mcp 1 " + "0".repeat(64) + " server dev", () -> fail("토큰이 틀리면 보지 않는다")).line());
    }
}
