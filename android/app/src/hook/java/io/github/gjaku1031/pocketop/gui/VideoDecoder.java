package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * 영상 해독 데몬(ADR-0085)을 데스크톱이 도는 동안 살려 둔다. 데몬이 죽으면 보던 영상은 드라이버가 새 데몬을 만나 이어 간다.
 * 1.5초가 넘으면 그림이 멈춰 보이고 30초가 넘으면 오류로 끝나므로, 한동안 살아 있던 데몬은 곧바로 다시 띄운다.
 * 뜨자마자 죽는 일이 거듭되면(파일이 깨졌거나 안드로이드가 막는다) 되살려도 소용없으니 간격을 크게 벌리고 그렇다고 알린다.
 * 게스트와 안드로이드를 만지는 일은 {@link Port} 가 한다 (단위 시험은 가짜로)
 */
final class VideoDecoder implements Runnable {
    interface Port {
        /** @return 데몬을 새로 띄운 것 */
        Process start() throws IOException;
        /** 띄운 데몬을 바로 죽인다. {@link Process#destroyForcibly} 로는 안 된다: 안드로이드에서는 SIGTERM 이고, 앱이 띄운 것은 그것이 막혀 있다 (F-61) */
        void kill();
        /**
         * 데몬이 뜨자마자 죽기를 거듭한다, 또는 이제 그렇지 않다. 바뀔 때만 부른다.
         *
         * @param code 마지막 끝 코드 (띄우지도 못했으면 -1). 이제 살아 있으면 null
         */
        void failing(Integer code);
    }

    /** 이만큼(ms) 살아 있었으면 제대로 뜬 것이다 */
    static final long STEADY_MS = 10_000;
    /** 죽은 뒤 다시 띄우기까지 (ms). 드라이버가 새 해독기를 만들며 기다리는 1.5초보다 짧아야 한다 */
    static final long AGAIN_MS = 300;
    /** 뜨자마자 {@link #MANY} 번 이어서 죽으면 쉬는 시간 (ms). 죽을 때마다 두 배로, {@link #REST_MAX_MS} 까지 */
    static final long REST_MS = 60_000, REST_MAX_MS = 30 * 60_000;
    /** 못 푸는 영상 하나가 데몬을 거듭 죽이는 것은 드라이버가 네 번에서 그만둔다: 그것으로는 쉬지 않는다 */
    static final int MANY = 5;

    private final Port port;
    private final long steadyMs;
    private int early;
    private Process running;
    private boolean stopped;

    VideoDecoder(Port port) { this(port, STEADY_MS); }

    /** @param steadyMs 단위 시험이 {@link #STEADY_MS} 를 기다리지 않게 */
    VideoDecoder(Port port, long steadyMs) {
        this.port = port;
        this.steadyMs = steadyMs;
    }

    /** 데스크톱이 끝날 때까지 돈다. 제 스레드에서 */
    @Override public void run() {
        try {
            while (true) {
                Process p = null;
                synchronized (this) {
                    if (stopped) return;
                    try {
                        p = running = port.start();
                    } catch (IOException e) {
                        Log.w(DesktopCodes.TAG, "영상 해독 데몬을 띄우지 못함", e);
                    }
                }
                boolean steady = p != null && !p.waitFor(steadyMs, TimeUnit.MILLISECONDS);
                if (steady) {
                    synchronized (this) {
                        if (!stopped && early >= MANY) port.failing(null);
                    }
                }
                int code = p == null ? -1 : p.waitFor();
                synchronized (this) {
                    running = null;
                    if (stopped) return;
                    long rest = rest(steady);
                    if (early >= MANY) port.failing(code);
                    Log.w(DesktopCodes.TAG, "영상 해독 데몬이 끝남 (" + code + "): " + rest + "ms 뒤 다시");
                    long until = System.nanoTime() + rest * 1_000_000;
                    for (long left; !stopped && (left = until - System.nanoTime()) > 0; ) wait(left / 1_000_000 + 1);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 방금 끝났다.
     *
     * @param steady 한동안 살아 있었다
     * @return 다시 띄우기까지 쉴 시간 (ms)
     */
    long rest(boolean steady) {
        early = steady ? 0 : early + 1;
        if (early < MANY) return AGAIN_MS;
        return Math.min(REST_MAX_MS, REST_MS << Math.min(early - MANY, 10));
    }

    /** 데스크톱이 끝났다: 데몬을 끝내고 다시 띄우지 않는다. 쥔 것은 해독기뿐이라 바로 죽인다 */
    synchronized void stop() {
        stopped = true;
        if (running != null) port.kill();
        notifyAll();
    }
}
