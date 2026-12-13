package io.github.gjaku1031.pocketop.guest;

import java.util.ArrayList;
import java.util.List;

/** 무엇이 불렸는지만 적는다 */
final class FakePrograms implements GuestInstall.Programs {
    final List<String> did = new ArrayList<>();

    @Override public Runnable hold() { did.add("down"); return () -> did.add("up"); }
    @Override public void changed() { did.add("changed"); }
    @Override public void ubuntuOff() { did.add("ubuntu off"); }
    @Override public void workDone() { did.add("work done"); }
}
