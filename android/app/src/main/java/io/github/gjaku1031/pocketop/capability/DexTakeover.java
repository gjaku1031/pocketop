package io.github.gjaku1031.pocketop.capability;

/**
 * DeX 가 모니터를 가져간 동안 알림 하나 (결정 57). DeX 가 뜨면 앱에는 모니터가 '없음' 이다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 * 꽂은 직후 HDMI 화면이 10초쯤 빠졌다 붙기를 되풀이하므로(PRD 13장의 노트20 실측) 잠잠해진 뒤의 상태만 받는다.
 */
final class DexTakeover {
    interface Notice {
        void post();
        void withdraw();
    }

    private final Notice notice;
    private boolean taken;

    DexTakeover(Notice notice) { this.notice = notice; }

    /** @param monitor 앱이 모니터를 쓰고 있다 */
    void settled(boolean dexOn, boolean monitor) {
        boolean now = dexOn && !monitor;
        if (now == taken) return;
        taken = now;
        if (now) notice.post(); else notice.withdraw();
    }
}
