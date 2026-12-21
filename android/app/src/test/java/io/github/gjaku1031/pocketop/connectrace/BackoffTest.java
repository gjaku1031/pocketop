package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.pacesetter.SfDump;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;

/** 못 버티는 고주사율에서 물러나기 (ADR-0075): 진짜 고리를 가짜 HAL·SF·시계로 돌리고, 기억은 진짜 파일에 */
class BackoffTest {
    static final long MS = RaceLoop.MS, SEC = 1_000 * MS;
    static final HalMode QHD60 = ModePickTest.QHD60, QHD144 = ModePickTest.QHD144, QHD120 = ModePickTest.QHD120, FHD120 = ModePickTest.FHD120;
    static final HalMode QHD72 = new HalMode(2560, 1440, 13_888_889, false), QHD75 = new HalMode(2560, 1440, 13_333_333, false), FHD72 = new HalMode(1920, 1080, 13_888_889, false);
    /** 지어낸 모니터 둘: 같은 모델, 일련번호만 다르다 */
    static final String ONE = "ABC,0x1234,0x11111111", TWO = "ABC,0x1234,0x22222222";

    @TempDir File dir;
    long now = 5 * SEC;
    /** 고리를 다음에 부를 때 */
    long wake;
    /** 폰이 잠들어 nanos 가 멈춘 동안 흐른 시간 */
    long asleep;
    int epoch;
    String monitorInfo = "";
    boolean connected;
    int active;
    /** SF 가 처음 모드로 읽는다 (경주에 짐) */
    boolean lose;
    List<HalMode> table = List.of(QHD60, QHD144, QHD120, FHD120);
    final List<String> calls = new ArrayList<>(), logs = new ArrayList<>();
    RaceLoop loop;

    final Hal hal = new Hal() {
        private void call(String s) { now += MS / 10; calls.add(s); }
        @Override public boolean connected() { call("connected"); return connected; }
        @Override public int configCount() { call("count"); return table.size(); }
        @Override public int activeConfig() { call("active"); return active; }
        @Override public HalMode mode(int i) { call("mode(" + i + ")"); return i < table.size() ? table.get(i) : null; }
        @Override public void setActiveConfig(int i) { call("set(" + i + ")"); active = i; }
    };

    File memory() { return new File(dir, "memory"); }
    File shown() { return new File(dir, "shown"); }

    /** 상주를 (다시) 띄운다 */
    void start(int hz) {
        Backoff b = new Backoff(hz, epoch, () -> now / MS, new BackoffFiles(memory(), shown(), e -> { throw new AssertionError(e); }));
        loop = new RaceLoop(hal, () -> new SfDump.ActiveMode(lose ? 0 : active, "2560x1440", 0), new RaceLoop.Clock() {
            @Override public long nanos() { return now; }
            @Override public long awakeOrAsleep() { return now + asleep; }
        }, () -> SamsungPlugHint.of("HIGH", monitorInfo), new RaceLoop.Report() {
            @Override public void log(boolean warn, String line) { logs.add(line); }
            @Override public void status(String line) { }
        }, b, hz, MS);
        wake = now;
        run(10 * MS);
    }

    @BeforeEach void start() { start(144); }

    /** 고리가 쉬겠다고 한 때까지는 깨우지 않는다 (운영의 parkNanos 처럼) */
    void run(long ns) {
        long until = now + ns;
        while (now < until) {
            if (now >= wake) {
                long rest = loop.tick();   // 부른 HAL 만큼 now 가 간다
                wake = now + Math.max(rest, MS / 10);
            }
            now = Math.max(now, Math.min(wake, until));
        }
    }

    /** 꽂고 heldNs 뒤에 끊긴다. 걸린 모드 (끊기기 전) */
    HalMode plug(String who, long heldNs) {
        monitorInfo = who;
        run(300 * MS);   // 화면보다 먼저 오는 신호
        calls.clear();
        connected = true;
        active = 0;
        run(heldNs);
        HalMode m = table.get(active);
        connected = false;
        monitorInfo = "";
        run(100 * MS);
        return m;
    }

