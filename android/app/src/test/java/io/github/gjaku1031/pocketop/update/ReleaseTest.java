package io.github.gjaku1031.pocketop.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

/**
 * GitHub REST `releases/latest` 응답을 Release 로 읽는다.
 * 예시 응답은 tools/ci/release.sh 가 만드는 릴리스(태그 build-N, 자산 pocketop-N.apk, 본문 versionCode·커밋 목록) 모양 그대로.
 */
class ReleaseTest {
    /** 공개 자산 주소: 인증 없이 받고 REST 의 시간당 한도에 들지 않는다 (결정 132) */
    private static final String ASSET_URL = "https://github.com/someone/pocketop/releases/download/build-42/pocketop-42.apk";

    /** release.sh publish 가 올린 릴리스의 releases/latest 응답 (필드는 실제 응답에서 쓰는 것만 남김) */
    private static String latest(String tag, String body, String assets) {
        return "{\"url\":\"https://api.github.com/repos/someone/pocketop/releases/1\","
                + "\"tag_name\":\"" + tag + "\",\"name\":\"Pocketop 42 (abc1234)\",\"draft\":false,\"prerelease\":false,"
                + "\"body\":" + org.json.JSONObject.quote(body) + ",\"assets\":" + assets + "}";
    }

    private static final String BODY = "versionCode: 42\nversionName: abc1234\n\n## 커밋 (build-40 이후)\n"
            + "- 상단바에 한/영 입력 모드 칩, 터미널 위 초록 상자 없앰 (#33) (ac8e22e)\n"
            + "- CI: main 빌드를 GitHub Release 로 올리기, versionCode = run number (#5) (1c1059a)\n";

    private static String apk(String name, String downloadUrl, long size) {
        return "{\"url\":\"https://api.github.com/repos/someone/pocketop/releases/assets/9001\",\"id\":9001,\"name\":\"" + name + "\",\"size\":" + size
                + ",\"content_type\":\"application/vnd.android.package-archive\","
                + "\"browser_download_url\":\"" + downloadUrl + "\"}";
    }

    @Test
    void CI_가_올린_릴리스에서_버전_자산_커밋_제목을_읽는다() throws UpdateFailure {
        Release r = Release.parse(latest("build-42", BODY, "[" + apk("pocketop-42.apk", ASSET_URL, 31_457_280) + "]"), Channel.DEV);

        assertEquals(42, r.versionCode);
        assertEquals("abc1234", r.versionName);
        assertEquals(ASSET_URL, r.apkUrl);
        assertEquals(31_457_280, r.apkSize);
        assertEquals(Arrays.asList(
                "상단바에 한/영 입력 모드 칩, 터미널 위 초록 상자 없앰 (#33)",
                "CI: main 빌드를 GitHub Release 로 올리기, versionCode = run number (#5)"), r.commits);
    }

    @Test
    void 다른_자산이_앞에_있어도_pocketop_N_apk_를_고른다() throws UpdateFailure {
        String other = "{\"url\":\"https://api.github.com/repos/someone/pocketop/releases/assets/1\",\"id\":1,\"name\":\"notes.txt\",\"size\":10}";
        Release r = Release.parse(latest("build-42", BODY, "[" + other + "," + apk("pocketop-42.apk", ASSET_URL, 5) + "]"), Channel.DEV);

        assertEquals(ASSET_URL, r.apkUrl);
    }

    @Test
    void 공개_자산_주소가_아니면_받지_않는다() {
        // REST 의 자산 주소(api.github.com)는 인증 없는 시간당 한도에 든다. 받는 곳은 github.com 의 releases/download 뿐이다
        for (String bad : new String[]{"https://example.com/someone/pocketop/releases/download/build-42/pocketop-42.apk",
                "https://api.github.com/repos/someone/pocketop/releases/assets/9001", "http://github.com/someone/pocketop/releases/download/build-42/pocketop-42.apk"}) {
            String evil = apk("pocketop-42.apk", bad, 5);
            UpdateFailure f = assertThrows(UpdateFailure.class, () -> Release.parse(latest("build-42", BODY, "[" + evil + "]"), Channel.DEV), bad);
            assertEquals(UpdateFailure.Reason.NO_RELEASE, f.reason);
        }
    }

