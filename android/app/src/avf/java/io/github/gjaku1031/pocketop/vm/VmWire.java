package io.github.gjaku1031.pocketop.vm;

import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/** {@link VmService} 와 {@link VmClient} 사이의 Binder 부름. 두 쪽이 같은 앱이라 판을 맞출 일이 없다 */
final class VmWire {
    /** 상태를 들을 Binder 를 받는다: 바로 한 번, 그 뒤로 바뀔 때마다 {@link #CHANGED} 와 {@link #EVENT} */
    static final int WATCH = IBinder.FIRST_CALL_TRANSACTION;
    /** 끈다 (기다리지 않을지) */
    static final int STOP = IBinder.FIRST_CALL_TRANSACTION + 1;
    /** 게스트의 포트에 붙어 소켓을 준다 (포트) */
    static final int DIAL = IBinder.FIRST_CALL_TRANSACTION + 2;
    /** 공유 창을 준다 */
    static final int WINDOW = IBinder.FIRST_CALL_TRANSACTION + 3;
    /** 켜라는 말을 거절하기 시작하거나 그만둔다 (그럴지, 바란 쪽의 Binder). 바란 쪽이 죽으면 스스로 그만둔다 */
    static final int HOLD = IBinder.FIRST_CALL_TRANSACTION + 4;
    /** 모니터가 없어도 폰을 깨워 둘지 (그럴지). 말하지 않으면 깨워 둔다 */
    static final int AWAKE = IBinder.FIRST_CALL_TRANSACTION + 5;
    /** 안드로이드가 앱의 메모리에 한도를 거는지 ({@link VmHints}). 셸이 알 때만 온다 */
    static final int LIMITED = IBinder.FIRST_CALL_TRANSACTION + 6;
    /** 폰의 램을 스왑으로 쓸지 고른다 ({@link SwapPlan.Choice} 의 이름). 답은 안 된 까닭(로그용), 됐으면 null */
    static final int SWAP = IBinder.FIRST_CALL_TRANSACTION + 7;
    /** 쉬는 앱을 정리했다 (는 메모리 MB, 못 했으면 음수). {@link #ROOM} 의 답 */
    static final int ROOM_MADE = IBinder.FIRST_CALL_TRANSACTION + 8;
    /** 듣는 쪽이 받는 것: 새 상태 */
    static final int CHANGED = IBinder.FIRST_CALL_TRANSACTION;
    /** 듣는 쪽이 받는 것: 우분투의 사건 (몇 번째로 켠 것인지, 이름, JSON). 같은 켜짐의 {@link #CHANGED} 뒤에 온다 */
    static final int EVENT = IBinder.FIRST_CALL_TRANSACTION + 1;

    /** 듣는 쪽이 받는 것: 폰의 메모리가 모자라니 쉬는 앱을 정리해 달라. 할 수 있는 쪽(메인 프로세스의 {@link PhoneSpare})만 듣는다 */
    static final int ROOM = IBinder.FIRST_CALL_TRANSACTION + 2;

    /** 설치를 부른 쪽이 받는 것: 디스크를 만들 허락을 가져간다 ({@link VmDisks.Permit}). 답은 {@link VmDisks.Fresh} 의 이름이고, 없으면 null */
    static final int TAKE = IBinder.FIRST_CALL_TRANSACTION;

    private VmWire() { }

    /** @return 저쪽 프로세스에 물어보는 허락. 저쪽이 죽었으면 허락도 없다 */
    static VmDisks.Permit permit(IBinder giver) {
        return () -> {
            Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            try {
                String name = giver.transact(TAKE, data, reply, 0) ? reply.readString() : null;
                return name == null ? null : VmDisks.Fresh.valueOf(name);
            } catch (RemoteException e) {
                return null;
            } finally {
                data.recycle();
                reply.recycle();
            }
        };
    }

    static void write(Parcel p, VmStatus s) {
        p.writeString(s.state().name());
        write(p, s.why());
        p.writeInt(s.memMb());
        p.writeInt(s.cpus());
        p.writeInt(s.network() ? 1 : 0);
        p.writeInt(s.answers() ? 1 : 0);
        p.writeInt(s.limitMb());
        p.writeLong(s.run());
        p.writeString(s.ubuntu().name());
        write(p, s.before());
        p.writeInt(s.lessMb());
        p.writeString(s.disk().name());
        p.writeString(s.swap().now().name());
        p.writeInt(s.swap().mb());
        p.writeInt(s.swap().heldMb());
        p.writeInt(s.ended().count());
        p.writeString(s.ended().last());
    }

    private static void write(Parcel p, VmWhy why) {
        p.writeString(why == null ? null : why.kind().name());
        p.writeStringArray(why == null ? null : why.args());
    }

    private static VmWhy why(Parcel p) {
        String kind = p.readString();
        String[] args = p.createStringArray();
        return kind == null ? null : new VmWhy(VmWhy.Kind.valueOf(kind), args);
    }

    static VmStatus read(Parcel p) {
        return new VmStatus(VmClient.State.valueOf(p.readString()), why(p), p.readInt(), p.readInt(), p.readInt() != 0, p.readInt() != 0, p.readInt(), p.readLong(),
                VmClient.Ubuntu.valueOf(p.readString()), why(p), p.readInt(), VmStatus.Disk.valueOf(p.readString()),
                new VmStatus.Swap(VmStatus.Swap.Now.valueOf(p.readString()), p.readInt(), p.readInt()),
                new VmStatus.Ended(p.readInt(), p.readString()));
    }
}
