package io.github.gjaku1031.pocketop.update;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * GitHub REST 에 묻는 연결 (업데이트). 토큰을 어디에 싣는지를 여기 한 곳에서 정한다:
 * api.github.com 에만 싣는다. 파일 받기가 넘겨주는 주소(objects.githubusercontent.com, codeload.github.com)는 그 자체에 서명이 있어
 * 토큰이 필요 없고, 실으면 오히려 거절된다. 그래서 리다이렉트를 직접 따라가며 토큰을 뺀다.
 */
public final class GitHubHttp {
    public static final String API = "https://api.github.com/";
    private static final int TIMEOUT_MS = 20_000;
    private static final int HOPS = 5;

    private final String api, token;

    /**
     * GitHub API 의 기본 주소로 만든다.
     *
     * @param token null 이면 토큰 없이 (공개 저장소)
     */
    public GitHubHttp(String token) { this(API, token); }

    /**
     * API 주소를 바꿔 만든다. 시험은 api 자리에 로컬 서버를 준다.
     *
     * @param api   API 주소의 앞 (끝이 /). 토큰은 이 주소로 가는 요청에만 싣는다
     * @param token null 이면 토큰 없이 (공개 저장소)
     */
    public GitHubHttp(String api, String token) {
        this.api = api;
        this.token = token;
    }

    /**
     * 저장소가 토큰 없이 보이는지 (공개). 망을 쓴다: 뒷 스레드에서.
     *
     * @param api  API 주소의 앞 ({@link #API})
     * @param repo "주인/이름"
     * @return 200 이면 TRUE, 404 면 FALSE. 요청 한도나 서버 오류처럼 알 수 없는 답이면 null
     * @throws IOException 연결하지 못했다
     */
    public static Boolean isPublic(String api, String repo) throws IOException {
        HttpURLConnection c = new GitHubHttp(api, null).follow(api + "repos/" + repo, "application/vnd.github+json");
        try {
            int code = c.getResponseCode();
            return code == 200 ? Boolean.TRUE : code == 404 ? Boolean.FALSE : null;
        } finally {
            c.disconnect();
        }
    }

    /**
     * 연결을 만든다 (아직 보내지 않았다). 리다이렉트는 따라가지 않는다. 시간 제한은 연결·읽기 각 20초.
     *
     * @param url    주소
     * @param accept Accept 머리
     * @return 연결. 토큰이 있고 API 주소면 Authorization 을 실었다
     * @throws IOException 주소가 이상하다
     */
    public HttpURLConnection open(String url, String accept) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Accept", accept);
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        c.setRequestProperty("User-Agent", "pocketop");
        if (token != null && onApi(url)) c.setRequestProperty("Authorization", "Bearer " + token);
        return c;
    }

    /**
     * 리다이렉트를 끝까지(다섯 번까지) 따라간 연결. 평문으로 내려가는 주소는 따라가지 않는다 (network_security_config 도 막는다).
     * API 밖으로 넘어가면 토큰을 싣지 않는다.
     *
     * @param url    처음 주소
     * @param accept Accept 머리
     * @return 마지막 연결 (응답 코드를 이미 읽었다)
     * @throws IOException 연결하지 못했거나 리다이렉트가 이상하다
     */
    public HttpURLConnection follow(String url, String accept) throws IOException {
        HttpURLConnection c = open(url, accept);
        for (int hops = 0; redirect(c.getResponseCode()); hops++) {
            String next = c.getHeaderField("Location");
            c.disconnect();
            if (next == null || hops >= HOPS || !(next.startsWith("https://") || onApi(next))) throw new BadRedirect();
            c = open(next, accept);
        }
        return c;
    }

    /**
     * 토큰을 싣는 자리인지. 아니면 403 이 토큰 문제가 아니라 서명된 주소의 만료다.
     *
     * @param url 주소
     * @return API 주소로 시작하면 true
     */
    public boolean onApi(String url) { return url.startsWith(api); }

    private static boolean redirect(int code) { return code == 301 || code == 302 || code == 303 || code == 307 || code == 308; }

    /** 따라갈 수 없는 리다이렉트 */
    public static final class BadRedirect extends IOException {
        @NotShown("부르는 쪽이 잡아 제 글로 바꾼다")
        BadRedirect() { super("리다이렉트가 이상함"); }
    }
}
