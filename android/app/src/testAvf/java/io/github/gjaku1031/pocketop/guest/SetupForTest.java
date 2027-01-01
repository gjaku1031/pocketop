package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.vm.Net;
import io.github.gjaku1031.pocketop.vm.VmDisks;
import io.github.gjaku1031.pocketop.vm.VmFacts;
import io.github.gjaku1031.pocketop.vm.VmPort;

import java.io.File;
import java.util.concurrent.Executor;

/** 다른 패키지의 시험이 진짜 {@link AvfSetup} 을 폰 없이 쓴다 */
public final class SetupForTest {
    /** 켜져 있으면 모바일 데이터다 */
    public boolean metered;

    public AvfSetup make(VmDisks disks, VmPort vm, AvfSetup.Grants grants, Executor worker) {
        return new AvfSetup(new AvfSetup.Phone() {
            @Override public void keepAlive() { }
            @Override public void main(Runnable r) { r.run(); }
            @Override public Net net() { return metered ? Net.METERED : Net.FREE; }
            @Override public void clearNotice() { }
            @Override public long free() { return 1L << 40; }
            @Override public long used(File f) { return 0; }
            @Override public VmFacts.Size size() { return new VmFacts.Size(700 << 20, 1L << 31); }
            @Override public String unable() { return null; }
            @Override public boolean alone() { return false; }
            @Override public String videoUnable() { return null; }
            @Override public boolean videoWanted() { return false; }
            @Override public String video() { return null; }
        }, disks, vm, grants, new GuestWork(), worker);
    }
}
