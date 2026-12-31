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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 주소를 우분투의 데스크탑에 있는 기본 브라우저로 연다. 데스크탑이 아직이면 뜰 때까지 기다렸다가 새 탭으로 열고 그 창을 맨 앞에 둔다.
 * 한 번에 하나씩, 온 차례대로 한다.
 */
final class DesktopBrowser {
    /** 데스크탑이 뜨기를 기다리는 한도 (ms). 지금 판과 같다 */
    static final long WAIT_MS = 10 * 60_000;
    private static final long LOOK_MS = 500;

    private final Guest guest;
    private final Consumer<Boolean> shown;
    private final long waitMs;
    private final ExecutorService one = Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-gui-browser"));

    /**
     * 아직 아무것도 하지 않는다.
     *
     * @param guest  우분투
     * @param shown  브라우저가 맨 앞에 왔는지 (못 했으면 false). 뒷 스레드에서 불린다
     * @param waitMs 데스크탑을 기다리는 한도 (ms)
     */
    DesktopBrowser(Guest guest, Consumer<Boolean> shown, long waitMs) {
        this.guest = guest;
        this.shown = shown;
        this.waitMs = waitMs;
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
     * 세션의 유닛으로 돌린다: 데스크탑의 환경을 받고, 앱과의 연결이 끊겨도 끝까지 간다. {@code KillMode}: 스크립트가 뒤로 띄운 브라우저는 유닛이 끝나도
     * 남는다. 스크립트마다 제 한도가 있어 여기서는 끝나기만 기다린다
     */
    private boolean run(String script, String... args) throws IOException, InterruptedException {
        List<String> all = new ArrayList<>(List.of("--user", "--quiet", "--collect", "--wait", "--pipe", "--property=KillMode=process", "--", guest.script(script)));
        all.addAll(List.of(args));
        Process p = guest.start(new GuestCommand("/usr/bin/systemd-run", all.toArray(new String[0])).session().noInput().mergeError());
        String said = new String(Guest.readAll(p.getInputStream()), StandardCharsets.UTF_8).trim();
        int code = p.waitFor();
        if (code != 0) Log.w(DesktopCodes.TAG, script + ": 끝 코드 " + code + (said.isEmpty() ? "" : ", " + io.github.gjaku1031.pocketop.log.LogRedact.redact(said)));
        return code == 0;
    }
}
