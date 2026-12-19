package io.github.gjaku1031.pocketop.phoneoutput;

/**
 * 폰 출력의 크기 (게스트 픽셀). 모니터 해상도를 기준으로 정한다: 폰 화면은 픽셀이 촘촘해서 제 해상도 그대로 쓰면
 * 글자가 모니터보다 훨씬 작아진다. 그래서 폰의 긴 변을 "모니터 높이의 몇 %" 로 잡고, 짧은 변은 폰 화면의 비율을 따른다.
 * 그린 그림은 컴포지터가 폰 화면 가득 늘려 보인다. 순수 계산.
 */
public final class PhoneOutputSize {
    private PhoneOutputSize() { }

    /** 고를 수 있는 값 (모니터 높이의 %) 과 기본값 */
    public static final int[] PERCENTS = {50, 75, 100, 125};
    public static final int DEFAULT_PERCENT = 75;
    /** 이보다 작게는 만들지 않는다 (KDE 창이 들어가지 않는다) */
    static final int MIN_SIDE = 320;

    /**
     * 폰 출력의 크기를 정한다.
     *
     * @param monitorW 모니터 출력의 너비 (게스트 픽셀)
     * @param monitorH 모니터 출력의 높이
     * @param phoneW   폰 출력이 보일 화면(뷰)의 너비 (기기 픽셀). 폰을 세웠으면 높이보다 작다
     * @param phoneH   그 화면의 높이
     * @param percent  폰의 긴 변 = 모니터 높이 × percent ÷ 100
     * @return {너비, 높이}: 방향은 폰 화면과 같고 둘 다 짝수. 값이 모자라면 null
     */
    public static int[] of(int monitorW, int monitorH, int phoneW, int phoneH, int percent) {
        if (monitorW <= 0 || monitorH <= 0 || phoneW <= 0 || phoneH <= 0 || percent <= 0) return null;
        int phoneLong = Math.max(phoneW, phoneH), phoneShort = Math.min(phoneW, phoneH);
        // 폰의 진짜 픽셀보다 크게 그려 봐야 줄여서 보일 뿐이다
        int longSide = Math.min(phoneLong, Math.round(Math.min(monitorW, monitorH) * percent / 100f));
        longSide = Math.max(MIN_SIDE, longSide);
        int shortSide = Math.max(MIN_SIDE / 2, Math.round((float) longSide * phoneShort / phoneLong));
        longSide = even(longSide);
        shortSide = even(shortSide);
        return phoneW >= phoneH ? new int[] {longSide, shortSide} : new int[] {shortSide, longSide};
    }

    private static int even(int v) { return v & ~1; }
}
