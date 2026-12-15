package io.github.gjaku1031.pocketop.connect;

import android.os.Handler;
import android.os.Looper;

import io.github.gjaku1031.pocketop.guest.DesktopBarWidget;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 연결 창의 머신 목록과 마지막 확인 값 (#372, 사용자 12-05: 창을 열 때 새로 재며 느리게 펼쳐지지 않게).
 * 뒤에서 {@link #SLOW_MS}마다 게스트 ~/.ssh/config 의 머신을 모두 확인해 두고({@link MachineCheck#check}, 붙여 둔 ssh 위에서),
 * 창이 열려 있는 동안은 {@link #FAST_MS}마다. 창은 마지막 값을 바로 그린다. 시작·멈춤·읽기는 메인 스레드에서.
 * 값을 보일 위 막대가 데스크탑에 없으면 확인하지 않는다: 사용자의 서버에 까닭 없이 로그인 기록을 쌓지 않는다 (#144).
 * 창이 닫혀 있을 때의 확인은 붙은 머신 밖의 연결을 끝나면 닫는다 ({@link MachineLink#closeAfterCheck}, #377).
 */
public final class MachineDirectory {
    /** 창이 닫혀 있을 때 · 열려 있을 때 확인 박자 */
    public static final long SLOW_MS = 45_000, FAST_MS = 5_000;
    /** 확인하는 머신 수 상한 (연결 창이 보이는 수와 같다) */
    public static final int MAX_HOSTS = 8;

    private static final ExecutorService IO = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "pocketop-connect");
        t.setDaemon(true);
        return t;
    });

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable changed;
    private List<String> hosts = Collections.emptyList();
    private final Map<String, MachineCheck.Info> last = new HashMap<>();
    private boolean running, fast, busy, on;

    /** changed = 목록이나 값이 바뀜 (메인 스레드) */
    public MachineDirectory(Runnable changed) { this.changed = changed; }

    private final Runnable tick = this::tick;

    public void start() {
        if (running) return;
        running = true;
        main.removeCallbacks(tick);
        main.post(tick);
    }

    public void stop() {
        running = false;
        main.removeCallbacks(tick);
    }

    /** 창이 열림·닫힘. 열릴 땐 곧바로 한 번 (돌던 확인이 없으면) */
    public void setFast(boolean on) {
        if (fast == on) return;
        fast = on;
        if (on && running && !busy) { main.removeCallbacks(tick); main.post(tick); }
        if (!on) IO.execute(MachineLink::closeUnkept);   // 창이 닫힘: 붙은 머신 밖의 연결은 닫는다 (#377)
    }

    /** 앱이 머신들을 보는 우분투인가. 새 우분투와 확장 ssh 로 옮긴 우분투에서는 앱이 로그인하지 않고 연결 칩도 없다 (#144) */
    public boolean on() { return on; }

    /** 지금 아는 머신들 (~/.ssh/config 차례, 상한 {@link #MAX_HOSTS} 넘는 것 포함) */
    public List<String> hosts() { return hosts; }

    /** 그 머신의 마지막 확인 값 (아직이면 null) */
    public MachineCheck.Info get(String host) { return last.get(host); }

    private void tick() {
        if (!running || busy) return;
        busy = true;
        boolean open = fast;
        IO.execute(() -> {
            boolean ours = LinuxRuntime.herdrHome();
            List<String> hs = ours && (open || DesktopBarWidget.placed()) ? MachineCheck.hosts() : Collections.emptyList();
            main.post(() -> {
                if (!hs.equals(hosts) || on != ours) { hosts = hs; on = ours; changed.run(); }
            });
            List<String> shown = hs.size() > MAX_HOSTS ? new ArrayList<>(hs.subList(0, MAX_HOSTS)) : hs;
            CountDownLatch done = new CountDownLatch(shown.size());
            for (String h : shown) IO.execute(() -> {
                try {
                    MachineCheck.Info info = MachineCheck.check(h, open);
                    main.post(() -> { last.put(h, info); changed.run(); });
                } finally {
                    done.countDown();
                }
            });
            try { done.await(30, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            main.post(() -> {
                busy = false;
                if (running) main.postDelayed(tick, fast ? FAST_MS : SLOW_MS);
            });
        });
    }
}
