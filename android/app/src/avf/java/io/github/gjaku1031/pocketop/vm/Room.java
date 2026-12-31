package io.github.gjaku1031.pocketop.vm;

/**
 * 폰의 메모리를 우분투에 얼마나 줄지. 데스크탑 전용 모드가 다른 앱을 끈 뒤에만 정해진 크기를 넘기고, 칩의 한도({@link Chip})는 넘지 않는다.
 *
 * @param vmMb    가상 머신의 메모리 (MB)
 * @param otherMb 그러고도 남아 우분투가 다른 길로 쓸 수 있는 메모리 (MB). 지금은 쓰는 곳이 없다: 한도가 작은 칩은 이것이 크다
 */
record Room(int vmMb, long otherMb) {
    /** 셈한 뒤 켜기까지 폰의 메모리가 흔들려도 모자라다고 거절되지 않게 남기는 것 */
    static final int MARGIN_MB = 512;
    private static final int STEP_MB = 256;

    /**
     * @param limitMb     칩의 한도
     * @param availableMb 앱들이 더 쓸 수 있는 메모리
     * @param cleared     다른 앱을 껐다
     * @return 나눈 것. 모자라도 정해진 크기 아래로 줄이지 않는다: 그때 켤지는 {@link VmEngine} 이 정한다
     */
    static Room of(int limitMb, long availableMb, boolean cleared) {
        long free = availableMb - VmEngine.SPARE_MB - MARGIN_MB;
        long vm = VmEngine.DEFAULT_MB;
        if (cleared) vm = Math.max(vm, Math.min(limitMb, free / STEP_MB * STEP_MB));
        return new Room((int) vm, Math.max(0, free - vm));
    }
}
