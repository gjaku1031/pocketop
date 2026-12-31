package io.github.gjaku1031.pocketop.vm;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

import io.github.gjaku1031.pocketop.capability.Api;

import java.util.Locale;
import java.util.function.Supplier;

/**
 * 메인 프로세스만 아는 것을 가상 머신을 쥔 프로세스에 전한다: 설정 '화면 꺼져도 세션 유지' ({@link VmAwake}) 와, 안드로이드가 앱의 메모리에 한도를
 * 거는지 ({@link SwapPlan#allowMb}. 셸만 읽을 수 있고, 셸이 없으면 {@link AndroidVmPhone#appLimitMb} 가 스스로 정한다). 그 프로세스가 떠 있을 때만 붙는다: 전하려고 띄우지 않는다.
 * 메인 프로세스의 메인 스레드에서만 부른다.
 */
public final class VmHints {
    /** 한도를 묻지 못했을 때 다시 묻는 틈 (ms) 과 횟수: 셸 권한의 일꾼은 앱보다 늦게 뜬다 */
    private static final long ASK_MS = 60_000;
    private static final int ASK_TRIES = 3;

    private final Context app;
    private IBinder service;
    /** 전할 것. 아직 모르면 null */
    private Boolean keep;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** 셸에 묻는 길. 막히고, 닿지 못하면 null 을 준다 */
    private final Supplier<String> limiter;
    /** 앱의 메모리에 한도가 있는지. 셸에서 듣지 못했으면 null. 폰을 다시 켤 때까지 바뀌지 않는다고 친다 */
    private Boolean limited;
    private boolean asking;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder b) {
            service = b;
            send();
            ask(ASK_TRIES);
        }

        @Override public void onServiceDisconnected(ComponentName name) { service = null; }

        /** 서비스가 할 일을 마치고 내려갔다: 다음에 뜰 것에 붙으려면 새로 묶어야 한다 */
        @Override public void onBindingDied(ComponentName name) {
            service = null;
            app.unbindService(this);
            bind();
        }
    };

    /**
     * 가상 머신의 서비스가 뜨면 붙게 해 둔다.
     *
     * @param app     앱
     * @param limiter {@code am memory-limiter status} 의 출력을 셸로 읽는 길. 막혀도 되고, 읽지 못했으면 null
     */
    public VmHints(Context app, Supplier<String> limiter) {
        this.app = app;
        this.limiter = limiter;
        bind();
    }

    private void bind() { app.bindService(new Intent(app, VmService.class), connection, 0); }

    /**
     * 설정을 전한다. 서비스가 없으면 뜰 때 전한다.
     *
     * @param on 모니터가 없어도 깨워 둘지
     */
    public void keepAwake(boolean on) {
        if (keep != null && keep == on) return;
        keep = on;
        send();
    }

    private void send() {
        if (service == null) return;
        if (keep != null) send(VmWire.AWAKE, keep);
        if (limited != null) send(VmWire.LIMITED, limited);
    }

    private void send(int code, boolean on) {
        Parcel p = Parcel.obtain();
        try {
            p.writeInt(on ? 1 : 0);
            service.transact(code, p, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
            Log.i("PocketopVm", "전하는 사이 프로세스가 죽음: 다시 뜨면 전함");
        } finally {
            p.recycle();
        }
    }

    /** 한도가 있는지 묻는다. 한도가 없는 판이거나, 폰의 램을 스왑으로 쓰지 않는 폰이면 물을 것이 없다 */
    private void ask(int left) {
        if (!Api.android17() || AndroidVmPhone.limit() > Chip.SAFE_MB || limited != null || asking || service == null || left == 0) return;
        asking = true;
        new Thread(() -> {
            String out = limiter.get();
            if (out != null || left == 1) Log.i("PocketopVm", "앱의 메모리 한도: " + (out == null ? "셸이 없어 묻지 못함" : out.trim().replace('\n', ' ')));
            main.post(() -> {
                asking = false;
                if (out != null) {
                    limited = !none(out);
                    send();
                } else main.postDelayed(() -> ask(left - 1), ASK_MS);
            });
        }, "vm-limiter").start();
    }

    /**
     * 셸의 답이 한도가 없다는 말인지. 꺼져 있거나, 그런 명령이 없는 폰이다. 모르는 말이면 있다고 본다.
     *
     * @param out {@code am memory-limiter status} 의 출력. 없으면 null
     * @return 없다고 분명히 말했으면 true
     */
    static boolean none(String out) {
        if (out == null) return false;
        String s = out.toLowerCase(Locale.ROOT);
        return s.contains("disabled") || s.contains("unknown command");
    }
}
