package android.system;

public final class StructTimespec {
    public final long tv_sec, tv_nsec;

    StructTimespec(long sec, long nsec) {
        tv_sec = sec;
        tv_nsec = nsec;
    }
}