    @Test
    void 자산_주소가_없는_자산은_받지_않는다() {
        String evil = "{\"url\":\"https://api.github.com/repos/someone/pocketop/releases/assets/9001\",\"name\":\"pocketop-42.apk\",\"size\":5}";
        UpdateFailure f = assertThrows(UpdateFailure.class, () -> Release.parse(latest("build-42", BODY, "[" + evil + "]"), Channel.DEV));

        assertEquals(UpdateFailure.Reason.NO_RELEASE, f.reason);
    }

    @Test
    void APK_자산이_없는_릴리스는_릴리스_없음() {
        // release.sh 가 자산 업로드 전에 끊긴 릴리스
        UpdateFailure f = assertThrows(UpdateFailure.class, () -> Release.parse(latest("build-42", BODY, "[]"), Channel.DEV));

        assertEquals(UpdateFailure.Reason.NO_RELEASE, f.reason);
    }

    // ---- 릴리스 목록에서 채널의 최신 고르기 (#231) ----

    /** releases 목록 응답의 한 줄 */
    private static String item(String tag, int code, boolean draft, boolean prerelease, boolean withApk) {
        String body = "versionCode: " + code + "\nversionName: " + (tag.startsWith("v") ? tag : "abc1234") + "\n";
        return "{\"tag_name\":\"" + tag + "\",\"draft\":" + draft + ",\"prerelease\":" + prerelease
                + ",\"body\":" + org.json.JSONObject.quote(body) + ",\"assets\":["
                + (withApk ? apk("pocketop-" + code + ".apk", ASSET_URL, 7) : "") + "]}";
    }

    private static final String LIST = "["
            + item("build-482300", 482300, false, true, true)      // 개발판 (안정판이 생긴 뒤 main 빌드는 prerelease)
            + "," + item("test-7", 482400, false, true, true)        // 브랜치 시험 릴리스: 어느 채널도 아니다
            + "," + item("v0.2.0", 482200, true, false, true)        // 초안: 아직 아니다
            + "," + item("v0.1.1", 482100, false, false, true)
            + "," + item("v0.1.0", 482000, false, false, true)
            + "," + item("build-312", 312, false, false, true)        // run number 시절의 개발판
            + "]";

    @Test
    void 개발판은_build_에서만_가장_큰_번호() throws UpdateFailure {
        Release r = Release.pick(LIST, Channel.DEV);

        assertEquals(482300, r.versionCode, "초안·시험(test-*)·안정판(v*) 은 고르지 않는다");
    }

    @Test
    void 개발판_채널은_번호가_더_큰_안정판도_받지_않는다() throws UpdateFailure {
        // release/X.Y 에서 급히 고친 안정판은 개발판보다 옛 코드다
        String list = "[" + item("v0.2.0", 482500, false, false, true) + "," + item("build-482300", 482300, false, true, true) + "]";

        assertEquals(482300, Release.pick(list, Channel.DEV).versionCode);
    }

    @Test
    void APK_가_없거나_모양이_다른_릴리스는_건너뛰고_다음을_본다() throws UpdateFailure {
        String list = "[" + item("build-490000", 490000, false, false, false) + "," + item("build-489000", 489000, false, false, true) + "]";

        assertEquals(489000, Release.pick(list, Channel.DEV).versionCode);
    }

    @Test
    void 개발판이_없으면_릴리스_없음() {
        String onlyStable = "[" + item("v0.1.0", 482300, false, false, true) + "]";
        UpdateFailure f = assertThrows(UpdateFailure.class, () -> Release.pick(onlyStable, Channel.DEV));

        assertEquals(UpdateFailure.Reason.NO_RELEASE, f.reason);
        assertTrue(f.getMessage().contains("DEV"), f.getMessage());
    }

    // ---- 안정판 (#28) ----

