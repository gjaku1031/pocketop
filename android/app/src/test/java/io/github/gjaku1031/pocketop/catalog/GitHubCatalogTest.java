package io.github.gjaku1031.pocketop.catalog;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.gjaku1031.pocketop.update.GitHubHttp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** GitHub 에 묻기 (#37): 토큰을 어디에 싣는지와 응답마다 무슨 까닭이 되는지. 서버는 이 JVM 안의 localhost */
class GitHubCatalogTest {
    private static final Repository HOME = Repository.of("https://github.com/example/pocketop"), OTHER = Repository.of("https://github.com/alice/note");
    private static final String SHA = "c".repeat(40);

    private ServerSocket server;
    /** 길 → 응답 첫 줄과 헤더. 본문은 "본문" */
    private final Map<String, String> answers = new HashMap<>();
    /** 받은 요청: "<길> <Authorization 또는 ->" */
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private String body = "본문";

    @BeforeEach void start() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket s = server.accept()) {
                    answer(s);
                } catch (IOException ignored) { }
            }
        }, "github-test-server");
        t.setDaemon(true);
        t.start();
    }

    @AfterEach void stop() throws IOException { server.close(); }

    private void answer(Socket s) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
        String path = in.readLine().split(" ")[1], token = "-";
        for (String h; (h = in.readLine()) != null && !h.isEmpty(); ) if (h.startsWith("Authorization: ")) token = h.substring(15);
        requests.add(path + " " + token);
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        s.getOutputStream().write(("HTTP/1.1 " + answers.getOrDefault(path, "404 Not Found") + "\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        s.getOutputStream().write(b);
        s.getOutputStream().flush();
    }

    private String base() { return "http://127.0.0.1:" + server.getLocalPort() + "/"; }
    private GitHubCatalog github() { return new GitHubCatalog(base(), HOME, "비밀-아님".replaceAll("[^ -~]", "x")); }

    private static void fails(CatalogFailure.Reason want, Executable e) { assertEquals(want, assertThrows(CatalogFailure.class, e).reason); }

    @Test void 토큰은_앱_저장소에만_싣는다() throws IOException {
        answers.put("/repos/example/pocketop/tarball/" + SHA, "200 OK");
        answers.put("/repos/alice/note/tarball/" + SHA, "200 OK");
        try (InputStream in = github().archive(HOME, SHA)) { assertArrayEquals(body.getBytes(StandardCharsets.UTF_8), in.readAllBytes()); }
        try (InputStream in = github().archive(OTHER, SHA)) { in.readAllBytes(); }
        assertEquals(List.of("/repos/example/pocketop/tarball/" + SHA + " Bearer xx-xx", "/repos/alice/note/tarball/" + SHA + " -"), requests);
    }

    @Test void 토큰은_API_밖의_주소에는_싣지_않는다() throws IOException {
        answers.put("/codeload/x", "200 OK");
        assertEquals(200, new GitHubHttp(base() + "api/", "abc").open(base() + "codeload/x", "*/*").getResponseCode());
        assertEquals(List.of("/codeload/x -"), requests);
    }

    @Test void 저장소가_토큰_없이_보이는지_묻는다() throws IOException {
        String repo = "/repos/example/pocketop";
        assertEquals(Boolean.FALSE, GitHubHttp.isPublic(base(), "example/pocketop"));
        answers.put(repo, "200 OK");
        assertEquals(Boolean.TRUE, GitHubHttp.isPublic(base(), "example/pocketop"));
        answers.put(repo, "403 Forbidden\r\nx-ratelimit-remaining: 0");
        assertNull(GitHubHttp.isPublic(base(), "example/pocketop"), "한도에 걸리면 모른다");
        assertEquals(Collections.nCopies(3, repo + " -"), requests);
    }

    @Test void 평문_주소로_넘기면_따라가지_않는다() {
        answers.put("/repos/example/pocketop/contents/x?ref=" + SHA, "302 Found\r\nLocation: http://192.0.2.1/x");
        fails(CatalogFailure.Reason.SERVER, () -> github().file(SHA, "x"));
    }

    @Test void 올라온_커밋을_묻는다() throws IOException {
        body = SHA;
        answers.put("/repos/example/pocketop/commits/ext-index", "200 OK");
        assertEquals(SHA, github().head());
        body = "<html>";
        fails(CatalogFailure.Reason.SERVER, () -> github().head());
    }

    @Test void 없는_파일은_null_이다() throws IOException { assertNull(github().file(SHA, "extensions/community.json")); }

    /** 태그는 이름 차례로 와서 높은 판이 뒷장에 있을 수 있다 */
    @Test void 태그는_끝_장까지_토큰_없이_읽는다() throws IOException {
        String path = "/repos/alice/note/tags?per_page=100&page=";
        body = "[" + String.join(",", Collections.nCopies(100, "{\"name\": \"v1.0.0\", \"commit\": {\"sha\": \"" + SHA + "\"}}")) + "]";
        answers.put(path + 1, "200 OK");
        fails(CatalogFailure.Reason.NO_REPOSITORY, () -> github().tags(OTHER));
        assertEquals(List.of(path + "1 -", path + "2 -"), requests);
        body = "[{\"name\": \"v1.0.0\", \"commit\": {\"sha\": \"" + SHA + "\"}}]";
        assertEquals(Map.of("v1.0.0", SHA), github().tags(OTHER));
        assertEquals(3, requests.size(), "덜 찬 장이 끝이다");
        body = "{}";
        fails(CatalogFailure.Reason.SERVER, () -> github().tags(OTHER));
    }

    @Test void 기본_브랜치의_끝을_묻는다() throws IOException {
        fails(CatalogFailure.Reason.NO_REPOSITORY, () -> github().tip(OTHER));
        answers.put("/repos/alice/note/commits/HEAD", "409 Conflict");
        fails(CatalogFailure.Reason.NO_REPOSITORY, () -> github().tip(OTHER));
        body = SHA + "\n";
        answers.put("/repos/alice/note/commits/HEAD", "200 OK");
        assertEquals(SHA, github().tip(OTHER));
    }

    @Test void 응답마다_까닭을_나눈다() {
        String head = "/repos/example/pocketop/commits/ext-index", tar = "/repos/alice/note/tarball/" + SHA;
        Map<String, CatalogFailure.Reason> want = new HashMap<>();
        want.put("422 Unprocessable Entity", CatalogFailure.Reason.NOT_PUBLISHED);
        want.put("404 Not Found", CatalogFailure.Reason.TOKEN);
        want.put("401 Unauthorized", CatalogFailure.Reason.TOKEN);
        want.put("403 Forbidden", CatalogFailure.Reason.TOKEN);
        want.put("403 Forbidden\r\nx-ratelimit-remaining: 0", CatalogFailure.Reason.RATE_LIMITED);
        want.put("429 Too Many Requests", CatalogFailure.Reason.RATE_LIMITED);
        want.put("503 Service Unavailable", CatalogFailure.Reason.SERVER);
        want.forEach((answer, reason) -> {
            answers.put(head, answer);
            fails(reason, () -> github().head());
        });
        answers.put(tar, "404 Not Found");
        fails(CatalogFailure.Reason.GONE, () -> github().archive(OTHER, SHA));
        answers.put(tar, "403 Forbidden");
        fails(CatalogFailure.Reason.SERVER, () -> github().archive(OTHER, SHA));   // 토큰을 쓰지 않았으니 토큰 탓이 아니다
    }
}
