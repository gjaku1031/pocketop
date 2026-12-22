package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 영상 해독 드라이버가 여는 소켓({@link VideoDecode#socket})에 지금 이어지는지. 멈춘 데몬의 대기 줄이 차면 잇기가 돌아오지 않을 수 있어
 * 따로 도는 스레드에서 잇고 기한까지만 기다린다. 돌아오지 않는 잇기가 있으면 새로 잇지 않고 그것을 다시 기다린다: 멈춘 스레드가 쌓이지 않는다
 */
final class VideoDecodeLink {
    /** 이만큼 기다려도 이어지지 않으면 이어지지 않는 것으로 본다 (밀리초). 듣고 있으면 바로 이어진다 */
    static final long WAIT_MS = 1000;
    /** 화면에 준 답을 다시 확인할 나이 (밀리초) */
    static final long FRESH_MS = 3000;

    private final InstallPort port;
    private final Runnable changed;
    private FutureTask<Boolean> connecting;
    /** 답을 아는 데스크톱. 새로 뜨면 앞의 답은 버린다 */
    private long desktop;
    /** 마지막 답. 아직 모르면 null */
    private Boolean answer;
    private long answeredAt;
    private boolean looking;

    /** @param changed 화면에 줄 답({@link #last})이 바뀌었다. 뒷 스레드에서 불린다 */
    VideoDecodeLink(InstallPort port, Runnable changed) {
        this.port = port;
        this.changed = changed;
    }

    /** @return 지금 이어진다. 길면 {@link #WAIT_MS} 를 기다리므로 뒷 스레드에서 */
    boolean ask() {
        FutureTask<Boolean> f;
        synchronized (this) {
            f = connecting;
            if (f == null || f.isDone()) {
                f = connecting = new FutureTask<>(() -> port.connects(VideoDecode.socket()));
                port.thread(f, "pocketop-video-link");
            }
        }
        try {
            return f.get(WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException | ExecutionException e) {
            Log.w("PocketopGuestInstall", "영상 해독 데몬에 이어지는지 알 수 없음: 안 되는 것으로 봄", e);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * 기다리지 않고 아는 답만. 모르거나 오래됐으면 뒤에서 확인하고, 답이 달라지면 알린다.
     *
     * @param desktop 도는 데스크톱을 가르는 값 ({@link VideoDecode#desktopStateAt})
     * @return 이어지는지. 이 데스크톱에서 아직 모르면 null
     */
    synchronized Boolean last(long desktop) {
        if (desktop != this.desktop) {
            this.desktop = desktop;
            answer = null;
        }
        if (!looking && (answer == null || port.now() - answeredAt >= FRESH_MS)) {
            looking = true;
            port.thread(() -> look(desktop), "pocketop-video-look");
        }
        return answer;
    }

    private void look(long asked) {
        boolean ok = ask(), tell;
        synchronized (this) {
            looking = false;
            // 그새 데스크톱이 새로 떴으면 이 답은 앞 것의 것이다: 화면이 다시 읽으며 새로 묻는다
            tell = asked != desktop || !Boolean.valueOf(ok).equals(answer);
            if (asked == desktop) {
                answer = ok;
                answeredAt = port.now();
            }
        }
        if (tell) changed.run();
    }
}
