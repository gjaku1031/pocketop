package io.github.gjaku1031.pocketop.pacesetter;

/**
 * 폰의 설정 하나를 앱이 어디까지 아는가 (ADR-0076). 안드로이드 17 은 디버깅 설정을 제3자 앱에 늘 0 으로 줄 수 있어, 읽은 0 이 "꺼짐" 인지
 * "가려짐" 인지 값만으로는 모른다. 둘로 가르면 모르는 것을 꺼짐으로 말하게 되어 셋으로 둔다.
 */
public enum Known {
    /** 켜져 있다 */
    ON,
    /** 꺼져 있다 */
    OFF,
    /** 모른다: 켜졌다고도 꺼졌다고도 말하지 않는다 */
    UNKNOWN;

    /**
     * 확실히 읽은 값으로.
     *
     * @param on 켜져 있다
     * @return {@link #ON} 이나 {@link #OFF}
     */
    public static Known of(boolean on) { return on ? ON : OFF; }
}