    /** gap 만큼 비웠다가 */
    HalMode again(long gap, String who, long heldNs) { run(gap); return plug(who, heldNs); }

    HeldBack held() { return BackoffFiles.shown(shown()).inEpoch(epoch); }

    /** 이어서 두 번 못 버틴다. 두 번째가 끊긴 채로 끝난다 */
    void failTwice(String who) {
        assertEquals(QHD144, plug(who, 5 * SEC));
        assertEquals(QHD144, again(2 * SEC, who, 5 * SEC));
    }

    @Test void 이어서_두_번_못_버티면_다음_연결부터_걸지_않는다() {
        failTwice(ONE);
        assertEquals(QHD60, again(2 * SEC, ONE, 60 * SEC), "절반(72)이 없는 모니터");
        assertFalse(calls.toString().contains("set("), "모니터의 선호 모드 그대로");
        assertEquals(144, held().goalHz());
        assertEquals(60, held().usedHz());
        assertEquals(QHD60, again(3_600 * SEC, ONE, 60 * SEC), "그 뒤로도");
    }

    @Test void 한_번_떨어진_것으로는_물러나지_않는다() {
        // 붙은 몇 초 뒤 스스로 한 번 빠졌다 붙는 모니터
        for (int day = 0; day < 5; day++) {
            assertEquals(QHD144, again(100 * SEC, ONE, 5 * SEC));
            assertEquals(QHD144, again(2 * SEC, ONE, 600 * SEC));
        }
        assertFalse(memory().exists(), "기억할 것이 없다");
        assertFalse(shown().exists());
    }

    @Test void 사람이_뽑아_다시_붙지_않은_것은_세지_않는다() {
        for (int i = 0; i < 6; i++) assertEquals(QHD144, again(11 * SEC, ONE, 5 * SEC));
        assertFalse(shown().exists());
    }

    @Test void 잠든_폰에서_한참_뒤에_다시_꽂은_것도_세지_않는다() {
        for (int i = 0; i < 6; i++) {
            assertEquals(QHD144, again(SEC, ONE, 5 * SEC));
            asleep += 600 * SEC;   // nanos 는 1초만 갔다
        }
        assertFalse(shown().exists());
    }

    @Test void 스무_초를_버티면_셈이_지워진다() {
        plug(ONE, 5 * SEC);
        assertEquals(QHD144, again(2 * SEC, ONE, 21 * SEC));
        assertEquals(QHD144, again(2 * SEC, ONE, 5 * SEC));
        assertEquals(QHD144, again(2 * SEC, ONE, 5 * SEC), "버틴 뒤로는 한 번뿐");
        assertFalse(shown().exists());
        assertEquals(QHD60, again(2 * SEC, ONE, 5 * SEC), "이어서 두 번째");
    }

    @Test void 정확한_절반이_있으면_그것을_건다() {
        table = List.of(QHD60, FHD72, QHD75, QHD144, QHD72);
        failTwice(ONE);
        assertEquals(QHD72, again(2 * SEC, ONE, 60 * SEC), "75 도 1080p 72 도 아니다");
        assertEquals(72, held().usedHz());
        assertEquals(QHD72, again(100 * SEC, ONE, 60 * SEC), "다음에도");
    }

    @Test void 절반이_선호_모드보다_빠르지_않으면_걸지_않는다() {
        // 120 의 절반은 60: 선호 모드가 60 이다
        table = List.of(QHD60, QHD120, new HalMode(2560, 1440, 16_683_350, false));
        start(120);
        plug(ONE, 5 * SEC);
        again(2 * SEC, ONE, 5 * SEC);
        again(2 * SEC, ONE, 60 * SEC);
        assertFalse(calls.toString().contains("set("));
        assertEquals(120, held().goalHz());
    }

