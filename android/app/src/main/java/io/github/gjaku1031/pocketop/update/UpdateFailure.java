package io.github.gjaku1031.pocketop.update;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/** 업데이트가 멈춘 이유. 타일에 {@link Reason#tile} 을 보여 준다. 글(getMessage)과 원래 예외(getCause)는 로그에만 */
public final class UpdateFailure extends Exception {
    /** 멈춘 까닭의 갈래. 갈래마다 타일 아랫줄의 짧은 말이 있다 */
    public enum Reason {
        NETWORK(R.string.upd_network),
        /** 인증 없는 GitHub REST 의 시간당 한도를 다 썼다 (같은 망의 다른 기기와 나눠 쓴다) */
        RATE_LIMITED(R.string.upd_rate_limited),
        NO_RELEASE(R.string.upd_no_release),
        /** 안정판 채널인데 나온 안정판이 없다 */
        NO_STABLE(R.string.upd_no_stable),
        SERVER(R.string.upd_server),
        /** 공개 자산 주소나 그것이 넘겨준 서명된 저장소 주소에서 실패 */
        DOWNLOAD_FAILED(R.string.upd_download_failed),
        SIGNATURE_MISMATCH(R.string.upd_signature_mismatch),
        STORAGE(R.string.upd_storage),
        CANCELLED(R.string.upd_cancelled),
        INSTALL_FAILED(R.string.upd_install_failed);

        /** 타일 아랫줄에 들어가는 짧은 말 */
        private final int tile;
        Reason(int tile) { this.tile = tile; }

        /**
         * 타일 아랫줄의 짧은 말을 앱의 언어로.
         *
         * @return 짧은 말 (예: '잠시 뒤 다시')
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
     * GitHub API(api.github.com)가 200 이 아닌 코드를 줬을 때. 인증 없이 묻으므로 401·403 이 인증 문제일 수 없다:
     * 403 은 한도(남은 요청 0, 또는 GitHub 의 2차 한도)로 본다.
     *
     * @param code               HTTP 응답 코드
     * @param rateLimitRemaining 응답 머리 x-ratelimit-remaining (없으면 null)
     * @return 429·403 → RATE_LIMITED, 404 → NO_RELEASE, 그 밖 → SERVER
     */
    public static UpdateFailure fromHttp(int code, String rateLimitRemaining) {
        Reason r;
        if (code == 429 || code == 403) r = Reason.RATE_LIMITED;
        else if (code == 404) r = Reason.NO_RELEASE;
        else r = Reason.SERVER;
        return new UpdateFailure(r, "GitHub 응답 " + code + (rateLimitRemaining == null ? "" : ", 남은 요청 " + rateLimitRemaining));
    }

    /** 그 채널에서 본 까닭: 안정판 채널의 '릴리스 없음' 은 아직 나온 안정판이 없는 것이다 */
    UpdateFailure on(Channel channel) {
        return reason == Reason.NO_RELEASE && channel == Channel.STABLE ? new UpdateFailure(Reason.NO_STABLE, getMessage(), getCause()) : this;
    }

    /**
     * 공개 자산 주소나 리다이렉트된 저장소 주소가 200 이 아닐 때. 자산이 지워졌거나, 서명된 주소가 만료됐거나, 저장소 오류.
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
