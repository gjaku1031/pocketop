package io.github.gjaku1031.pocketop;

import android.util.Log;

import io.github.gjaku1031.pocketop.monitorapp.MonitorApps;
import io.github.gjaku1031.pocketop.update.Updater;
import io.github.gjaku1031.pocketop.vm.VmPort;

import java.io.Closeable;
import java.io.IOException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 앱을 설치하는 동안 우분투를 붙잡는다. 시스템 설치 창이 사람을 기다리는 사이 가상 머신이 다시 켜지면 설치하는 순간 전원이 끊긴다:
 * 가상 머신은 누가 켜라고 해도 거절하고, 모니터에는 까닭을 보인다.
 */
final class UpdateHold implements Updater.Hold {
    private final VmPort vm;
    private final Supplier<MonitorApps> monitor;
    private final Consumer<Runnable> main;
    private Closeable held;
    /** 까닭을 보이고 있는 곳. 메인 스레드에서만 */
    private MonitorApps shown;
    /** 다른 까닭이 있으면 그대로 두고, 없어지면 제 것을 건다: 사람이 데스크탑을 꺼 두었다 타일로 켜면 제 까닭도 지워져 있다 */
    private final Runnable show = () -> { if (shown.hold() == null) shown.hold(R.string.notice_updating, null); };

    /**
     * 만들기만 한다. 앱의 모든 프로세스에서 불린다.
     *
     * @param vm      가상 머신
     * @param monitor 모니터 앱. 세션이 아직 없으면 null 을 준다
     * @param main    메인 스레드로 보내는 길
     */
    UpdateHold(VmPort vm, Supplier<MonitorApps> monitor, Consumer<Runnable> main) {
        this.vm = vm;
        this.monitor = monitor;
        this.main = main;
    }

    @Override public void on() {
        main.accept(() -> {
            shown = monitor.get();
            if (shown == null) return;
            shown.addObserver(show);
            show.run();
        });
        try {
            Closeable h = vm.hold();
            synchronized (this) {
                held = h;
            }
        } catch (IOException e) {
            Log.w("Pocketop", "설치하는 동안 가상 머신을 붙잡지 못함", e);
        }
    }

    @Override public void off() {
        Closeable h;
        synchronized (this) {
            h = held;
            held = null;
        }
        try {
            if (h != null) h.close();   // 데스크탑이 돌아오며 켤 수 있게 먼저 푼다
        } catch (IOException e) {
            Log.w("Pocketop", "붙잡은 가상 머신을 풀지 못함", e);
        }
        if (shown == null) return;
        shown.removeObserver(show);
        shown.release(R.string.notice_updating);
        shown = null;
    }
}
