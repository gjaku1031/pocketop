package io.github.gjaku1031.pocketop.update;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 확인 결과를 업데이트 타일 상태로: 새 버전인지, 타일에 무엇을 보여 줄지 */
class UpdateStateTest {

    private static Release release(int code, String... commits) throws UpdateFailure {
        StringBuilder body = new StringBuilder("versionCode: " + code + "\nversionName: abc1234\n\n## 커밋 (최근 20개)\n");
        for (String c : commits) body.append("- ").append(c).append(" (abc1234)\n");
        return Release.parse("{\"tag_name\":\"build-" + code + "\",\"body\":" + org.json.JSONObject.quote(body.toString())
                + ",\"assets\":[{\"name\":\"pocketop-" + code + ".apk\",\"size\":1,"
                + "\"url\":\"https://api.github.com/repos/someone/pocketop/releases/assets/1\"}]}", Channel.DEV);
    }

    @Test
    void 설치된_것보다_번호가_크면_새_버전() throws UpdateFailure {
        assertEquals(UpdateState.Phase.AVAILABLE, UpdateState.checked(41, release(42)).phase);
    }

    @Test
    void 같은_번호면_최신() throws UpdateFailure {
        assertEquals(UpdateState.Phase.LATEST, UpdateState.checked(42, release(42)).phase);
    }

    @Test
    void PR_빌드가_더_큰_번호로_깔려_있으면_최신() throws UpdateFailure {
        // PR 빌드와 main 빌드는 같은 시계로 센다 (#5·#231 빌드 시각): PR 빌드 50 위에 main 릴리스 48 을 깔면 내려간다
        assertEquals(UpdateState.Phase.LATEST, UpdateState.checked(50, release(48)).phase);
    }

    // ---- 주기 확인이 실패해도 알던 새 버전·받아 둔 APK 를 잃지 않는다 ----
    private static final UpdateFailure OFFLINE = new UpdateFailure(UpdateFailure.Reason.NETWORK, "UnknownHostException");

    @Test
    void 새_버전을_알던_중_확인이_실패하면_새_버전은_그대로_두고_실패를_따로_보인다() throws UpdateFailure {
        UpdateState s = UpdateState.checked(41, release(42)).checking().checkFailed(OFFLINE);

        assertEquals(UpdateState.Phase.AVAILABLE, s.phase);
        assertEquals(42, s.release.versionCode);
        UpdateState.Tile t = s.tile(NO_EXPIRY, BY_POCKETOP);
        assertEquals(1, t.badge);
        assertEquals("네트워크 안 됨", t.sub);
        assertEquals(true, t.warn);
    }

    @Test
    void 받아_둔_뒤_확인이_실패해도_설치_대기는_그대로() throws UpdateFailure {
        UpdateState s = UpdateState.ready(release(42)).checking().checkFailed(OFFLINE);

        assertEquals(UpdateState.Phase.READY, s.phase);
    }

    @Test
    void 처음_확인이_실패하면_실패() {
        UpdateState s = UpdateState.IDLE.checking().checkFailed(OFFLINE);

        assertEquals(UpdateState.Phase.FAILED, s.phase);
        assertEquals("네트워크 안 됨", s.tile(NO_EXPIRY, BY_POCKETOP).sub);
    }

    @Test
    void 확인이_다시_되면_실패_표시는_사라진다() throws UpdateFailure {
        UpdateState failed = UpdateState.checked(41, release(42)).checkFailed(OFFLINE);

        UpdateState s = failed.checking().checkSucceeded(41, release(42), false);

        assertEquals(UpdateState.Phase.AVAILABLE, s.phase);
        assertEquals(false, s.tile(NO_EXPIRY, BY_POCKETOP).warn);
    }

    @Test
    void 받아_둔_것과_같은_번호를_다시_확인하면_설치_대기() throws UpdateFailure {
        UpdateState s = UpdateState.ready(release(42)).checking().checkSucceeded(41, release(42), true);

        assertEquals(UpdateState.Phase.READY, s.phase);
    }

    @Test
    void 받아_둔_것보다_새_릴리스가_나오면_새_버전() throws UpdateFailure {
        UpdateState s = UpdateState.ready(release(42)).checking().checkSucceeded(41, release(43), true);

        assertEquals(UpdateState.Phase.AVAILABLE, s.phase);
        assertEquals(43, s.release.versionCode);
    }

    // ---- 타일 글자 ----
    private static final Long NO_EXPIRY = null;
    private static final boolean BY_POCKETOP = false, DEV_BUILD = true;

