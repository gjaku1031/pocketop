package io.github.gjaku1031.pocketop.vm;

import java.io.File;
import java.io.IOException;

/** 다른 패키지의 시험이 진짜 {@link VmDisks} 를 작은 크기로 쓰고, 켜는 쪽처럼 디스크를 바꾼다 */
public final class DisksForTest {
    private DisksForTest() { }

    public static VmDisks small(File dir) { return new VmDisks(dir, 1 << 14, 1 << 15); }

    /**
     * @param fresh   사람이 허락한 것. 허락이 없으면 null
     * @param between 바꾸는 걸음 사이마다 부른다. 여기서 던지면 그 자리에서 끊긴 것이다
     */
    public static void renew(VmDisks d, VmDisks.Fresh fresh, Runnable between) throws IOException {
        d.between = between;
        d.renew(() -> fresh);
    }
}
