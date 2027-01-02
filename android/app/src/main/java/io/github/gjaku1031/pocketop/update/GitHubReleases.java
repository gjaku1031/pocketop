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
 * 이 공개 저장소의 GitHub Release 를 읽고 APK 를 받는다. 인증 없이 묻는다 (결정 132, ADR-0022).
 * 확인 한 번에 REST 요청은 한 번이다 (인증 없는 한도는 IP 마다 시간당 60번, 앱은 한 시간마다 확인한다).
 * APK 는 REST 가 아닌 공개 자산 주소({@link Release#apkUrl})에서 받는다. 연결은 {@link GitHubHttp}.
 */
public final class GitHubReleases {
    static final String API = GitHubHttp.API;
    /** 앱의 저장소 */
    public static final String HOME = "https://github.com/gjaku1031/pocketop";
    static final String NAME = HOME.substring("https://github.com/".length());
    static final String REPO = API + "repos/" + NAME;
    /** 개발판: 최근 릴리스 목록에서 가장 큰 번호 (prerelease 도 든다, 초안은 보이지 않는다) */
    static final String LIST = REPO + "/releases?per_page=30";
    /** 이 앱의 채널: 같은 목록을 끝까지. 옛 판의 릴리스가 쌓여도 마지막 avf-N 이 밀려나지 않는다 */
    static final String LONG_LIST = REPO + "/releases?per_page=100";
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

    private GitHubReleases() { }

    /**
     * 그 채널이 묻는 주소. 인증 없이 읽히는 공개 REST 주소다.
     *
     * @param channel 채널
     * @return 안정판이면 {@link #LATEST}, 개발판이면 {@link #LIST}, avf-N 이면 {@link #LONG_LIST}
     */
    static String url(Channel channel) {
        return switch (channel) {
            case STABLE -> LATEST;
            case DEV -> LIST;
            case AVF -> LONG_LIST;
        };
    }

    /**
     * 그 채널의 최신 릴리스를 묻는다. 망을 쓴다: 뒷 스레드에서. REST 요청은 한 번이다.
     *
     * @param channel 안정판이면 GitHub 의 latest, 그 밖에는 최근 목록의 가장 큰 번호
     * @return 최신 릴리스 (null 아님)
     * @throws UpdateFailure 묻지 못했거나 릴리스가 없다 (까닭은 {@link UpdateFailure#reason})
     */
    public static Release latest(Channel channel) throws UpdateFailure {
        HttpURLConnection c = null;
        try {
            c = GitHubHttp.open(url(channel), "application/vnd.github+json");
            int code = c.getResponseCode();
            // 안정판의 latest 는 나온 안정판이 없으면 404 다
            if (code == 404) throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, "릴리스가 없음 (404)").on(channel);
            if (code != 200) throw UpdateFailure.fromHttp(code, c.getHeaderField("x-ratelimit-remaining"));
            String body = readAll(c.getInputStream());
            if (channel != Channel.STABLE) return Release.pick(body, channel);
            // 안정판이 아직 없던 때의 개발판이 latest 로 남아 있을 수 있다
            try { return Release.parse(body, channel); } catch (UpdateFailure f) { throw f.on(channel); }
        } catch (IOException e) {
            throw UpdateFailure.fromIo(e);
        } finally {
            if (c != null) c.disconnect();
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
    public static void download(Release r, File dest, Progress progress) throws UpdateFailure {
        HttpURLConnection c = null;
        try {
            // 공개 자산 주소는 302 로 서명된 저장소 주소를 준다. REST 가 아니라 시간당 한도에 들지 않는다
            c = GitHubHttp.follow(r.apkUrl, "application/octet-stream");
            int code = c.getResponseCode();
            if (code != 200) throw UpdateFailure.fromStorage(code);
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
