package io.github.gjaku1031.pocketop.gui;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;

/**
 * 메인 프로세스가 죽었다 서비스만 되살아난 동안, 돌고 있던 컴포지터 프로세스(:wayland)를 붙잡아 둔다 (F-150).
 * <p>
 * 평소 :wayland 를 묶는 것은 화면의 {@link GuiClient} 하나다. 메인이 죽으면 그 묶음도 없어지고, 화면을 다시 열기 전에는 아무도 묶지 않는다.
 * 묶은 곳 없는 :wayland 는 안드로이드에게 쉬는 프로세스라, 우리 메모리 정리({@code memory.MemoryTrim} 의 am kill-all)나
 * 메모리가 모자란 안드로이드가 데스크탑째 죽인다. 그래서 {@code PocketopService} 가 뜰 때 이미 돌고 있으면 같이 묶는다.
 * <p>
 * 돌고 있지 않으면 묶지 않는다: 데스크탑을 쓰지 않는 사람의 컴포지터를 띄우게 된다. 프로세스가 내려가면(데스크탑 끄기, 다시 띄우기) 바로 푼다:
 * 묶은 채 두면 안드로이드가 사용자가 끈 컴포지터를 다시 띄운다. 다시 띄우는 것은 {@link GuiClient} 의 몫이다. 메인 스레드 전용.
 */
public final class CompositorHold {
    /** 안드로이드 쪽. 시험은 가짜 */
    interface Port {
        /** :wayland 프로세스가 돌고 있나 */
        boolean running();
        /** 묶는다. 프로세스가 내려가면 메인 스레드에서 gone */
        void bind(Runnable gone);
        void unbind();
    }

    private final Port port;
    private boolean held;

    CompositorHold(Port port) { this.port = port; }

    /**
     * 묶지 않은 채로 만든다.
     *
     * @param c 아무 Context (앱 Context 로 묶는다)
     */
    public CompositorHold(Context c) { this(new AndroidPort(c.getApplicationContext())); }

    /** 돌고 있는 컴포지터가 있으면 묶는다. 이미 묶었으면 그대로 */
    public void holdIfRunning() {
        if (held || !port.running()) return;
        held = true;
        Log.i(DesktopCodes.TAG, "돌고 있는 컴포지터를 세션 서비스가 묶음 (메인 프로세스만 다시 뜸)");
        port.bind(this::release);
    }

    /** 묶음을 푼다 (프로세스가 내려가도 불린다). 묶지 않았으면 그대로 */
    public void release() {
        if (!held) return;
        held = false;
        port.unbind();
    }

    private static final class AndroidPort implements Port, ServiceConnection {
        private final Context app;
        private Runnable gone;

        AndroidPort(Context app) { this.app = app; }

        /** 매니페스트의 GuiService 의 android:process. 안드로이드는 제 uid 의 프로세스만 알려 준다 */
        @Override public boolean running() {
            java.util.List<ActivityManager.RunningAppProcessInfo> all = app.getSystemService(ActivityManager.class).getRunningAppProcesses();
            if (all != null) for (ActivityManager.RunningAppProcessInfo p : all)
                if (p.uid == Process.myUid() && p.processName.equals(app.getPackageName() + ":wayland")) return true;
            return false;
        }

        /** GuiClient 와 같은 깃발: 메인 프로세스(포그라운드 서비스)만큼 중요해진다 */
        @Override public void bind(Runnable gone) {
            this.gone = gone;
            app.bindService(new Intent(app, GuiService.class), this, Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT);
        }

        @Override public void unbind() { app.unbindService(this); }

        @Override public void onServiceConnected(ComponentName n, IBinder b) { }
        @Override public void onServiceDisconnected(ComponentName n) { gone.run(); }
        @Override public void onBindingDied(ComponentName n) { gone.run(); }
    }
}
