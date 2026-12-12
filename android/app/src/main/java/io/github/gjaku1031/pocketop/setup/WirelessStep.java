package io.github.gjaku1031.pocketop.setup;

import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;

/**
 * 설치 가이드의 무선 디버깅 단계가 무엇을 보일지 (#26, ADR-0044). 페어링은 {@code pacesetter.MonitorPacesetter} 가 하고 여기는 사람이
 * 다음에 할 일 하나를 고른다. 안드로이드 클래스를 쓰지 않는다 (단위 시험)
 */
public enum WirelessStep {
    /** 이 폰에 무선 디버깅이 없다 */
    IMPOSSIBLE,
    /** 설정에서 '무선 디버깅 쓰기' 를 껐다 */
    NOT_USED,
    /** 페어링했다 */
    DONE,
    /** 우분투의 adb 로 붙으므로 우분투가 먼저다 */
    NO_UBUNTU,
    /** 우분투에 adb 를 까는 중 */
    PREPARING,
    /** 알림이 꺼져 있다: 코드를 넣을 답장 칸이 뜨지 않는다 */
    NO_NOTICES,
    /** 개발자 옵션이 아직 없다 */
    DEVELOPER,
    /** 알림의 답장 칸에서 코드를 기다린다 */
    CODE,
    PAIR;

    /**
     * @param possible  능력표의 무선 디버깅이 '안 됨' 이 아니다
     * @param use       설정 '무선 디버깅 쓰기'
     * @param ubuntu    우분투 1단계가 끝났다
     * @param notices   앱의 알림이 켜져 있다
     * @param developer 폰의 개발자 옵션이 켜져 있다
     */
    public record Phone(boolean possible, boolean use, boolean paired, boolean ubuntu, boolean notices, boolean developer, PacesetterStatus pacer) { }

    public static WirelessStep of(Phone p) {
        if (!p.possible) return IMPOSSIBLE;
        if (!p.use) return NOT_USED;
        if (p.paired) return DONE;
        if (!p.ubuntu) return NO_UBUNTU;
        if (p.pacer == PacesetterStatus.INSTALLING) return PREPARING;
        if (!p.notices) return NO_NOTICES;
        if (!p.developer) return DEVELOPER;
        return p.pacer == PacesetterStatus.PAIRING ? CODE : PAIR;
    }
}
