package io.github.gjaku1031.pocketop.catalog;

import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.update.GitHubHttp;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * {@link CatalogSource} 의 운영 adapter: GitHub REST.
 * 목록은 앱 저장소의 {@value #BRANCH} 브랜치에 있다. CI 가 main 의 목록을 확인하고 서명해 올린다 (tools/ci/ext-publish.sh, docs/adr/0042).
 * 토큰은 앱 저장소에만 쓴다 (비공개인 동안). 남의 저장소는 공개된 것이라 토큰 없이 묻는다.
 */
final class GitHubCatalog implements CatalogSource {
    static final String BRANCH = "ext-index";
    /** 목록 파일 하나의 상한. manifest 가 함께 들어 확장 하나에 수십 KB 일 수 있다 */
    private static final int MAX_FILE = 16 << 20;
    /** 판이 아닌 태그가 섞여, 가장 높은 판이 첫 장에 있다는 보장이 없다 (F-140). 천 개까지 본다 */
    private static final int PAGE = 100, TAG_PAGES = 10;

    private final String api;
    private final Repository home;
    private final GitHubHttp own, others;

    /** @param token 앱 저장소의 토큰. 없으면 null */
    GitHubCatalog(String api, Repository home, String token) {
        this.api = api;
        this.home = home;
        this.own = new GitHubHttp(api, token);
        this.others = new GitHubHttp(api, null);
    }

    @Override public String head() throws IOException {
        HttpURLConnection c = own.open(repo(home) + "/commits/" + BRANCH, "application/vnd.github.sha");
        try {
            int code = c.getResponseCode();
            // 저장소는 보이는데 브랜치가 없으면 422, 저장소가 안 보이면 404 다
            if (code == 422) throw new CatalogFailure(CatalogFailure.Reason.NOT_PUBLISHED, BRANCH + " 브랜치가 없음");
            if (code == 404) throw new CatalogFailure(CatalogFailure.Reason.TOKEN, "저장소가 보이지 않음 (404)");
            check(c, code, true);
            String sha = new String(readAll(c.getInputStream(), 1024), StandardCharsets.US_ASCII).trim();
            if (!sha.matches("[0-9a-f]{40}")) throw new CatalogFailure(CatalogFailure.Reason.SERVER, "커밋 번호가 아닌 답");
            return sha;
        } finally {
            c.disconnect();
        }
    }

    @Override public byte[] file(String commit, String name) throws IOException {
        HttpURLConnection c = follow(own, repo(home) + "/contents/" + name + "?ref=" + commit, "application/vnd.github.raw+json");
        try {
            int code = c.getResponseCode();
            if (code == 404) return null;
            check(c, code, true);
            return readAll(c.getInputStream(), MAX_FILE);
        } finally {
            c.disconnect();
        }
    }

    @Override public Map<String, String> tags(Repository repository) throws IOException {
        Map<String, String> out = new HashMap<>();
        for (int page = 1; page <= TAG_PAGES; page++) {
            JSONArray tags;
            try {
                tags = new JSONArray(new String(ask(repository, "/tags?per_page=" + PAGE + "&page=" + page, "application/vnd.github+json"), StandardCharsets.UTF_8));
                for (int i = 0; i < tags.length(); i++) out.put(tags.getJSONObject(i).getString("name"), tags.getJSONObject(i).getJSONObject("commit").getString("sha"));
            } catch (JSONException e) {
                throw new CatalogFailure(CatalogFailure.Reason.SERVER, "태그 목록이 아닌 답", e);
            }
            if (tags.length() < PAGE) break;
        }
        return out;
    }

    @Override public String tip(Repository repository) throws IOException {
        return new String(ask(repository, "/commits/HEAD", "application/vnd.github.sha"), StandardCharsets.US_ASCII).trim();
    }

    /** 사람이 넣은 주소의 저장소에 묻는다. 이름이 바뀐 저장소면 GitHub 이 새 자리로 넘겨준다 */
    private byte[] ask(Repository repository, String what, String accept) throws IOException {
        boolean mine = repository.equals(home);
        HttpURLConnection c = follow(mine ? own : others, repo(repository) + what, accept);
        try {
            int code = c.getResponseCode();
            // 409 는 커밋이 하나도 없는 저장소다
            if (code == 404 || code == 409) throw new CatalogFailure(CatalogFailure.Reason.NO_REPOSITORY, repository + what + " (" + code + ")");
            check(c, code, mine);
            return readAll(c.getInputStream(), MAX_FILE);
        } finally {
            c.disconnect();
        }
    }

    @Override public InputStream archive(Repository repository, String commit) throws IOException {
        boolean mine = repository.equals(home);
        HttpURLConnection c = follow(mine ? own : others, repo(repository) + "/tarball/" + commit, "application/vnd.github+json");
        try {
            int code = c.getResponseCode();
            if (code == 404 || code == 422) throw new CatalogFailure(CatalogFailure.Reason.GONE, repository + " 의 " + commit + " 을(를) 받을 수 없음 (" + code + ")");
            check(c, code, mine);
            return new FilterInputStream(c.getInputStream()) {
                @Override public void close() { c.disconnect(); }   // 덜 읽고 그만둘 때 나머지를 받지 않는다
            };
        } catch (IOException | RuntimeException e) {
            c.disconnect();
            throw e;
        }
    }

    private static HttpURLConnection follow(GitHubHttp http, String url, String accept) throws IOException {
        try {
            return http.follow(url, accept);
        } catch (GitHubHttp.BadRedirect e) {
            throw new CatalogFailure(CatalogFailure.Reason.SERVER, url, e);
        }
    }

    private String repo(Repository r) { return api + "repos/" + r.owner + "/" + r.name; }

    private void check(HttpURLConnection c, int code, boolean withToken) throws CatalogFailure {
        if (code == 200) return;
        @NotShown("예외의 cause") String detail = "GitHub 응답 " + code;
        if (code == 429 || (code == 403 && "0".equals(c.getHeaderField("x-ratelimit-remaining"))))
            throw new CatalogFailure(CatalogFailure.Reason.RATE_LIMITED, detail);
        // 서명된 주소의 403 은 만료라 토큰 문제가 아니다
        if (withToken && (code == 401 || code == 403) && own.onApi(c.getURL().toString())) throw new CatalogFailure(CatalogFailure.Reason.TOKEN, detail);
        throw new CatalogFailure(CatalogFailure.Reason.SERVER, detail);
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            for (int n; (n = i.read(buf)) > 0; ) {
                b.write(buf, 0, n);
                if (b.size() > max) throw new CatalogFailure(CatalogFailure.Reason.SERVER, max + " 바이트보다 큰 답");
            }
            return b.toByteArray();
        }
    }
}
