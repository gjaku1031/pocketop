package io.github.gjaku1031.pocketop.panel;

/**
 * 진동의 표본에서 울림을 알아본다. 전화·알람·타이머는 몇 초씩 되풀이해 떨고, 알림은 짧게 떨고 그친다. 벨소리를 진동으로 둔 폰에서 앱이 모르는
 * 메신저 통화도 이것으로 안다. 잘못 알아도 폰 화면이 켜질 뿐이다. 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 */
final class Buzz {
    /** 표본 사이 */
    static final long SAMPLE_MS = 250;
    /** 마지막 5초의 표본 가운데 1.5초어치 넘게 떨고 있었으면 울림이다 */
    private static final int WINDOW = 20, ENOUGH = 6;

    private final boolean[] last = new boolean[WINDOW];
    private int at, count;

    /**
     * 표본 하나를 더한다.
     *
     * @param vibrating 지금 떨고 있다
     * @return 울리는 중이다
     */
    boolean sample(boolean vibrating) {
        if (last[at]) count--;
        last[at] = vibrating;
        if (vibrating) count++;
        at = (at + 1) % WINDOW;
        return count >= ENOUGH;
    }
}
