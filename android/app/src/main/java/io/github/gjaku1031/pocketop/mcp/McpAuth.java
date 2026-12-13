package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.guest.GuestCaller;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.function.Predicate;

/**
 * MCP 소켓의 첫 줄 (ADR-0048). 다리 {@code deck-mcp} 가 {@code deck-mcp 1 <토큰>} 을 보내고 {@value #OK} 를 받은 뒤에야 JSON-RPC 가 오간다.
 * 토큰은 앱이 뜰 때마다 새로 짓고 소켓 옆의 파일로 준다. 같은 uid 의 확장은 그 파일을 읽거나 다리를 그대로 부를 수 있으므로,
 * 토큰이 맞아도 확장이 띄운 프로그램이면 받지 않는다. 다만 허락받은 공식 터미널 안에서 사람이 띄운 것은 받는다 (#148). 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
final class McpAuth {
    /** 붙은 프로그램을 띄운 확장들 */
    interface Callers { GuestCaller.Callers get() throws IOException; }

    static final String OK = "ok", EXTENSION = "no extension";
    private static final String HELLO = "deck-mcp 1 ";
    /** 첫 줄이 다리의 것이 아니다: 소켓에 바로 JSON-RPC 를 보낸 프로그램도 읽을 수 있는 답 */
    static final String NO_TOKEN = "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32001,\"message\":\"Not authorized. Use /usr/local/bin/deck-mcp\"}}";

    /** @param unknown 누가 띄웠는지 읽지 못했으면 그 까닭. 받기는 했다 */
    record Answer(String line, IOException unknown) {
        boolean ok() { return line.equals(OK); }
    }

    private final String token;
    private final Predicate<GuestCaller.Callers> granted;

    /** @param granted 확장이 띄운 것이지만 써도 되나 (사람이 설치할 때 허락했다) */
    McpAuth(Predicate<GuestCaller.Callers> granted) {
        this.granted = granted;
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 0xff));
        token = s.toString();
    }

    /** 앱의 uid 만 읽는 파일로. 소켓을 열기 전에 부른다: 붙은 다리는 늘 이 프로세스의 토큰을 읽는다 */
    void write(File file) throws IOException {
        Path tmp = new File(file.getPath() + ".new").toPath();
        Files.deleteIfExists(tmp);
        Files.createFile(tmp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.write(tmp, (token + "\n").getBytes(StandardCharsets.US_ASCII));
        Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    Answer check(String first, Callers callers) {
        byte[] want = (HELLO + token).getBytes(StandardCharsets.UTF_8);
        if (first == null || !MessageDigest.isEqual(want, first.getBytes(StandardCharsets.UTF_8))) return new Answer(NO_TOKEN, null);
        try {
            GuestCaller.Callers by = callers.get();
            return new Answer(by.extensions().isEmpty() || granted.test(by) ? OK : EXTENSION, null);
        } catch (IOException e) {
            // 토큰은 맞았다. 환경을 못 읽는 폰이 있으면 사람의 Claude 까지 끊기므로 받는다
            return new Answer(OK, e);
        }
    }
}
