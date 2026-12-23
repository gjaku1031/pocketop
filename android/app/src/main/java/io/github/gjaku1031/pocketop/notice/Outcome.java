package io.github.gjaku1031.pocketop.notice;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;

/** 요청이 어떻게 됐는지. 지난 알림에 이름으로 저장한다: 이름을 바꾸지 않는다 */
public enum Outcome {
    WAITING(R.string.notice_waiting, false),
    ALLOWED(R.string.notice_allowed, false),
    ENTERED(R.string.notice_entered, false),
    DENIED(R.string.notice_denied, false),
    /** 거절하고, 묻는 쪽의 요청을 앞으로도 받지 않기로 했다. 이제 만들지 않는다: 0.5.x 의 확장이 남긴 지난 알림을 읽을 때만 쓴다 */
    BLOCKED(R.string.notice_blocked, false),
    /** 답이 필요 없는 알림이었다. {@link #BLOCKED} 처럼 옛 지난 알림을 읽을 때만 쓴다 */
    TOLD(R.string.notice_told, true),
    /** 화면 잠금이 없어 거절했다 (결정 86) */
    NO_LOCK(R.string.notice_no_lock, false),
    /** 시간 안에 답이 없었다 */
    EXPIRED(R.string.notice_expired, true),
    /** 묻던 쪽이 그만뒀다 */
    WITHDRAWN(R.string.notice_withdrawn, false),
    /** 기다리는 동안 앱이 꺼졌다. 거절과 같다 */
    LOST(R.string.notice_lost, true);

    @StringRes public final int label;
    /** 사람이 모르는 사이에 끝났다: 안 읽은 알림으로 센다 */
    final boolean unseen;

    Outcome(int label, boolean unseen) { this.label = label; this.unseen = unseen; }
}
