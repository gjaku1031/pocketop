package android.os;

/** 부른 스레드에서 바로 한다 */
public class Handler {
    public Handler(Looper l) { }

    public final boolean post(Runnable r) {
        r.run();
        return true;
    }
}
