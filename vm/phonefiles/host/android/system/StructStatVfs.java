package android.system;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

public final class StructStatVfs {
    public final long f_frsize, f_blocks, f_bfree, f_bavail;

    StructStatVfs(MemorySegment s) {
        f_frsize = s.get(ValueLayout.JAVA_LONG, 8);
        f_blocks = s.get(ValueLayout.JAVA_LONG, 16);
        f_bfree = s.get(ValueLayout.JAVA_LONG, 24);
        f_bavail = s.get(ValueLayout.JAVA_LONG, 32);
    }
}