    @Test void 절반도_이어서_두_번_못_버티면_걸지_않는다() {
        table = List.of(QHD60, QHD144, QHD72);
        failTwice(ONE);
        assertEquals(QHD72, again(2 * SEC, ONE, 5 * SEC));
        assertEquals(QHD72, again(2 * SEC, ONE, 5 * SEC), "절반도 한 번으로는 물러나지 않는다");
        long half = held().at();
        assertEquals(QHD60, again(2 * SEC, ONE, 60 * SEC));
        assertEquals(60, held().usedHz());
        assertNotEquals(half, held().at(), "다시 물러났으니 알림도 다시");
        assertEquals(QHD60, again(100 * SEC, ONE, 60 * SEC));
    }

    @Test void 다른_모니터에는_하던_대로_건다() {
        failTwice(ONE);
        assertEquals(QHD144, again(2 * SEC, TWO, 60 * SEC), "같은 모델이어도 일련번호가 다르면 다른 모니터");
        assertFalse(held().now());
        again(100 * SEC, ONE, 5 * SEC);
        again(2 * SEC, ONE, 5 * SEC);
        assertEquals(QHD60, again(2 * SEC, ONE, 60 * SEC));
        assertTrue(held().now());
        assertEquals(QHD144, again(2 * SEC, TWO, 60 * SEC));
        assertFalse(held().now(), "설정 줄은 지금 모니터의 것만");
        assertEquals(1, held().count(), "기억은 남는다");
        assertEquals(QHD60, again(2 * SEC, ONE, 60 * SEC));
        assertTrue(held().now());
    }

    @Test void 번갈아_꽂은_두_모니터의_셈은_섞이지_않는다() {
        for (int i = 0; i < 6; i++) assertEquals(QHD144, again(2 * SEC, i % 2 == 0 ? ONE : TWO, 5 * SEC));
        assertFalse(shown().exists());
    }

    @Test void 진_연결이_끼면_이어서가_아니다() {
        plug(ONE, 5 * SEC);
        lose = true;   // 60 으로 붙어도 끊긴다: 고주사율 탓이 아니다
        again(2 * SEC, ONE, 5 * SEC);
        lose = false;
        assertEquals(QHD144, again(2 * SEC, ONE, 5 * SEC));
        assertEquals(QHD144, again(2 * SEC, ONE, 5 * SEC));
        assertFalse(shown().exists());
    }

    @Test void 판정하기_전에_끊긴_연결은_없던_것으로_친다() {
        plug(ONE, 5 * SEC);
        again(SEC, ONE, 300 * MS);
        assertEquals(QHD144, again(SEC, ONE, 5 * SEC));
        assertEquals(QHD60, again(2 * SEC, ONE, 60 * SEC), "접점이 튄 앞뒤로 이어서 두 번");
    }

    @Test void 다시_시도하면_기억이_지워지고_다시_건다() {
        failTwice(ONE);
        again(2 * SEC, ONE, 60 * SEC);
        assertTrue(held().now());
        epoch++;   // 앱이 세대를 올린다: 상주가 다시 뜨기 전에도 앱에는 지운 것으로 보인다
        assertFalse(held().now());
        start(144);
        assertEquals(QHD144, again(2 * SEC, ONE, 60 * SEC));
        assertEquals("", read(memory()));
        assertFalse(held().now());
    }

    @Test void 상주가_다시_떠도_기억이_남는다() {
        table = List.of(QHD60, QHD144, QHD72);
        failTwice(ONE);
        again(2 * SEC, ONE, 60 * SEC);
        HeldBack before = held();
        start(144);
        assertEquals(before, held());
        assertEquals(QHD72, again(100 * SEC, ONE, 60 * SEC));
        assertEquals(before, held(), "같은 물러남이라 알림을 다시 띄우지 않는다");
        // 꽂힌 채로 다시 떴다: 걸지 않고, 물러난 모니터라는 것만 적는다
        assertTrue(shown().delete());
        monitorInfo = ONE;
        connected = true;
        active = 0;
        calls.clear();
        start(144);
        assertFalse(calls.toString().contains("set("));
        assertEquals(before, held());
    }

