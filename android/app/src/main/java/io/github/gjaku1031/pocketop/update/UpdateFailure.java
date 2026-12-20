package io.github.gjaku1031.pocketop.update;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/** 업데이트가 멈춘 이유. 타일에 {@link Reason#tile} 을 보여 준다. 글(getMessage)과 원래 예외(getCause)는 로그에만 */
public final class UpdateFailure extends Exception {
    /** 멈춘 까닭의 갈래. 갈래마다 타일 아랫줄의 짧은 말과 토큰 창을 띄울지가 있다 */
    public enum Reason {
        NETWORK(R.string.upd_network, false),
        NO_TOKEN(R.string.upd_no_token, true),
        TOKEN_REJECTED(R.string.upd_token_rejected, true),
        TOKEN_FORBIDDEN(R.string.upd_token_forbidden, true),
        /** 토큰이 이 비공개 저장소를 못 봄 (GitHub 은 403 대신 404 를 준다). 토큰 없이 안 보이면 NO_TOKEN */
        TOKEN_NO_ACCESS(R.string.upd_token_no_access, true),
        RATE_LIMITED(R.string.upd_rate_limited, false),
        NO_RELEASE(R.string.upd_no_release, false),
        /** 안정판 채널인데 나온 안정판이 없다 */
        NO_STABLE(R.string.upd_no_stable, false),
        SERVER(R.string.upd_server, false),
        /** 자산 API 가 넘겨준 서명된 저장소 주소에서 실패 (토큰을 보내지 않는 곳) */
        DOWNLOAD_FAILED(R.string.upd_download_failed, false),
        SIGNATURE_MISMATCH(R.string.upd_signature_mismatch, false),
        STORAGE(R.string.upd_storage, false),
        CANCELLED(R.string.upd_cancelled, false),
        INSTALL_FAILED(R.string.upd_install_failed, false);

        /** 타일 아랫줄에 들어가는 짧은 말 */
        private final int tile;
        /** 타일을 누르면 토큰 창을 띄울 이유 */
        public final boolean tokenProblem;
        Reason(int tile, boolean tokenProblem) { this.tile = tile; this.tokenProblem = tokenProblem; }

        /**
         * 타일 아랫줄의 짧은 말을 앱의 언어로.
         *
         * @return 짧은 말 (예: '토큰 필요')
         */
        public String tile() { return Texts.get(tile); }
    }

    public final Reason reason;

    /**
     * 까닭만으로 만든다.
     *
     * @param reason 까닭
     * @param detail 로그에 남길 글 (화면에 보이지 않는다)
     */
    public UpdateFailure(Reason reason, String detail) {
        super(detail);
        this.reason = reason;
    }

    /**
     * 원래 예외를 감싸 만든다.
     *
     * @param reason 까닭
     * @param detail 로그에 남길 글
     * @param cause  로그에 남길 원래 예외
     */
    public UpdateFailure(Reason reason, String detail, Throwable cause) {
        super(detail, cause);
        this.reason = reason;
    }

    /**
     * GitHub API(api.github.com)가 200 이 아닌 코드를 줬을 때. 404 는 {@link #notFound} 로 따로 가린다.
     *
     * @param code               HTTP 응답 코드
     * @param rateLimitRemaining 응답 머리 x-ratelimit-remaining (없으면 null). "0" 인 403 은 요청 한도다
     * @return 429·한도 → RATE_LIMITED, 401 → TOKEN_REJECTED, 403 → TOKEN_FORBIDDEN, 404 → NO_RELEASE, 그 밖 → SERVER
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
     *
     * @param repoVisible 저장소 자체는 보였는지
     * @param withToken   토큰을 실어 물었는지. 토큰 없이 안 보이면 저장소가 아직 비공개라 토큰이 필요한 것
     * @return NO_RELEASE·TOKEN_NO_ACCESS·NO_TOKEN 가운데 하나
     */
    public static UpdateFailure notFound(boolean repoVisible, boolean withToken) {
        if (repoVisible) return new UpdateFailure(Reason.NO_RELEASE, "릴리스가 하나도 없음");
        return withToken ? new UpdateFailure(Reason.TOKEN_NO_ACCESS, "토큰으로 저장소가 보이지 않음 (404)")
                : new UpdateFailure(Reason.NO_TOKEN, "비공개 저장소라 토큰이 필요함 (404)");
    }

    /** 그 채널에서 본 까닭: 안정판 채널의 '릴리스 없음' 은 아직 나온 안정판이 없는 것이다 */
    UpdateFailure on(Channel channel) {
        return reason == Reason.NO_RELEASE && channel == Channel.STABLE ? new UpdateFailure(Reason.NO_STABLE, getMessage(), getCause()) : this;
    }

    /**
     * 리다이렉트된 저장소 주소(토큰을 보내지 않음)가 200 이 아닐 때. 서명된 주소가 만료됐거나 저장소 오류.
     *
     * @param code HTTP 응답 코드
     * @return DOWNLOAD_FAILED
     */
    public static UpdateFailure fromStorage(int code) {
        return new UpdateFailure(Reason.DOWNLOAD_FAILED, "저장소 응답 " + code);
    }

    /**
     * 연결·읽기 중 입출력 오류 (DNS 없음, 끊김, 시간 초과 모두).
     *
     * @param e 원래 예외 (로그에)
     * @return NETWORK
     */
    public static UpdateFailure fromIo(java.io.IOException e) {
        return new UpdateFailure(Reason.NETWORK, "입출력 실패", e);
    }

    /**
     * PackageInstaller 세션 결과(EXTRA_STATUS)가 실패일 때.
     *
     * @param status  {@code PackageInstaller.STATUS_*}
     * @param message EXTRA_STATUS_MESSAGE (없으면 null, 로그에만)
     * @return CONFLICT → SIGNATURE_MISMATCH, ABORTED → CANCELLED, STORAGE → STORAGE, 그 밖 → INSTALL_FAILED
     */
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
