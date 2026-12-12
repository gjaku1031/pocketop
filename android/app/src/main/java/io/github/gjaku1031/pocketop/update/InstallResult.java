package io.github.gjaku1031.pocketop.update;

import android.content.Context;

import java.util.function.Consumer;

/** 설치 세션 하나의 결과 (PackageInstaller 가 보낸 Intent 를 {@link SystemInstaller#result} 가 푼 것) */
final class InstallResult {
    final int session;
    /** PackageInstaller.STATUS_* */
    final int status;
    final String message;
    /** STATUS_PENDING_USER_ACTION 일 때 시스템 설치 확인 창을 띄우는 일 (없으면 null) */
    final Consumer<Context> confirm;

    InstallResult(int session, int status, String message, Consumer<Context> confirm) {
        this.session = session;
        this.status = status;
        this.message = message;
        this.confirm = confirm;
    }
}
