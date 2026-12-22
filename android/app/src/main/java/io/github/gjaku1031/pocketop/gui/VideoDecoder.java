package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import java.io.IOException;

/**
 * 영상 해독 데몬(ADR-0085)을 데스크톱이 도는 동안 살려 둔다. 데몬이 죽으면 보던 영상은 드라이버가 6초까지 새 데몬을 기다렸다 이어 가므로
 * 곧바로 다시 띄운다. 어떤 영상이 데몬을 거듭 죽이면 조금 쉬었다 띄우되, 드라이버의 6초를 넘기지 않는다: 넘기면 함께 보던 다른 영상이 오류로 끝난다.
 * 게스트와 안드로이드를 만지는 일은 {@link Port} 가 한다 (단위 시험은 가짜로)
 */
final class VideoDecoder implements Runnable {
    interface Port {
        /** @return 데몬을 새로 띄운 것 */
        Process start() throws IOException;
        /** @return 흐른 시각 (ms) */
        long now();
    }

    /** 죽은 뒤 다시 띄우기까지 (ms) */
    static final long AGAIN_MS = 300;
    /** 이 창(ms) 안에 {@link #MANY} 번 죽으면 {@link #REST_MS} 를 쉰다 */
    static final long WINDOW_MS = 60_000, REST_MS = 3_000;
    static final int MANY = 5;

    private final Port port;
    private final long[] ends = new long[MANY];
    private int count;
    private Process running;
    private boolean stopped;

    VideoDecoder(Port port) { this.port = port; }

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
                        Log.w(GuiService.TAG, "영상 해독 데몬을 띄우지 못함", e);
                    }
                }
                int code = p == null ? -1 : p.waitFor();
                synchronized (this) {
                    running = null;
                    if (stopped) return;
                    long rest = rest(port.now());
                    Log.w(GuiService.TAG, "영상 해독 데몬이 끝남 (" + code + "): " + rest + "ms 뒤 다시");
                    long until = System.nanoTime() + rest * 1_000_000;
                    for (long left; !stopped && (left = until - System.nanoTime()) > 0; ) wait(left / 1_000_000 + 1);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 방금 끝났다. @return 다시 띄우기까지 쉴 시간 (ms) */
    long rest(long now) {
        if (count == MANY) System.arraycopy(ends, 1, ends, 0, MANY - 1);
        else count++;
        ends[count - 1] = now;
        if (count < MANY || now - ends[0] > WINDOW_MS) return AGAIN_MS;
        count = 0;
        return REST_MS;
    }

    /** 데스크톱이 끝났다: 데몬을 끝내고 다시 띄우지 않는다. 쥔 것은 해독기뿐이라 바로 죽인다 */
    synchronized void stop() {
        stopped = true;
        if (running != null) running.destroyForcibly();
        notifyAll();
    }
}
