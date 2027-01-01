package io.github.gjaku1031.pocketop.vm;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.util.Log;

/**
 * 가상 머신이 켜져 있는 동안 우분투가 밖으로 거는 길을 알려 줄 쪽({@link #SERVICE})을 묶어 둔다. 우분투는 켜질 때 밖이 막혀 있어, 알려 줄 쪽이 없으면
 * 아무것도 받지 못한다. 가상 머신을 쥔 프로세스가 묶으므로 명령, 감시 작업, 화면 가운데 무엇이 켰든, 앱의 서비스가 떠 있든 아니든 있다.
 * 그쪽은 앱의 메인 프로세스에서 돌고, 죽으면 안드로이드가 다시 띄운다. 한 스레드에서만 부른다.
 */
final class WayHold {
    /** {@code net} 은 이 패키지에 기대므로 이름으로만 안다 */
    static final String SERVICE = "io.github.gjaku1031.pocketop.net.WayService";
    private static final String TAG = "PocketopVm";

    /** 그쪽을 묶고 푸는 길 */
    interface Binding {
        /** 띄우고 붙잡는다. 죽으면 다시 뜬다 */
        void bind();

        /** 놓는다 */
        void unbind();
    }

    private final Binding binding;
    private boolean held;

    WayHold(Binding binding) { this.binding = binding; }

    /**
     * 폰에서 쓰는 것을 만든다.
     *
     * @param c 아무 Context
     */
    WayHold(Context c) { this(new ServiceBinding(c.getApplicationContext())); }

    /** @param live 가상 머신이 켜져 있거나 켜고 끄는 중인지 ({@link VmStatus#live}) */
    void live(boolean live) {
        if (live == held) return;
        held = live;
        if (live) binding.bind();
        else binding.unbind();
    }

    /** 안드로이드의 서비스 묶기 */
    private record ServiceBinding(Context app) implements Binding, ServiceConnection {
        @Override public void bind() {
            if (!app.bindService(new Intent().setClassName(app, SERVICE), this, Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT))
                Log.e(TAG, "우분투의 길을 알려 줄 쪽을 띄우지 못함");
        }

        @Override public void unbind() { app.unbindService(this); }

        @Override public void onServiceConnected(ComponentName name, IBinder b) { Log.i(TAG, "우분투의 길을 알려 줄 쪽이 뜸"); }

        /** 안드로이드가 스스로 다시 띄우고 다시 묶는다 */
        @Override public void onServiceDisconnected(ComponentName name) { Log.w(TAG, "우분투의 길을 알려 줄 쪽이 죽음"); }
    }
}
