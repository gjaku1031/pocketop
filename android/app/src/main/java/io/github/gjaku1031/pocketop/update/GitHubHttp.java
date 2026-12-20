package io.github.gjaku1031.pocketop.update;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * GitHub 에 묻는 연결 (업데이트). 저장소가 공개라 인증 머리를 싣지 않는다 (결정 132).
 * 인증 없는 GitHub REST 는 IP 마다 시간당 60번까지다: 확인 한 번에 한 번만 묻고({@link GitHubReleases}),
 * APK 는 REST 가 아닌 공개 자산 주소(github.com 의 releases/download)에서 받아 그 수에 들지 않게 한다.
 * 자산 주소는 서명된 저장소 주소로 넘겨주므로 리다이렉트를 직접 따라간다.
 */
public final class GitHubHttp {
    public static final String API = "https://api.github.com/";
    private static final int TIMEOUT_MS = 20_000;
    private static final int HOPS = 5;

    private GitHubHttp() { }

    /**
     * 연결을 만든다 (아직 보내지 않았다). 리다이렉트는 따라가지 않는다. 시간 제한은 연결·읽기 각 20초. 인증 머리는 없다.
     *
     * @param url    주소
     * @param accept Accept 머리
     * @return 연결
     * @throws IOException 주소가 이상하다
     */
    public static HttpURLConnection open(String url, String accept) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Accept", accept);
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        c.setRequestProperty("User-Agent", "pocketop");
        return c;
    }

    /**
     * 리다이렉트를 끝까지(다섯 번까지) 따라간 연결. https 가 아닌 주소로는 따라가지 않는다 (network_security_config 도 막는다).
     *
     * @param url    처음 주소
     * @param accept Accept 머리
     * @return 마지막 연결 (응답 코드를 이미 읽었다)
     * @throws IOException 연결하지 못했거나 리다이렉트가 이상하다
     */
    public static HttpURLConnection follow(String url, String accept) throws IOException {
        HttpURLConnection c = open(url, accept);
        for (int hops = 0; redirect(c.getResponseCode()); hops++) {
            String next = c.getHeaderField("Location");
            c.disconnect();
            if (next == null || hops >= HOPS || !next.startsWith("https://")) throw new BadRedirect();
            c = open(next, accept);
        }
        return c;
    }

    private static boolean redirect(int code) { return code == 301 || code == 302 || code == 303 || code == 307 || code == 308; }

    /** 따라갈 수 없는 리다이렉트 */
    public static final class BadRedirect extends IOException {
        @NotShown("부르는 쪽이 잡아 제 글로 바꾼다")
        BadRedirect() { super("리다이렉트가 이상함"); }
    }
}
