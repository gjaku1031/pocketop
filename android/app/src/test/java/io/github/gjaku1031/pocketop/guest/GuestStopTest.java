package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** rootfs 를 갈아 끼우기 전에 게스트 프로그램이 끝났는지 보는 것 (#17). 가짜 /proc 와 흐르지 않는 시계로 */
class GuestStopTest {
    @TempDir Path proc;
    private final List<String> sent = new ArrayList<>();
    private long now;
    /** 이 때가 되면 할 일 */
    private final java.util.TreeMap<Long, Runnable> at = new java.util.TreeMap<>();
    private GuestStop stop;

    @BeforeEach void make() {
        stop = new GuestStop(proc, new File("/data/user/0/app.pkg/files/linuxfs"), (pid, sig) -> { sent.add(pid + ":" + sig); if (sig == dies) end(pid); },
                ms -> { now += ms; while (!at.isEmpty() && at.firstKey() <= now) at.pollFirstEntry().getValue().run(); });
    }

    private int dies;

    private void process(int pid, String exe) {
        try {
            Files.createDirectories(proc.resolve("" + pid));
            Files.createSymbolicLink(proc.resolve(pid + "/exe"), Path.of(exe));
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private void end(int pid) {
        try { Files.deleteIfExists(proc.resolve(pid + "/exe")); } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private void guest(int pid) { process(pid, "/data/data/app.pkg/files/linuxfs/usr/bin/kwin"); }

    @Test void 게스트_프로그램만_센다() throws Exception {
        guest(10);
        process(11, "/system/bin/app_process64");
        process(12, "/data/data/app.pkg/files/linuxfs.new/usr/bin/bash");
        Files.createDirectories(proc.resolve("13"));   // 읽을 수 없는 남의 프로세스
        Files.createDirectories(proc.resolve("self"));
        assertEquals(Set.of(10), stop.running());
    }

    @Test void 스스로_끝날_때까지_기다리고_신호를_보내지_않는다() throws Exception {
        guest(10);
        at.put(6_000L, () -> end(10));
        assertEquals(Set.of(), stop.await());
        assertEquals(List.of(), sent);
        assertEquals(6_000, now);
    }

    @Test void 안_끝나면_끝내_달라고_하고_그래도_안_끝나면_죽인다() throws Exception {
        guest(10);
        dies = 9;
        assertEquals(Set.of(), stop.await());
        assertEquals(List.of("10:15", "10:9"), sent);
    }

    @Test void 끝내_남으면_그것을_알린다() throws Exception {
        guest(10);
        assertEquals(Set.of(10), stop.await());
    }

    @Test void 그_사이_새로_뜬_짧은_명령은_남은_것으로_세지_않는다() throws Exception {
        guest(10);
        at.put(3_000L, () -> { end(10); guest(20); });
        assertEquals(Set.of(), stop.await());
    }
}
