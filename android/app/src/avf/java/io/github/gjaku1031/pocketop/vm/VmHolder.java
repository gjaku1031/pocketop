package io.github.gjaku1031.pocketop.vm;

import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;

import java.util.function.Consumer;

/** 켜라는 말을 거절해 달라고 한 쪽을 지켜본다. 그쪽이 풀지 못하고 죽으면 대신 푼다. 바라는 쪽은 하나뿐이다: 앱의 업데이트 */
final class VmHolder {
    private final Consumer<Boolean> door;
    private final IBinder.DeathRecipient died = () -> hold(false, null);
    private IBinder holder;

    /** @param door 거절할지를 듣는 쪽 ({@link VmEngine#hold}) */
    VmHolder(Consumer<Boolean> door) { this.door = door; }

    synchronized void hold(boolean on, IBinder by) {
        if (holder != null) holder.unlinkToDeath(died, 0);
        holder = null;
        if (on) {
            try {
                by.linkToDeath(died, 0);
                holder = by;
            } catch (RemoteException e) {
                Log.i("PocketopVm", "붙잡자마자 죽음");
            }
        }
        Log.i("PocketopVm", holder != null ? "켜라는 말을 거절함" : "켜라는 말을 다시 들음");
        door.accept(holder != null);
    }
}
