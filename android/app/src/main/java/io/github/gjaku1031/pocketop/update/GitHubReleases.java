package io.github.gjaku1031.pocketop.update;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 이 저장소의 GitHub Release 를 읽고 APK 를 받는다 (GitHub REST).
 * 토큰은 있으면 쓴다: 비공개 저장소는 fine-grained 토큰이 있어야 보이고(ADR-0013), 공개 저장소는 토큰 없이 된다 (ADR-0022, #231).
 * 토큰은 api.github.com 에만 보낸다. 자산 다운로드가 넘겨주는 저장소 주소(objects.githubusercontent.com 등)에는
 * 서명된 주소라 토큰이 필요 없고, 실으면 오히려 거절되므로 리다이렉트를 직접 따라가며 토큰을 뺀다.
 */
public final class GitHubReleases {
    public static final String API = "https://api.github.com/";
    private static final String HOME = "https://github.com/gjaku1031/pocketop";
    static final String REPO = API + "repos/" + HOME.substring("https://github.com/".length());
    /** 개발판: 최근 릴리스 목록에서 가장 큰 번호 (초안은 쓰기 권한 토큰에만 보인다) */
    static final String LIST = REPO + "/releases?per_page=30";
    /** 안정판: GitHub 의 latest. 개발판은 prerelease 라 여기 오지 않는다 (tools/ci/release.sh) */
    static final String LATEST = REPO + "/releases/latest";
    private static final int TIMEOUT_MS = 20_000;

    public interface Progress { void percent(int p); }

    /** 응답 머리의 토큰 만료 시각 (fine-grained 토큰만 준다). 없으면 null */
    public String tokenExpiration;

    /** null 이면 토큰 없이 (공개 저장소) */
    private final String token;

    public GitHubReleases(String token) { this.token = token; }

    /** 그 채널의 최신 */
    public Release latest(Channel channel) throws UpdateFailure {
        HttpURLConnection c = null;
        try {
            c = open(channel == Channel.STABLE ? LATEST : LIST, "application/vnd.github+json", true);
            int code = c.getResponseCode();
            tokenExpiration = c.getHeaderField("github-authentication-token-expiration");
            if (code == 404) throw UpdateFailure.notFound(repoVisible(), token != null).on(channel);
            if (code != 200) throw UpdateFailure.fromHttp(code, c.getHeaderField("x-ratelimit-remaining"));
            String body = readAll(c.getInputStream());
            if (channel == Channel.DEV) return Release.pick(body);
            // 안정판이 아직 없던 때의 개발판이 latest 로 남아 있을 수 있다
            try { return Release.parse(body, channel); } catch (UpdateFailure f) { throw f.on(channel); }
        } catch (IOException e) {
            throw UpdateFailure.fromIo(e);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 목록이 404 일 때: 저장소가 보이면 릴리스가 없는 것, 안 보이면 토큰(또는 토큰 없이는) 저장소를 못 보는 것 */
    private boolean repoVisible() throws UpdateFailure, IOException {
        HttpURLConnection c = open(REPO, "application/vnd.github+json", true);
        try {
            int code = c.getResponseCode();
            if (code == 200) return true;
            if (code == 404) return false;
            throw UpdateFailure.fromHttp(code, c.getHeaderField("x-ratelimit-remaining"));
        } finally {
            c.disconnect();
        }
    }

    /** 자산을 dest 에 받는다. 크기가 릴리스에 적힌 것과 다르면 실패 */
    public void download(Release r, File dest, Progress progress) throws UpdateFailure {
        HttpURLConnection c = null;
        try {
            c = open(r.apkUrl, "application/octet-stream", true);
            boolean onApi = true;
            // 자산 API 는 302 로 서명된 저장소 주소를 준다. 거기엔 토큰 없이 간다
            for (int hops = 0; isRedirect(c.getResponseCode()); hops++) {
                String next = c.getHeaderField("Location");
                c.disconnect();
                // 받은 APK 를 설치하므로 평문으로 내려가는 주소는 따라가지 않는다 (network_security_config 도 막는다)
                if (next == null || hops >= 5 || !next.startsWith("https://")) throw new UpdateFailure(UpdateFailure.Reason.SERVER, "리다이렉트가 이상함");
                onApi = next.startsWith(API);
                c = open(next, "application/octet-stream", onApi);
            }
            int code = c.getResponseCode();
            // 저장소 주소의 403 은 서명된 주소 만료 등이라 토큰 문제로 보지 않는다 (토큰 창을 띄우지 않게)
            if (code != 200) throw onApi ? UpdateFailure.fromHttp(code, c.getHeaderField("x-ratelimit-remaining")) : UpdateFailure.fromStorage(code);
            long got = 0;
            int last = -1;
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[64 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    got += n;
                    int p = r.apkSize > 0 ? (int) (got * 100 / r.apkSize) : 0;
                    if (p != last) { last = p; progress.percent(Math.min(p, 100)); }
                }
            }
            if (got != r.apkSize) throw new UpdateFailure(UpdateFailure.Reason.NETWORK, "받다가 끊김 (" + got + "/" + r.apkSize + ")");
        } catch (IOException e) {
            throw UpdateFailure.fromIo(e);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private HttpURLConnection open(String url, String accept, boolean withToken) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Accept", accept);
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        c.setRequestProperty("User-Agent", "pocketop");
        if (withToken && token != null) c.setRequestProperty("Authorization", "Bearer " + token);
        return c;
    }

    private static boolean isRedirect(int code) { return code == 301 || code == 302 || code == 303 || code == 307 || code == 308; }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            for (int n; (n = i.read(buf)) > 0; ) b.write(buf, 0, n);
            return b.toString(StandardCharsets.UTF_8.name());
        }
    }
}