    @Test void 목표가_다르면_따로_센다() {
        failTwice(ONE);
        again(2 * SEC, ONE, 60 * SEC);
        start(120);
        assertEquals(QHD120, again(2 * SEC, ONE, 60 * SEC));
    }

    @Test void 물러난_적_없으면_걸기까지_더_읽는_것이_없다() {
        plug(ONE, 5 * SEC);
        assertEquals(List.of("connected", "active", "mode(0)", "count", "mode(1)", "set(1)", "active"), upToSet());
        again(2 * SEC, ONE, 5 * SEC);
        assertEquals(List.of("connected", "active", "mode(0)", "mode(1)", "set(1)", "active"), upToSet(), "한 번 떨어진 뒤의 빠른 길도 그대로");
        assertFalse(calls.contains("mode(3)"), "누구인지는 HAL 없이 안다");
    }

    /** 화면을 본 connected 부터 건 뒤 되읽기까지 */
    private List<String> upToSet() {
        int set = 0;
        while (!calls.get(set).startsWith("set(")) set++;
        return calls.subList(calls.indexOf("active") - 1, set + 2);
    }

    @Test void 모니터가_말한_값을_못_읽는_폰은_모드_표로_가린다() {
        failTwice("");
        assertEquals(QHD60, again(2 * SEC, "", 60 * SEC));
        // 선호 모드가 같고 표가 다른 모니터
        table = List.of(QHD60, QHD144, QHD120);
        assertEquals(QHD144, again(100 * SEC, "", 60 * SEC));
        // 차례가 바뀌고 같은 모드를 여러 번 내놓아도 같은 모니터
        table = List.of(QHD60, FHD120, QHD120, QHD120, QHD144);
        assertEquals(QHD60, again(100 * SEC, "", 60 * SEC));
    }

    @Test void 일련번호는_로그에도_파일에도_없고_기억은_셸만_읽는다() throws Exception {
        failTwice(ONE);
        again(2 * SEC, ONE, 60 * SEC);
        String who = Backoff.whoFrom(ONE), all = String.join("\n", logs);
        assertTrue(read(memory()).contains(who));
        for (String s : List.of(all, read(memory()), read(shown()))) assertFalse(s.contains("11111111") || s.contains("0x1234"), s);
        for (String s : List.of(all, read(shown()))) assertFalse(s.contains(who), s);
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(memory().toPath())));
        assertEquals("rw-r--r--", PosixFilePermissions.toString(Files.getPosixFilePermissions(shown().toPath())));
    }

    @Test void 망가진_파일은_없는_것으로_본다() throws Exception {
        Files.write(memory().toPath(), "v1 0 144 x\nv9 1 2\nv1 0 144 iab HALF axb 2560x1440x1xrgb 3\n".getBytes(StandardCharsets.UTF_8));
        Files.write(shown().toPath(), "v1 0 1 144 많이 3".getBytes(StandardCharsets.UTF_8));
        assertEquals(HeldBack.NONE, BackoffFiles.shown(shown()));
        start(144);
        assertEquals(QHD144, plug(ONE, 60 * SEC));
    }

    @Test void 기억하는_모니터는_정해진_수까지다() {
        for (int i = 0; i < Backoff.MAX + 2; i++) {
            String who = "M" + i;
            again(20 * SEC, who, 5 * SEC);
            again(2 * SEC, who, 5 * SEC);
            again(2 * SEC, who, 5 * SEC);
        }
        assertEquals(Backoff.MAX, held().count());
    }

    private static String read(File f) {
        try { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim(); }
        catch (java.io.IOException e) { throw new AssertionError(e); }
    }
}
