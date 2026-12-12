package io.github.gjaku1031.pocketop.update;

/** 업데이트가 멈춘 이유. 타일에 {@link Reason#tile} 을 보여 준다. 글(getMessage)과 원래 예외(getCause)는 로그에만 (#288) */
public final class UpdateFailure extends Exception {
    public enum Reason {
        NETWORK("네트워크 안 됨", false),
        NO_TOKEN("토큰 필요", true),
        TOKEN_REJECTED("토큰 만료·틀림", true),
        TOKEN_FORBIDDEN("토큰 권한 없음", true),
        /** 토큰이 이 비공개 저장소를 못 봄 (GitHub 은 403 대신 404 를 준다). 토큰 없이 안 보이면 NO_TOKEN */
        TOKEN_NO_ACCESS("토큰이 저장소 못 봄", true),
        RATE_LIMITED("잠시 뒤 다시", false),
        NO_RELEASE("릴리스 없음", false),
        SERVER("GitHub 오류", false),
        /** 자산 API 가 넘겨준 서명된 저장소 주소에서 실패 (토큰을 보내지 않는 곳) */
        DOWNLOAD_FAILED("받기 실패", false),
        SIGNATURE_MISMATCH("서명 불일치", false),
        STORAGE("저장 공간 부족", false),
        CANCELLED("설치 취소됨", false),
        INSTALL_FAILED("설치 실패", false);

        /** 타일 아랫줄에 들어가는 짧은 말 */
        public final String tile;
        /** 타일을 누르면 토큰 창을 띄울 이유 */
        public final boolean tokenProblem;
        Reason(String tile, boolean tokenProblem) { this.tile = tile; this.tokenProblem = tokenProblem; }
    }

    public final Reason reason;

    public UpdateFailure(Reason reason, String detail) {
        super(detail);
        this.reason = reason;
    }

    /** cause: 로그에 남길 원래 예외 */
    public UpdateFailure(Reason reason, String detail, Throwable cause) {
        super(detail, cause);
        this.reason = reason;
    }

    /**
     * GitHub API(api.github.com)가 200 이 아닌 코드를 줬을 때. 404 는 {@link #notFound} 로 따로 가린다.
     * @param rateLimitRemaining 응답 머리 x-ratelimit-remaining (없으면 null)
     */
    public static UpdateFailure fromHttp(int code, String rateLimitRemaining) {
        Reason r;
        if (code == 429 || (code == 403 && "0".equals(rateLimitRemaining))) r = Reason.RATE_LIMITED;
        else if (code == 401) r = Reason.TOKEN_REJECTED;
        else if (code == 403) r = Reason.TOKEN_FORBIDDEN;
        else if (code == 404) r = Reason.NO_RELEASE;
        else r = Reason.SERVER;
        return new UpdateFailure(r, "GitHub 응답 " + code);
    }

    /**
     * 릴리스 목록이 404 일 때. 릴리스가 없어도, 비공개 저장소가 안 보여도 404 라
     * 저장소 자체를 한 번 더 물어본 결과로 가린다.
     * @param withToken 토큰을 실어 물었는지. 토큰 없이 안 보이면 저장소가 아직 비공개라 토큰이 필요한 것 (#231)
     */
    public static UpdateFailure notFound(boolean repoVisible, boolean withToken) {
        if (repoVisible) return new UpdateFailure(Reason.NO_RELEASE, "릴리스가 하나도 없음");
        return withToken ? new UpdateFailure(Reason.TOKEN_NO_ACCESS, "토큰으로 저장소가 보이지 않음 (404)")
                : new UpdateFailure(Reason.NO_TOKEN, "비공개 저장소라 토큰이 필요함 (404)");
    }

    /** 리다이렉트된 저장소 주소(토큰을 보내지 않음)가 200 이 아닐 때. 서명된 주소가 만료됐거나 저장소 오류 */
    public static UpdateFailure fromStorage(int code) {
        return new UpdateFailure(Reason.DOWNLOAD_FAILED, "저장소 응답 " + code);
    }

    /** 연결·읽기 중 입출력 오류 (DNS 없음, 끊김, 시간 초과 모두) */
    public static UpdateFailure fromIo(java.io.IOException e) {
        return new UpdateFailure(Reason.NETWORK, "입출력 실패", e);
    }

    /** PackageInstaller 세션 결과(EXTRA_STATUS)가 실패일 때 */
    public static UpdateFailure fromInstallStatus(int status, String message) {
        Reason r;
        switch (status) {
            // 서명이 다른 APK 를 덮어 깔면 INSTALL_FAILED_UPDATE_INCOMPATIBLE 이 공개 상태 CONFLICT 로 온다
            case android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT: r = Reason.SIGNATURE_MISMATCH; break;
            case android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED: r = Reason.CANCELLED; break;
            case android.content.pm.PackageInstaller.STATUS_FAILURE_STORAGE: r = Reason.STORAGE; break;
            default: r = Reason.INSTALL_FAILED; break;
        }
        return new UpdateFailure(r, "설치 상태 " + status + (message == null ? "" : ": " + message));
    }
}
