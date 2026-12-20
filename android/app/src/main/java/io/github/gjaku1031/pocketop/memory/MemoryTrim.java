package io.github.gjaku1031.pocketop.memory;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 뒤 안드로이드 앱 정리의 셸 명령과 그 출력 읽기. 안드로이드 API 를 쓰지 않는다 (JVM 시험).
 * <p>
 * {@code am kill-all} 은 뒤에서 쉬는(캐시된) 프로세스만 죽인다: 보이는 앱·포그라운드 서비스(Pocketop 자신)·알림을 내는 앱의 서비스는 남는다.
 * 데스크탑(:wayland)은 묶은 곳이 있어야 쉬는 프로세스가 아니다: 화면이 없을 때는 {@code gui.CompositorHold} 가 묶는다 (F-150).
 * force-stop 이 아니라 앱은 다음에 열 때 그냥 다시 뜨고, 예약 작업·알림도 막히지 않는다.
 * 정리 전후 MemAvailable 은 같은 셸에서 읽는다: 죽은 프로세스의 메모리가 돌아오기까지 잠깐 쉰다.
 */
public final class MemoryTrim {
    private MemoryTrim() { }

    /** 정리한 뒤 MemAvailable 을 다시 읽기까지 (12-02 손으로 해 본 값: 몇 초 안에 2GB 가 돌아왔다) */
    static final int SETTLE_SEC = 3;

    /** 셸 하나로: 전 MemAvailable, 정리, 쉼, 후 MemAvailable */
    public static final String COMMAND = "grep MemAvailable /proc/meminfo; am kill-all; sleep " + SETTLE_SEC + "; grep MemAvailable /proc/meminfo";

    /**
     * 정리 전후 MemAvailable.
     *
     * @param beforeKb 정리 전 (kB)
     * @param afterKb  정리하고 {@link #SETTLE_SEC}초 쉰 뒤 (kB)
     */
    public record Result(long beforeKb, long afterKb) {
        /**
         * 정리로 늘어난 메모리.
         *
         * @return MB. 그 사이 다른 앱이 써서 줄었으면 음수
         */
        public long gainedMb() { return (afterKb - beforeKb) / 1024; }
    }

    private static final Pattern AVAILABLE = Pattern.compile("MemAvailable:\\s*(\\d+)\\s*kB");

    /**
     * {@link #COMMAND} 의 출력에서 첫·마지막 MemAvailable 을 읽는다.
     *
     * @param out 셸 출력 (null 이면 빈 글로 본다)
     * @return 전후 값. MemAvailable 줄이 둘보다 적으면 null
     */
    public static Result parse(String out) {
        List<Long> kb = new ArrayList<>();
        Matcher m = AVAILABLE.matcher(out == null ? "" : out);
        while (m.find()) kb.add(Long.parseLong(m.group(1)));
        if (kb.size() < 2) return null;
        return new Result(kb.get(0), kb.get(kb.size() - 1));
    }

    /**
     * 로그 한 줄로 쓴다: "kill-all (모니터 붙음): MemAvailable 2277MB → 4277MB (+2000MB)".
     *
     * @param why 계기 (예: "모니터 붙음", "30분 주기")
     * @param r   {@link #parse} 가 읽은 값
     * @return 로그 한 줄 (화면에 보이지 않는다)
     */
    public static String describe(String why, Result r) {
        long gained = r.gainedMb();
        return "kill-all (" + why + "): MemAvailable " + r.beforeKb() / 1024 + "MB → " + r.afterKb() / 1024 + "MB ("
                + (gained >= 0 ? "+" : "") + gained + "MB)";
    }
}
