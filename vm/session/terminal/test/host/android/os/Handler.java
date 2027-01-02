package android.os;

/** 부른 스레드에서 바로 한다. 미루는 것은 이 시험에서 쓰지 않아, 불리면 실패로 알린다 */
public class Handler {
    public interface Callback { boolean handleMessage(Message m); }

    public Handler(Looper l) { }
    public Handler(Looper l, Callback c) { }

    public final boolean post(Runnable r) {
        r.run();
        return true;
    }
    public final boolean postDelayed(Runnable r, long ms) { throw new UnsupportedOperationException("시험대의 Handler 는 미루지 못한다"); }
    public final boolean postDelayed(Runnable r, Object token, long ms) { return postDelayed(r, ms); }
    public final void removeCallbacks(Runnable r) { }
    public final void removeCallbacksAndMessages(Object token) { }
}
