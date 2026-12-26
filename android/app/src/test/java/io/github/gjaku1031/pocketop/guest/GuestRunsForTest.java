package io.github.gjaku1031.pocketop.guest;

import java.util.List;
import java.util.function.Supplier;

/** 다른 패키지의 시험이 끝난 {@link GuestRun} 을 만드는 길 */
public final class GuestRunsForTest {
    private GuestRunsForTest() { }

    /** @param failure 안 된 까닭, 됐으면 null */
    public static GuestRun ended(Supplier<String> failure, List<String> log) {
        GuestRun r = new GuestRun();
        r.end(failure, log);
        return r;
    }
}
