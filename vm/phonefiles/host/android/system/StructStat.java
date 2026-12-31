package android.system;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/** arm64 리눅스의 struct stat */
public final class StructStat {
    static final int SIZE = 128;
    public final long st_dev, st_ino, st_nlink, st_size, st_blocks;
    public final int st_mode;
    public final StructTimespec st_atim, st_mtim, st_ctim;

    StructStat(MemorySegment s) {
        st_dev = s.get(ValueLayout.JAVA_LONG, 0);
        st_ino = s.get(ValueLayout.JAVA_LONG, 8);
        st_mode = s.get(ValueLayout.JAVA_INT, 16);
        st_nlink = s.get(ValueLayout.JAVA_INT, 20);
        st_size = s.get(ValueLayout.JAVA_LONG, 48);
        st_blocks = s.get(ValueLayout.JAVA_LONG, 64);
        st_atim = time(s, 72);
        st_mtim = time(s, 88);
        st_ctim = time(s, 104);
    }

    private static StructTimespec time(MemorySegment s, int at) {
        return new StructTimespec(s.get(ValueLayout.JAVA_LONG, at), s.get(ValueLayout.JAVA_LONG, at + 8));
    }
}