    @Test
    void 안정판은_태그의_번호와_본문의_versionCode_를_읽는다() throws UpdateFailure {
        String body = "versionCode: 482100\nversionName: 0.1.0\n\n## 커밋 (최근 20개)\n- 첫 커밋 (abc1234)\n";
        Release r = Release.parse(latest("v0.1.0", body, "[" + apk("pocketop-0.1.0.apk", ASSET_URL, 5) + "]"), Channel.STABLE);

        assertEquals(482100, r.versionCode);
        assertEquals("0.1.0", r.versionName);
        assertEquals("0.1.0", r.label());
    }

    @Test
    void 안정판_채널은_latest_로_남은_옛_개발판을_받지_않는다() {
        String old = latest("build-42", BODY, "[" + apk("pocketop-42.apk", ASSET_URL, 5) + "]");
        UpdateFailure f = assertThrows(UpdateFailure.class, () -> Release.parse(old, Channel.STABLE));

        assertEquals(UpdateFailure.Reason.NO_STABLE, f.on(Channel.STABLE).reason);
        assertEquals(UpdateFailure.Reason.NO_RELEASE, f.on(Channel.DEV).reason);
    }

    @Test
    void 개발판의_보일_이름에서_커밋은_뗀다() throws UpdateFailure {
        String body = "versionCode: 42\nversionName: 0.2.0-dev.42+abc1234\n";
        assertEquals("0.2.0-dev.42", Release.parse(latest("build-42", body, "[" + apk("pocketop-42.apk", ASSET_URL, 5) + "]"), Channel.DEV).label());
    }

    @Test
    void 저장된_채널이_없거나_모르는_값이면_안정판() {
        assertEquals(Channel.DEV, Channel.of("dev"));
        assertEquals(Channel.STABLE, Channel.of("stable"));
        assertEquals(Channel.STABLE, Channel.of(null));
    }

    // ---- avf-N ----

    /** tools/ci/release.sh 가 avf 의 태그에서 올리는 모양 */
    private static String avf(int n, int code, String body) {
        return "{\"tag_name\":\"avf-" + n + "\",\"draft\":false,\"prerelease\":true,\"body\":" + org.json.JSONObject.quote("versionCode: " + code + "\n" + body)
                + ",\"assets\":[" + apk("pocketop-avf-" + n + ".apk", ASSET_URL, 7) + "]}";
    }

    private static String avf(int n, int code) { return avf(n, code, "versionName: 0.7.2-avf." + n + "\noldestDisk: 3\n"); }

    @Test
    void 지금_판과_avf_판은_서로의_릴리스를_고르지_않는다() throws UpdateFailure {
        String both = "[" + avf(2, 520000) + "," + item("build-510000", 510000, false, true, true) + "," + avf(1, 500000) + "," + item("v0.7.1", 530000, false, false, true) + "]";

        assertEquals(510000, Release.pick(both, Channel.DEV).versionCode, "번호가 더 커도 avf 의 것은 아니다");
        Release r = Release.pick(both, Channel.AVF);
        assertEquals(520000, r.versionCode);
        assertEquals("0.7.2-avf.2", r.label());
        assertEquals(3, r.oldestDisk);
        assertThrows(UpdateFailure.class, () -> Release.parse(avf(2, 520000), Channel.STABLE));
        assertThrows(UpdateFailure.class, () -> Release.pick("[" + avf(2, 520000) + "]", Channel.DEV));
        assertThrows(UpdateFailure.class, () -> Release.pick("[" + item("build-510000", 510000, false, true, true) + "," + item("v0.7.1", 530000, false, false, true) + "]", Channel.AVF));
    }

    @Test
    void 이어_쓰는_디스크의_꼴이_적히지_않은_avf_판은_건너뛴다() throws UpdateFailure {
        String list = "[" + avf(3, 530000, "versionName: 0.7.2-avf.3\n") + "," + avf(2, 520000) + "]";

        assertEquals(520000, Release.pick(list, Channel.AVF).versionCode);
    }
}
