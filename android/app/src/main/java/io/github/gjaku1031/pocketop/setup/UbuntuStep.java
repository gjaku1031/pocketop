package io.github.gjaku1031.pocketop.setup;

/** 설치 가이드의 우분투 단계가 무엇을 보일지. {@code GuideActivity} 가 그릴 때 고른다. 안드로이드 클래스를 쓰지 않는다 (단위 시험) */
public enum UbuntuStep {
    /** 우분투를 만지는 일이 돈다: 진행을 보인다 */
    WORKING,
    /** 터미널을 쓸 수 있다 */
    READY,
    /** 우분투는 들어갔고 안의 마무리가 끊겼다: 그것만 다시 */
    CONTINUE,
    /** 있는데 띄울 수 없다: 홈이 들어 있을 수 있어 가이드가 갈아 끼우지 않는다. 설정의 다시 설치로 보낸다 */
    BROKEN,
    /** 자리가 모자라 시작할 수 없다 */
    SHORT,
    /** 깔 수 있다: 설치 단추를 보인다 */
    INSTALL;

    /**
     * 지금 단계가 보일 것을 고른다.
     *
     * @param busy        우분투를 만지는 일이 돈다 (백업·복원 포함)
     * @param exists      우분투 폴더가 있다 (망가진 것 포함)
     * @param done        1단계가 끝났다
     * @param interrupted 1단계의 마무리가 끊겼다
     * @param free        우분투 자리에 남은 바이트
     * @param need        우분투 설치에 드는 바이트
     * @return 보일 것
     */
    public static UbuntuStep of(boolean busy, boolean exists, boolean done, boolean interrupted, long free, long need) {
        if (busy) return WORKING;
        if (done) return READY;
        if (interrupted) return CONTINUE;
        if (exists) return BROKEN;
        return free < need ? SHORT : INSTALL;
    }

    /**
     * 더 비워야 하는 양. 화면은 MB 나 0.1 GB 까지 보인다: 보인 만큼 비우면 되게 그 자리로 올린다.
     *
     * @param need 드는 바이트
     * @param free 남은 바이트
     * @return 더 비울 바이트 (1 GB 아래는 MB 단위, 그 위는 0.1 GB 단위로 올림). 넉넉하면 0
     */
    public static long more(long need, long free) {
        long mb = (Math.max(0, need - free) + (1L << 20) - 1) >> 20;
        if (mb < 1024) return mb << 20;
        long tenths = (mb * 10 + 1023) / 1024;
        return (tenths * 1024 + 9) / 10 << 20;
    }
}
