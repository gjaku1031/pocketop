package io.github.gjaku1031.pocketop.setup;

/** 설치 가이드의 데스크탑 단계가 무엇을 보일지 (#26, 결정 69). 안드로이드 클래스를 쓰지 않는다 (단위 시험) */
public enum DesktopStep {
    /** 우분투를 만지는 일이 돈다: 진행을 보인다 */
    WORKING,
    /** 이미 깔렸다 */
    READY,
    NO_UBUNTU,
    /** 페어링하지 않았다: 자식 프로세스 한도를 풀 수 없어 안드로이드가 데스크탑을 죽인다 */
    NO_WIRELESS,
    /** 자리가 모자라 시작할 수 없다 */
    SHORT,
    /** 깔다가 끊겼다 */
    CONTINUE,
    INSTALL;

    /**
     * @param busy        우분투를 만지는 일이 돈다 (백업·복원 포함)
     * @param done        데스크탑을 띄울 수 있다
     * @param ubuntu      우분투 1단계가 끝났다
     * @param paired      무선 디버깅을 쓰고 페어링했다
     * @param interrupted 데스크탑을 풀다가 또는 마무리하다 끊겼다
     */
    public static DesktopStep of(boolean busy, boolean done, boolean ubuntu, boolean paired, boolean interrupted, long free, long need) {
        if (busy) return WORKING;
        if (done) return READY;
        if (!ubuntu) return NO_UBUNTU;
        if (!paired) return NO_WIRELESS;
        if (free < need) return SHORT;
        return interrupted ? CONTINUE : INSTALL;
    }
}
