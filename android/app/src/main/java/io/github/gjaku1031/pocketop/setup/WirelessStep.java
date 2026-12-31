package io.github.gjaku1031.pocketop.setup;

import io.github.gjaku1031.pocketop.pacesetter.Known;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;

/**
 * 설치 가이드의 무선 디버깅 단계가 무엇을 보일지 (ADR-0044). 페어링은 {@code pacesetter.MonitorPacesetter} 가 하고 여기는 사람이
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
    /** 개발자 옵션이 아직 없다 (확실히 알 때만: 모르면 페어링을 막지 않고 여는 법을 곁들인다, ADR-0076) */
    DEVELOPER,
    /** 알림의 답장 칸에서 코드를 기다린다 */
    CODE,
    /** 페어링을 시작할 수 있다: 페어링 단추를 보인다 */
    PAIR;

    /**
     * 단계를 고르는 데 드는 폰의 지금 값.
     *
     * @param possible  능력표의 무선 디버깅이 '안 됨' 이 아니다
     * @param use       설정 '무선 디버깅 쓰기'
     * @param paired    이미 페어링했다
     * @param ubuntu    우분투 1단계가 끝났다. adb 가 앱의 것인 판이면 늘 참이다
     * @param notices   앱의 알림이 켜져 있다
     * @param developer 폰의 개발자 옵션을 아는 만큼
     * @param pacer     모니터 맞추개의 지금 상태 (adb 까는 중·페어링 코드 기다림 등)
     */
    public record Phone(boolean possible, boolean use, boolean paired, boolean ubuntu, boolean notices, Known developer, PacesetterStatus pacer) { }

    /**
     * 사람이 다음에 할 일 하나를 고른다. 앞의 조건부터 본다: 안 됨 → 안 씀 → 됨 → 우분투 → 준비 → 알림 → 개발자 옵션.
     *
     * @param p 폰의 지금 값
     * @return 보일 것
     */
    public static WirelessStep of(Phone p) {
        if (!p.possible) return IMPOSSIBLE;
        if (!p.use) return NOT_USED;
        if (p.paired) return DONE;
        if (!p.ubuntu) return NO_UBUNTU;
        if (p.pacer == PacesetterStatus.INSTALLING) return PREPARING;
        if (!p.notices) return NO_NOTICES;
        if (p.developer == Known.OFF) return DEVELOPER;
        return p.pacer == PacesetterStatus.PAIRING ? CODE : PAIR;
    }
}
