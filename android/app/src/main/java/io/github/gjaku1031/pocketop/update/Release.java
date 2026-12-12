package io.github.gjaku1031.pocketop.update;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GitHub Release 하나. tools/ci/release.sh 가 만드는 모양을 읽는다:
 * 태그 build-N (main 빌드 = 개발판), 자산 deck-N.apk,
 * 본문 첫 줄 "versionCode: N", 둘째 줄 "versionName: 해시", 이어서 "- 커밋 제목 (해시)" 목록.
 * N 은 versionCode (CI 빌드 시각, tools/ci/version-code.sh). 안정판(v&lt;판&gt;) 채널은 #303 에서 없앴다: 다른 태그는 읽지 않는다.
 */
public final class Release {
    public final int versionCode;
    public final String versionName;
    /** 자산 API 주소 (Accept: application/octet-stream 으로 받는다) */
    public final String apkUrl;
    public final long apkSize;
    /** 이전 릴리스 이후 커밋 제목 (새 것이 앞) */
    public final List<String> commits;
    private Release(int versionCode, String versionName, String apkUrl, long apkSize, List<String> commits) {
        this.versionCode = versionCode;
        this.versionName = versionName;
        this.apkUrl = apkUrl;
        this.apkSize = apkSize;
        this.commits = Collections.unmodifiableList(commits);
    }

    private static final Pattern TAG = Pattern.compile("build-(\\d+)");
    private static final Pattern NAME_LINE = Pattern.compile("(?m)^versionName:\\s*(\\S+)\\s*$");
    private static final Pattern COMMIT_LINE = Pattern.compile("(?m)^- (.+) \\([0-9a-f]{7,40}\\)\\s*$");

    /** 릴리스 하나의 응답 JSON 을 읽는다. 모양이 다르면 {@link UpdateFailure.Reason#NO_RELEASE}. */
    public static Release parse(String json) throws UpdateFailure {
        try {
            return parse(new JSONObject(json));
        } catch (JSONException e) {
            throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, "릴리스 응답을 읽지 못함", e);
        }
    }

    /**
     * releases 목록 응답에서 build-* 의 가장 큰 번호 (#231, {@link GitHubReleases#latest}). 초안·시험 릴리스(test-*)·옛 안정판(v*)·
     * 모양이 다른 릴리스는 건너뛴다. 안정판(release 빌드)을 받지 않는 까닭: 개발 빌드만 쓴다 (#303, 디버그 인텐트가 있어야 VM 이 고친다).
     */
    public static Release pick(String listJson) throws UpdateFailure {
        JSONArray list;
        try {
            list = new JSONArray(listJson);
        } catch (JSONException e) {
            throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, "릴리스 목록을 읽지 못함", e);
        }
        Release best = null;
        int skipped = 0;
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null || o.optBoolean("draft")) continue;
            Release r;
            try { r = parse(o); } catch (UpdateFailure f) { skipped++; continue; }
            if (best == null || r.versionCode > best.versionCode) best = r;
        }
        if (best == null) throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE,
                "개발판 릴리스가 없음" + (skipped > 0 ? " (읽지 못한 릴리스 " + skipped + "개)" : ""));
        return best;
    }

    private static Release parse(JSONObject o) throws UpdateFailure {
        try {
            String tagName = o.getString("tag_name");
            String body = o.optString("body", "");
            Matcher tag = TAG.matcher(tagName);
            if (!tag.matches()) throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, "태그가 build-N 이 아님: " + tagName);
            int code = Integer.parseInt(tag.group(1));
            Matcher name = NAME_LINE.matcher(body);
            String versionName = name.find() ? name.group(1) : "";
            List<String> commits = new ArrayList<>();
            Matcher c = COMMIT_LINE.matcher(body);
            while (c.find()) commits.add(c.group(1));
            JSONArray assets = o.getJSONArray("assets");
            String want = "deck-" + code + ".apk";
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                if (!want.equals(a.optString("name"))) continue;
                String url = a.getString("url");
                // 이 주소에는 토큰을 실어 보낸다: GitHub API 가 아니면 받지 않는다 (ADR-0013)
                if (!url.startsWith(GitHubReleases.API)) throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, "자산 주소가 GitHub API 가 아님");
                return new Release(code, versionName, url, a.getLong("size"), commits);
            }
            throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, "릴리스에 " + want + " 이 없음");
        } catch (JSONException | NumberFormatException e) {
            throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, "릴리스 응답을 읽지 못함", e);
        }
    }
}