    @Test
    void 새_버전이면_배지와_번호_첫_커밋_제목() throws UpdateFailure {
        UpdateState.Tile t = UpdateState.checked(41, release(42, "상단바에 한/영 칩 (#33)", "CI 릴리스 (#5)")).tile(NO_EXPIRY, BY_POCKETOP);

        assertEquals(1, t.badge);
        assertEquals("새 버전 42", t.label);
        assertEquals("상단바에 한/영 칩 (#33)", t.sub);
    }

    @Test
    void 커밋_제목이_길면_줄여서_보여_준다() throws UpdateFailure {
        UpdateState.Tile t = UpdateState.checked(41, release(42, "CI: main 빌드를 GitHub Release 로 올리기, versionCode = run number (#5)")).tile(NO_EXPIRY, BY_POCKETOP);

        assertEquals("CI: main 빌드를 GitHub…", t.sub);
    }

    @Test
    void 받는_중이면_진행률() throws UpdateFailure {
        UpdateState.Tile t = UpdateState.downloading(release(42), 45).tile(NO_EXPIRY, BY_POCKETOP);

        assertEquals("받는 중 45%", t.sub);
    }

    @Test
    void 실패하면_이유를_경고로() {
        UpdateState.Tile t = UpdateState.failed(new UpdateFailure(UpdateFailure.Reason.TOKEN_REJECTED, "GitHub 응답 401"), null).tile(NO_EXPIRY, BY_POCKETOP);

        assertEquals("토큰 만료·틀림", t.sub);
        assertEquals(true, t.warn);
    }

    @Test
    void 최신이어도_토큰_만료가_가까우면_남은_날을_경고로() throws UpdateFailure {
        UpdateState.Tile t = UpdateState.checked(42, release(42)).tile(3L, BY_POCKETOP);

        assertEquals("토큰 D-3", t.sub);
        assertEquals(true, t.warn);
    }

    @Test
    void 새_버전이_있어도_토큰_만료가_가까우면_남은_날을_경고로() throws UpdateFailure {
        UpdateState.Tile t = UpdateState.checked(41, release(42, "상단바에 한/영 칩 (#33)")).tile(2L, BY_POCKETOP);

        assertEquals("새 버전 42", t.label);
        assertEquals("토큰 D-2", t.sub);
        assertEquals(1, t.badge);
        assertEquals(true, t.warn);
    }

    @Test
    void 최신이고_토큰도_넉넉하면_깔린_번호() throws UpdateFailure {
        UpdateState.Tile t = UpdateState.checked(42, release(42)).tile(30L, BY_POCKETOP);

        assertEquals("최신 42", t.sub);
        assertEquals(0, t.badge);
        assertEquals(false, t.warn);
    }

    // ---- 개발 빌드 (adb 로 깐 브랜치 빌드, #109): 보여 주기만 하고 배지로 부르지 않는다 ----

    @Test
    void 개발_빌드면_새_버전이_있어도_배지_없이_개발_빌드와_최신_번호() throws UpdateFailure {
        UpdateState.Tile t = UpdateState.checked(41, release(42, "상단바에 한/영 칩 (#33)")).tile(NO_EXPIRY, DEV_BUILD);

        assertEquals("개발 빌드", t.label);
        assertEquals("최신 42", t.sub);
        assertEquals(0, t.badge);
        assertEquals(false, t.warn);
    }

    @Test
    void 개발_빌드가_릴리스보다_번호가_커도_개발_빌드로_보인다() throws UpdateFailure {
        UpdateState.Tile t = UpdateState.checked(50, release(48)).tile(NO_EXPIRY, DEV_BUILD);

        assertEquals("개발 빌드", t.label);
        assertEquals("최신 48", t.sub);
    }

    @Test
    void 개발_빌드에서_받아_둔_뒤에도_배지는_없다() throws UpdateFailure {
        UpdateState.Tile t = UpdateState.ready(release(42)).tile(NO_EXPIRY, DEV_BUILD);

        assertEquals(0, t.badge);
        assertEquals("눌러서 설치", t.sub);
    }

    @Test
    void 개발_빌드도_토큰_만료가_가까우면_경고는_하되_배지는_없다() throws UpdateFailure {
        UpdateState.Tile t = UpdateState.checked(41, release(42)).tile(2L, DEV_BUILD);

        assertEquals("토큰 D-2", t.sub);
        assertEquals(true, t.warn);
        assertEquals(0, t.badge);
    }
}
