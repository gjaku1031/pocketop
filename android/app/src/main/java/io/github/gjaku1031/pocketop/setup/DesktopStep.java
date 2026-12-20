package io.github.gjaku1031.pocketop.setup;

import io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit;

/** 설치 가이드의 데스크탑 단계가 무엇을 보일지 (결정 69). {@code GuideActivity} 가 그릴 때 고른다. 안드로이드 클래스를 쓰지 않는다 (단위 시험) */
public enum DesktopStep {
    /** 우분투를 만지는 일이 돈다: 진행을 보인다 */
    WORKING,
    /** 이미 깔렸다 */
    READY,
    /** 우분투 1단계가 아직 끝나지 않았다: 그 단계로 돌려보낸다 */
    NO_UBUNTU,
    /** 자식 프로세스 한도가 켜져 있고 풀 셸 길도 없다: 안드로이드가 데스크탑을 죽인다 */
    LIMITED,
    /** 한도가 풀렸는지 확인하지 못했고 풀 셸 길도 없다 ({@link ChildProcessLimit.Gate#UNCONFIRMED}): 막는 쪽으로 둔다 */
    UNCONFIRMED,
    /** 자리가 모자라 시작할 수 없다 */
    SHORT,
    /** 깔다가 끊겼다 */
    CONTINUE,
    /** 깔 수 있다: 설치 단추를 보인다 */
    INSTALL;

    /**
     * 지금 단계가 보일 것을 고른다.
     *
     * @param busy        우분투를 만지는 일이 돈다 (백업·복원 포함)
     * @param done        데스크탑을 띄울 수 있다
     * @param ubuntu      우분투 1단계가 끝났다
     * @param gate        데스크탑 설치 문턱 ({@link ChildProcessLimit#gate}: 한도가 풀렸거나, 페어링해 모니터를 꽂을 때 풀 수 있다)
     * @param interrupted 데스크탑을 풀다가 또는 마무리하다 끊겼다
     * @param free        우분투 자리에 남은 바이트
     * @param need        데스크탑 설치에 드는 바이트
     * @return 보일 것
     */
    public static DesktopStep of(boolean busy, boolean done, boolean ubuntu, ChildProcessLimit.Gate gate, boolean interrupted, long free, long need) {
        if (busy) return WORKING;
        if (done) return READY;
        if (!ubuntu) return NO_UBUNTU;
        if (gate == ChildProcessLimit.Gate.LIMITED) return LIMITED;
        if (gate == ChildProcessLimit.Gate.UNCONFIRMED) return UNCONFIRMED;
        if (free < need) return SHORT;
        return interrupted ? CONTINUE : INSTALL;
    }
}
