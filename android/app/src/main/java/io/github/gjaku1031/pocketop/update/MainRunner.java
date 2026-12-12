package io.github.gjaku1031.pocketop.update;

import android.os.Handler;
import android.os.Looper;

/** {@link Runner} 의 운영 adapter: 일마다 새 Thread, 메인은 메인 Looper 의 Handler */
final class MainRunner implements Runner {
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override public void background(String name, Runnable work) { new Thread(work, name).start(); }
    @Override public void post(Runnable r) { main.post(r); }
    @Override public void postDelayed(Runnable r, long ms) { main.postDelayed(r, ms); }
    @Override public void cancel(Runnable r) { main.removeCallbacks(r); }
}
