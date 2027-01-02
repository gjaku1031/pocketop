package io.github.gjaku1031.pocketop.guest;

/** 우분투가 어디까지 설치됐는지. 읽는 것은 {@link Guest#state} 다 */
public enum GuestState {
    /** 우분투가 없다 */
    NONE,
    /** 깔다 만 우분투: 이어서 깔아야 쓸 수 있다 */
    CUT,
    /** 데스크탑까지 다 깔렸다 */
    READY;

    /**
     * 지금의 상태 ({@link Guest#state}).
     *
     * @return 읽은 상태
     */
    public static GuestState read() { return Guest.get().state(); }

    /**
     * 다 깔려 프로그램을 돌릴 수 있는지.
     *
     * @return 그러면 true
     */
    public boolean ready() { return this == READY; }
}
