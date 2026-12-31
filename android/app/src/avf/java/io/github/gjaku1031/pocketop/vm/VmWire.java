package io.github.gjaku1031.pocketop.vm;

import android.os.IBinder;
import android.os.Parcel;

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
    /** 듣는 쪽이 받는 것: 새 상태 */
    static final int CHANGED = IBinder.FIRST_CALL_TRANSACTION;
    /** 듣는 쪽이 받는 것: 우분투의 사건 (몇 번째로 켠 것인지, 이름, JSON). 같은 켜짐의 {@link #CHANGED} 뒤에 온다 */
    static final int EVENT = IBinder.FIRST_CALL_TRANSACTION + 1;

    private VmWire() { }

    static void write(Parcel p, VmStatus s) {
        p.writeString(s.state().name());
        p.writeString(s.why() == null ? null : s.why().kind().name());
        p.writeStringArray(s.why() == null ? null : s.why().args());
        p.writeInt(s.memMb());
        p.writeInt(s.cpus());
        p.writeInt(s.network() ? 1 : 0);
        p.writeInt(s.answers() ? 1 : 0);
        p.writeInt(s.limitMb());
        p.writeLong(s.run());
    }

    static VmStatus read(Parcel p) {
        VmClient.State state = VmClient.State.valueOf(p.readString());
        String kind = p.readString();
        String[] args = p.createStringArray();
        VmWhy why = kind == null ? null : new VmWhy(VmWhy.Kind.valueOf(kind), args);
        return new VmStatus(state, why, p.readInt(), p.readInt(), p.readInt() != 0, p.readInt() != 0, p.readInt(), p.readLong());
    }
}
