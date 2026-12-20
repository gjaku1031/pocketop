package io.github.gjaku1031.pocketop.update;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/** 업데이트 타일이 보여 줄 상태 한 장 (바꾸지 않는 값, 바뀌면 새로 만든다) */
public final class UpdateState {
    /** 업데이트의 단계. 확인 → (새 버전) → 받기 → 설치 대기 → 설치 */
    public enum Phase {
        /** 아직 확인 전 */
        IDLE,
        /** 최신 릴리스를 묻는 중 */
        CHECKING,
        /** 깔린 것이 최신 */
        LATEST,
        /** 새 버전이 있음 */
        AVAILABLE,
        /** APK 를 받는 중 ({@link #percent}) */
        DOWNLOADING,
        /** 받아 두었고 설치 확인을 기다림 */
        READY,
        /** 설치 세션을 보내고 결과를 기다림 */
        INSTALLING,
        /** 멈춤 ({@link #failure}) */
        FAILED
    }

    public final Phase phase;
    /** 마지막으로 확인한 최신 릴리스 (없을 수 있음) */
    public final Release release;
    /** DOWNLOADING 진행률 0..100 */
    public final int percent;
    /** FAILED 이유 */
    public final UpdateFailure failure;
    /** 새 버전·설치 대기를 지닌 채 마지막 주기 확인이 실패한 이유 (없으면 null). 단계는 그대로 두고 타일에만 보인다 */
    public final UpdateFailure checkFailure;

    private UpdateState(Phase phase, Release release, int percent, UpdateFailure failure, UpdateFailure checkFailure) {
        this.phase = phase;
        this.release = release;
        this.percent = percent;
        this.failure = failure;
        this.checkFailure = checkFailure;
    }

    public static final UpdateState IDLE = new UpdateState(Phase.IDLE, null, 0, null, null);

    /**
     * 최신 릴리스를 읽은 뒤의 상태. PR 빌드가 더 큰 번호로 깔려 있으면 최신으로 본다.
     *
     * @param installedCode 깔린 versionCode
     * @param latest        읽은 최신 릴리스
     * @return latest 가 더 크면 AVAILABLE, 아니면 LATEST
     */
    public static UpdateState checked(int installedCode, Release latest) {
        return new UpdateState(latest.versionCode > installedCode ? Phase.AVAILABLE : Phase.LATEST, latest, 0, null, null);
    }

    /**
     * 받는 중.
     *
     * @param r       받는 릴리스
     * @param percent 0~100
     * @return DOWNLOADING 상태
     */
    public static UpdateState downloading(Release r, int percent) { return new UpdateState(Phase.DOWNLOADING, r, percent, null, null); }
    /**
     * 받아 두었고 설치 확인을 기다림.
     *
     * @param r 받은 릴리스
     * @return READY 상태
     */
    public static UpdateState ready(Release r) { return new UpdateState(Phase.READY, r, 100, null, null); }
    /**
     * 설치 세션을 보냄.
     *
     * @param r 까는 릴리스
     * @return INSTALLING 상태
     */
    public static UpdateState installing(Release r) { return new UpdateState(Phase.INSTALLING, r, 100, null, null); }
    /**
     * 멈춤.
     *
     * @param f 까닭
     * @param r 다루던 릴리스 (없으면 null)
     * @return FAILED 상태
     */
    public static UpdateState failed(UpdateFailure f, Release r) { return new UpdateState(Phase.FAILED, r, 0, f, null); }

    /** 새 버전이나 설치 대기처럼 확인 결과와 상관없이 지켜야 하는 단계 */
    private boolean keepsThroughCheck() { return phase == Phase.AVAILABLE || phase == Phase.READY; }

    /**
     * 확인을 시작할 때의 다음 상태.
     *
     * @return 새 버전·설치 대기는 이것 그대로(타일 배지가 깜빡이지 않게), 그 밖엔 CHECKING
     */
    public UpdateState checking() {
        return keepsThroughCheck() ? this : new UpdateState(Phase.CHECKING, release, 0, null, null);
    }

    /**
     * 확인이 실패했을 때의 다음 상태. 새 버전·설치 대기는 잃지 않고 실패만 따로 담는다 (한 번 끊겼다고 다시 받게 하지 않는다).
     *
     * @param f 확인 실패의 까닭
     * @return 새 버전·설치 대기면 같은 단계에 {@link #checkFailure} 를 담은 것, 아니면 FAILED
     */
    public UpdateState checkFailed(UpdateFailure f) {
        return keepsThroughCheck() ? new UpdateState(phase, release, percent, null, f) : failed(f, release);
    }

