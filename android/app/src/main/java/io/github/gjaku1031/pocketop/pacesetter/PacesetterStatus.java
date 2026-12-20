package io.github.gjaku1031.pocketop.pacesetter;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 기준 화면 상태 (#242). sub = 짧은 상태 이름, message = 안내 한두 줄. 설정 화면과 명령이 보이고, 모니터가 아니면 폰 머리줄이 할 일을 알린다.
 */
public enum PacesetterStatus {
    OFF(R.string.pacer_off, R.string.pacer_off_text),
    /** 설정에서 무선 디버깅 쓰기를 껐다 (#18) */
    NOT_USED(R.string.pacer_not_used, R.string.pacer_not_used_text),
    NO_GUEST(R.string.pacer_no_guest, R.string.pacer_no_guest_text),
    NOT_PAIRED(R.string.pacer_not_paired, R.string.pacer_not_paired_text),
    INSTALLING(R.string.pacer_installing, R.string.pacer_installing_text),
    PAIRING(R.string.pacer_pairing, R.string.pacer_pairing_text),
    PAIRED(R.string.pacer_paired, R.string.pacer_paired_text),
    WIRELESS_OFF(R.string.pacer_wireless_off, R.string.pacer_wireless_off_text),
    NO_PORT(R.string.pacer_no_port, R.string.pacer_no_port_text),
    NO_MONITOR(R.string.pacer_no_monitor, R.string.pacer_no_monitor_text),
    WORKING(R.string.pacer_working, R.string.pacer_working_text),
    APPLIED(R.string.pacer_applied, R.string.pacer_applied_text),
    IGNORED(R.string.pacer_ignored, R.string.pacer_ignored_text),
    FAILED(R.string.pacer_failed, R.string.pacer_failed_text),
    /** 이 폰의 안드로이드에 기준 화면을 바꾸는 길(sfdo)이 없다 (#101) */
    UNSUPPORTED(R.string.pacer_unsupported, R.string.pacer_unsupported_text);

    private final int sub, message;

    public String sub() { return Texts.get(sub); }
    public String message() { return Texts.get(message); }

    /**
     * 모니터가 꽂혀 있는데 기준 화면이 모니터가 아님 (#276, 폰 머리줄이 알린다). 꺼 둔 것(OFF)·거는 중도 든다 —
     * 그동안은 정말 폰 박자라 문라이트 페이서(#217)·모니터 쪽 지연이 기준 화면=모니터를 전제로 한 값과 어긋난다.
     * 모니터가 없으면 기준 화면은 늘 폰이라 경고할 것이 없다. 무선 디버깅을 쓰지 않기로 한 사람(NOT_USED)에게도 조르지 않는다 (결정 50).
     * 이 폰에서 안 되는 것(UNSUPPORTED)도 사람이 할 일이 없다.
     */
    public boolean missesMonitor(boolean monitor) { return monitor && this != APPLIED && this != NOT_USED && this != UNSUPPORTED; }

    /**
     * 셸 길이 없어(우분투·페어링·무선 디버깅·포트) 걸지 못했다: 일꾼 상주가 닿으면 다시 건다 (ADR-0073).
     *
     * @return 셸 길을 기다리는 상태다
     */
    public boolean waitsForShell() { return this == NO_GUEST || this == NOT_PAIRED || this == WIRELESS_OFF || this == NO_PORT; }

    /**
     * 위와 같되 이 폰에서 안 되는 일은 알리지 않는다 (#20). 무선 디버깅이 꺼진 것은 꽂는 순간 고주사율에도 걸리므로 둘 다 안 될 때만 조용하다
     */
    public boolean missesMonitor(boolean monitor, boolean noPacing, boolean noPlugHz) {
        return missesMonitor(monitor) && !(noPacing && (this != WIRELESS_OFF || noPlugHz));
    }

    PacesetterStatus(int sub, int message) {
        this.sub = sub;
        this.message = message;
    }
}
