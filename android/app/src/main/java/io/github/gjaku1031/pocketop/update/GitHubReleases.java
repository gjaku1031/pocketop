package io.github.gjaku1031.pocketop.update;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;

/**
 * 이 저장소의 GitHub Release 를 읽고 APK 를 받는다 (GitHub REST).
 * 토큰은 있으면 쓴다: 비공개 저장소는 fine-grained 토큰이 있어야 보이고(ADR-0013), 공개 저장소는 토큰 없이 된다 (ADR-0022).
 * 연결과 토큰을 싣는 자리는 {@link GitHubHttp} 가 정한다.
 */
public final class GitHubReleases {
    static final String API = GitHubHttp.API;
    /** 앱의 저장소 */
    public static final String HOME = "https://github.com/gjaku1031/pocketop";
    static final String NAME = HOME.substring("https://github.com/".length());
    static final String REPO = API + "repos/" + NAME;
    /** 개발판: 최근 릴리스 목록에서 가장 큰 번호 (초안은 쓰기 권한 토큰에만 보인다) */
    static final String LIST = REPO + "/releases?per_page=30";
    /** 안정판: GitHub 의 latest. 개발판은 prerelease 라 여기 오지 않는다 (tools/ci/release.sh) */
    static final String LATEST = REPO + "/releases/latest";

    /** 받는 진행을 받는 쪽 (받는 뒷 스레드에서 불린다) */
    public interface Progress {
        /**
         * 받은 만큼.
         *
         * @param p 0~100 (%)
         */
        void percent(int p);
    }

    /** 응답 머리의 토큰 만료 시각 (fine-grained 토큰만 준다). 없으면 null */
    public String tokenExpiration;

    /** null 이면 토큰 없이 (공개 저장소) */
    private final String token;
    private final GitHubHttp http;

    /**
     * 읽는 쪽을 만든다.
     *
     * @param token fine-grained 토큰. null 이면 토큰 없이 (공개 저장소)
     */
    public GitHubReleases(String token) {
        this.token = token;
        this.http = new GitHubHttp(token);
    }

    /**
     * 그 채널의 최신 릴리스를 묻는다. 망을 쓴다: 뒷 스레드에서. 응답 머리의 토큰 만료를 {@link #tokenExpiration} 에 적는다.
     *
     * @param channel 안정판이면 GitHub 의 latest, 개발판이면 최근 목록의 가장 큰 번호
     * @return 최신 릴리스 (null 아님)
     * @throws UpdateFailure 묻지 못했거나 릴리스가 없다 (까닭은 {@link UpdateFailure#reason})
     */
    public Release latest(Channel channel) throws UpdateFailure {
        HttpURLConnection c = null;
        try {
            c = http.open(channel == Channel.STABLE ? LATEST : LIST, "application/vnd.github+json");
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
        HttpURLConnection c = http.open(REPO, "application/vnd.github+json");
        try {
            int code = c.getResponseCode();
            if (code == 200) return true;
            if (code == 404) return false;
            throw UpdateFailure.fromHttp(code, c.getHeaderField("x-ratelimit-remaining"));
        } finally {
            c.disconnect();
        }
    }

    /**
     * 자산을 dest 에 받는다. 크기가 릴리스에 적힌 것과 다르면 실패. 망을 쓴다: 뒷 스레드에서.
     *
     * @param r        받을 릴리스
     * @param dest     쓸 파일 (덮어쓴다)
     * @param progress 진행을 받을 곳
     * @throws UpdateFailure 받지 못했다
     */
    public void download(Release r, File dest, Progress progress) throws UpdateFailure {
        HttpURLConnection c = null;
        try {
            // 자산 API 는 302 로 서명된 저장소 주소를 준다. 거기엔 토큰 없이 간다
            c = http.follow(r.apkUrl, "application/octet-stream");
            int code = c.getResponseCode();
            // 저장소 주소의 403 은 서명된 주소 만료 등이라 토큰 문제로 보지 않는다 (토큰 창을 띄우지 않게)
            if (code != 200) throw http.onApi(c.getURL().toString()) ? UpdateFailure.fromHttp(code, c.getHeaderField("x-ratelimit-remaining")) : UpdateFailure.fromStorage(code);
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
        } catch (GitHubHttp.BadRedirect e) {
            throw new UpdateFailure(UpdateFailure.Reason.SERVER, "리다이렉트가 이상함", e);
        } catch (IOException e) {
            throw UpdateFailure.fromIo(e);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            for (int n; (n = i.read(buf)) > 0; ) b.write(buf, 0, n);
            return b.toString(StandardCharsets.UTF_8.name());
        }
    }
}
