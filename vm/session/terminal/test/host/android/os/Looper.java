package android.os;

/** 시험대에는 메인 스레드가 따로 없다 */
public final class Looper {
    private static final Looper MAIN = new Looper();

    public static Looper getMainLooper() { return MAIN; }
    public static Looper myLooper() { return MAIN; }
}
