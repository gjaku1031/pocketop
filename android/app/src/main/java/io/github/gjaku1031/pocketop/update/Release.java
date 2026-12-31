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
 * 개발판은 태그 build-N 과 자산 pocketop-N.apk, 안정판은 태그 vX.Y.Z 와 자산 pocketop-X.Y.Z.apk, avf 판은 태그 avf-N 과 자산
 * pocketop-avf-N.apk ({@link Channel}). 본문 첫 줄 "versionCode: N", 둘째 줄 "versionName: 이름", avf 판은 그다음 줄 "oldestDisk: N",
 * 이어서 "- 커밋 제목 (해시)" 목록.
 */
public final class Release {
    public final int versionCode;
    public final String versionName;
    /** 공개 자산 주소 (github.com/…/releases/download/…, 인증 없이 받는다) */
    public final String apkUrl;
    public final long apkSize;
    /** 이전 릴리스 이후 커밋 제목 (새 것이 앞) */
    public final List<String> commits;
    /** 이 판이 이어 쓸 수 있는 가장 옛 디스크의 꼴 ({@link Updater#only}). 우분투의 디스크가 없는 지금 판은 0 */
    public final int oldestDisk;

    private Release(int versionCode, String versionName, int oldestDisk, String apkUrl, long apkSize, List<String> commits) {
        this.versionCode = versionCode;
        this.versionName = versionName;
        this.oldestDisk = oldestDisk;
        this.apkUrl = apkUrl;
        this.apkSize = apkSize;
        this.commits = Collections.unmodifiableList(commits);
    }

    private static final Pattern CODE_LINE = Pattern.compile("(?m)^versionCode:\\s*(\\d+)\\s*$");
    private static final Pattern NAME_LINE = Pattern.compile("(?m)^versionName:\\s*(\\S+)\\s*$");
    private static final Pattern DISK_LINE = Pattern.compile("(?m)^oldestDisk:\\s*(\\d+)\\s*$");
    private static final Pattern COMMIT_LINE = Pattern.compile("(?m)^- (.+) \\([0-9a-f]{7,40}\\)\\s*$");

    /**
     * 사람에게 보일 판.
     *
     * @return 이름에서 커밋을 뗀 것 (0.1.0, 0.1.0-dev.481234). 옛 개발판은 이름이 커밋뿐이라 versionCode
     */
    public String label() {
        return versionName.matches("\\d+\\.\\d+\\.\\d+(-.*)?") ? versionName.replaceFirst("\\+.*", "") : String.valueOf(versionCode);
    }

    /**
     * 릴리스 하나의 응답 JSON 을 읽는다.
     *
     * @param json    GitHub releases API 의 릴리스 하나
     * @param channel 이 채널의 태그·자산 모양이어야 한다
     * @return 읽은 릴리스
     * @throws UpdateFailure 그 채널의 것이 아니거나 모양이 다르면 {@link UpdateFailure.Reason#NO_RELEASE}
     */
    public static Release parse(String json, Channel channel) throws UpdateFailure {
        try {
            return parse(new JSONObject(json), channel);
        } catch (JSONException e) {
            throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, "릴리스 응답을 읽지 못함", e);
        }
    }

    /**
     * releases 목록 응답에서 그 채널의 가장 큰 번호 ({@link GitHubReleases#latest}). 초안·시험 릴리스(test-*)·다른 채널·
     * 모양이 다른 릴리스는 건너뛴다.
     *
     * @param listJson GitHub releases 목록 응답
     * @param channel  목록에서 고르는 채널
     * @return 그 채널에서 versionCode 가 가장 큰 것
     * @throws UpdateFailure 목록을 읽지 못했거나 그 채널의 것이 하나도 없다 ({@link UpdateFailure.Reason#NO_RELEASE})
     */
    public static Release pick(String listJson, Channel channel) throws UpdateFailure {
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
            try { r = parse(o, channel); } catch (UpdateFailure f) { skipped++; continue; }
            if (best == null || r.versionCode > best.versionCode) best = r;
        }
        if (best == null) throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE,
                channel + " 의 릴리스가 없음" + (skipped > 0 ? " (읽지 못한 릴리스 " + skipped + "개)" : ""));
        return best;
    }

    private static Release parse(JSONObject o, Channel channel) throws UpdateFailure {
        try {
            String tagName = o.getString("tag_name");
            String body = o.optString("body", "");
            if (!channel.tag.matcher(tagName).matches()) throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, channel + " 의 태그가 아님: " + tagName);
            boolean stable = channel == Channel.STABLE;
            int code = channel == Channel.DEV ? Integer.parseInt(tagName.substring("build-".length())) : number(CODE_LINE, body, tagName);
            // 적히지 않은 avf 판은 받지 않는다: 깔면 우분투를 잃는지 물을 수 없다
            int oldestDisk = channel == Channel.AVF ? number(DISK_LINE, body, tagName) : 0;
            Matcher name = NAME_LINE.matcher(body);
            String versionName = stable ? tagName.substring(1) : name.find() ? name.group(1) : "";
            List<String> commits = new ArrayList<>();
            Matcher c = COMMIT_LINE.matcher(body);
            while (c.find()) commits.add(c.group(1));
            JSONArray assets = o.getJSONArray("assets");
            String want = "pocketop-" + (stable ? versionName : channel == Channel.AVF ? tagName : String.valueOf(code)) + ".apk";
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                if (!want.equals(a.optString("name"))) continue;
                // REST 의 자산 주소(url)가 아니라 공개 자산 주소: 인증 없는 시간당 한도에 들지 않는다 (결정 132)
                String url = a.getString("browser_download_url");
                if (!publicAsset(url)) throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, "자산 주소가 GitHub 의 releases/download 가 아님");
                return new Release(code, versionName, oldestDisk, url, a.getLong("size"), commits);
            }
            throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, "릴리스에 " + want + " 이 없음");
        } catch (JSONException | NumberFormatException e) {
            throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, "릴리스 응답을 읽지 못함", e);
        }
    }

    private static int number(Pattern line, String body, String tagName) throws UpdateFailure {
        Matcher m = line.matcher(body);
        if (!m.find()) throw new UpdateFailure(UpdateFailure.Reason.NO_RELEASE, tagName + " 의 본문에 줄이 없음: " + line);
        return Integer.parseInt(m.group(1));
    }

    /**
     * GitHub 의 공개 자산 주소인지 (https://github.com/주인/이름/releases/download/…). 다른 곳에서는 받지 않는다.
     *
     * @param url 릴리스 응답의 browser_download_url
     * @return 그렇다면 true
     */
    static boolean publicAsset(String url) {
        return url.startsWith("https://github.com/") && url.indexOf("/releases/download/") > "https://github.com/".length();
    }
}