    /**
     * 확인이 됐을 때의 다음 상태.
     *
     * @param installedCode 깔린 versionCode
     * @param latest        읽은 최신 릴리스
     * @param downloaded    지금 설치 대기 중인 버전의 APK 가 캐시에 그대로 있는지
     * @return 같은 판이 받아져 있으면 READY, 아니면 {@link #checked}
     */
    public UpdateState checkSucceeded(int installedCode, Release latest, boolean downloaded) {
        if (phase == Phase.READY && release.versionCode == latest.versionCode && downloaded) return ready(release);
        return checked(installedCode, latest);
    }

    /** 타일에 그릴 글자: 윗줄 label, 아랫줄 sub, 배지 수, 경고 색 */
    public static final class Tile {
        public final String label, sub;
        public final int badge;
        /** 사용자가 손봐야 함 (실패, 토큰 만료 임박) */
        public final boolean warn;
        Tile(String label, String sub, int badge, boolean warn) { this.label = label; this.sub = sub; this.badge = badge; this.warn = warn; }
    }

    /** 타일 아랫줄에 들어가는 글자 수 (넘으면 … 로 줄인다) */
    private static final int SUB_MAX = 20;

    /**
     * 이 상태를 타일 글자로. 머무는 단계에서는 확인 실패 > 토큰 만료 임박 > 평소 글자 차례로 고른다.
     *
     * @param tokenDaysLeft 토큰 만료까지 남은 날 (모르면 null)
     * @param devBuild      깔린 것이 개발 빌드 ({@link Installed#devBuild}): 시험하는 빌드라 늘 새 버전이 떠, 최신 번호만 보이고 배지로 부르지 않는다
     * @return 그릴 글자 (앱의 언어)
     */
    public Tile tile(Long tokenDaysLeft, boolean devBuild) {
        switch (phase) {
            // 잠깐 지나가는 단계는 진행 상황을 보인다
            case CHECKING: return new Tile(Texts.get(R.string.upd_name), Texts.get(R.string.upd_checking), 0, false);
            case DOWNLOADING: return new Tile(newVersion(), Texts.get(R.string.upd_downloading, percent), 0, false);
            case INSTALLING: return new Tile(newVersion(), Texts.get(R.string.upd_installing), 0, false);
            case FAILED: return new Tile(Texts.get(R.string.upd_name), failure.reason.tile(), 0, true);
            default: break;
        }
        // 머무는 단계 (확인 전·최신·새 버전·설치 대기): 확인 실패 > 토큰 만료 임박 > 평소 글자
        boolean has = phase == Phase.AVAILABLE || phase == Phase.READY;
        String label = devBuild ? Texts.get(R.string.upd_dev_build) : has ? newVersion() : Texts.get(R.string.upd_name);
        int badge = has && !devBuild ? 1 : 0;
        if (checkFailure != null) return new Tile(label, checkFailure.reason.tile(), badge, true);
        if (tokenDaysLeft != null && tokenDaysLeft <= TokenExpiry.WARN_DAYS)
            return new Tile(label, tokenDaysLeft < 0 ? Texts.get(R.string.upd_token_expired) : Texts.get(R.string.upd_token_days, tokenDaysLeft), badge, true);
        switch (phase) {
            case AVAILABLE:
                if (devBuild) return new Tile(label, Texts.get(R.string.upd_latest, release.label()), badge, false);
                return new Tile(label, release.commits.isEmpty() ? Texts.get(R.string.upd_tap_download) : shorten(release.commits.get(0)), badge, false);
            case READY: return new Tile(label, Texts.get(R.string.upd_tap_install), badge, false);
            case LATEST: return new Tile(label, Texts.get(R.string.upd_latest, release.label()), badge, false);
            default: return new Tile(label, Texts.get(R.string.upd_not_checked), badge, false);
        }
    }

    private String newVersion() { return Texts.get(R.string.upd_new, release.label()); }

    private static String shorten(String s) {
        return s.length() <= SUB_MAX ? s : s.substring(0, SUB_MAX - 1).trim() + "…";
    }
}
