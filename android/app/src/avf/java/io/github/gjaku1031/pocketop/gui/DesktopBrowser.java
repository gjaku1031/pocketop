package io.github.gjaku1031.pocketop.gui;

import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.guest.GuestCommand;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.web.WebUrls;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * 주소를 우분투의 데스크탑에 있는 기본 브라우저로 연다. 데스크탑이 아직이면 뜰 때까지 기다렸다가 새 탭으로 열고 그 창을 맨 앞에 둔다.
 * 한 번에 하나씩, 온 차례대로 한다.
 */
final class DesktopBrowser {
    /** 데스크탑이 뜨기를 기다리는 한도 (ms). 지금 판과 같다 */
    static final long WAIT_MS = 10 * 60_000;
    private static final long LOOK_MS = 500;
    /** 스크립트 하나의 한도 (초). 스크립트가 스스로 기다리는 것을 다 더해도 1분이 안 된다. 지나면 systemd 가 스크립트만 끝낸다 */
    static final int MOST_SECONDS = 90;
    /** systemd-run 이나 relay 가 멎었을 때. 앞의 한도가 먼저다 */
    private static final long STUCK_MS = (MOST_SECONDS + 15) * 1000L;

    private final Guest guest;
    private final Consumer<Boolean> shown;
    private final long waitMs;
    private final long stuckMs;
    private final ExecutorService one = Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-gui-browser"));

    /**
     * 아직 아무것도 하지 않는다.
     *
     * @param guest  우분투
     * @param shown  브라우저가 맨 앞에 왔는지 (못 했으면 false). 뒷 스레드에서 불린다
     * @param waitMs 데스크탑을 기다리는 한도 (ms)
     */
    DesktopBrowser(Guest guest, Consumer<Boolean> shown, long waitMs) { this(guest, shown, waitMs, STUCK_MS); }

    /** 시험은 멎은 것을 짧게 기다린다 */
    DesktopBrowser(Guest guest, Consumer<Boolean> shown, long waitMs, long stuckMs) {
        this.guest = guest;
        this.shown = shown;
        this.waitMs = waitMs;
        this.stuckMs = stuckMs;
    }

    /** @param url 열 주소. 비었으면 브라우저를 앞으로 가져오기만 한다 */
    void open(String url) {
        long until = SystemClock.elapsedRealtime() + waitMs;
        one.execute(() -> shown.accept(show(url == null ? "" : url, until)));
    }

    @NotShown("로그")
    private boolean show(String url, long until) {
        try {
            while (!guest.desktopUp()) {
                if (SystemClock.elapsedRealtime() > until) {
                    Log.w(DesktopCodes.TAG, "데스크탑이 뜨지 않아 브라우저를 열지 못함");
                    return false;
                }
                Thread.sleep(LOOK_MS);
            }
            if (!url.isEmpty()) {
                if (!WebUrls.allowed(url)) Log.w(DesktopCodes.TAG, "브라우저에 열지 않는 주소");
                else if (run("pocketop-browser", url)) Log.i(DesktopCodes.TAG, "브라우저에 엶: " + WebUrls.forLog(url));
            }
            return run("pocketop-toggle", "browser", "front");
        } catch (IOException e) {
            Log.w(DesktopCodes.TAG, "브라우저를 열지 못함", e);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * 세션의 유닛으로 돌리는 인자들: 데스크탑의 환경을 받고, 앱과의 연결이 끊겨도 끝까지 간다. {@code KillMode}: 스크립트가 뒤로 띄운 브라우저는 유닛이 끝나도
     * 남는다. {@code expand-environment}: 그러지 않으면 systemd 가 주소 안의 <code>${이름}</code> 을 세션의 값으로 바꾼다. 남이 만든 링크가 그 값을
     * 밖으로 내보낼 수 있다
     */
    static List<String> unit(String script, String... args) {
        List<String> all = new ArrayList<>(List.of("--user", "--quiet", "--collect", "--wait", "--pipe", "--expand-environment=no",
                "--property=KillMode=process", "--property=RuntimeMaxSec=" + MOST_SECONDS, "--", script));
        all.addAll(List.of(args));
        return all;
    }

    private boolean run(String script, String... args) throws IOException, InterruptedException {
        Process p = guest.start(new GuestCommand("/usr/bin/systemd-run", unit(guest.script(script), args).toArray(new String[0])).session().noInput().mergeError());
        // 읽기는 멎은 것을 끊어 주지 않는다: 따로 읽고 끝나는 것을 기다린다
        FutureTask<byte[]> output = new FutureTask<>(() -> Guest.readAll(p.getInputStream()));
        Thread reader = new Thread(output, "pocketop-gui-browser-read");
        reader.setDaemon(true);
        reader.start();
        byte[] bytes;
        try {
            bytes = output.get(stuckMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            Log.w(DesktopCodes.TAG, script + ": 끝나지 않아 그만둠");
            return false;
        } catch (ExecutionException e) {
            throw new IOException(e.getCause());
        } finally {
            if (!output.isDone()) p.destroy();
        }
        String said = new String(bytes, StandardCharsets.UTF_8).trim();
        int code = p.waitFor();
        if (code != 0) Log.w(DesktopCodes.TAG, script + ": 끝 코드 " + code + (said.isEmpty() ? "" : ", " + io.github.gjaku1031.pocketop.log.LogRedact.redact(said)));
        return code == 0;
    }
}
