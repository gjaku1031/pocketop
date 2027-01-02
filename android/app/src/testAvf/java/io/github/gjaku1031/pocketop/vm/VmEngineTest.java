package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.relay.RelayControl;
import io.github.gjaku1031.pocketop.text.TestTexts;
import io.github.gjaku1031.pocketop.vm.VmClient.State;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** 가상 머신을 켜고 끄는 차례: 안드로이드 대신 {@link FakeVm} 을 켠다 */
class VmEngineTest {
    @TempDir File dir;
    private final FakeVm vm = new FakeVm();
    private final Phone phone = new Phone();
    private final FakeSwap swaps = new FakeSwap();
    private final Map<String, byte[]> packed = new HashMap<>();
    private final VmEngine.Times times = new VmEngine.Times();
    private final List<State> seen = new CopyOnWriteArrayList<>();
    private final ExecutorService main = Executors.newSingleThreadExecutor();
    private VmEngine engine;
    private volatile boolean linksThrow, changedThrows;
    /** 붙이는 쪽이 들은 것 */
    private final List<String> links = new CopyOnWriteArrayList<>();
    private final VmEngine.Linked linked = new VmEngine.Linked() {
        @Override public void on(Hypervisor.Machine machine, RelayControl wire) { add(machine == vm.now ? "on" : "딴 것"); }
        @Override public void off() { add("off"); }

        private void add(String what) {
            links.add(what);
            if (linksThrow) throw new IllegalStateException("뜻밖");
        }
    };

    static final class Phone implements VmPhone {
        volatile long available = 9000, free = 50_000;
        volatile VmWhy refusal;
        volatile Held held = Held.NO;
        volatile int boots = 7;
        volatile long up = 6000;
        volatile int limit = 5120;
        volatile long clock = 1000;
        volatile Net net = Net.FREE;
        volatile int appLimit = Integer.MAX_VALUE;
        volatile long zramFree = 9000;
        volatile long pinned = -1;
        volatile int page = 4096;
        volatile int cores = 10;
        volatile long pool = -1;
        volatile String lang = "ko_KR.UTF-8";
        /** 물으면 뜻밖의 예외가 나는 것 */
        volatile boolean blind, clockless, pinless;
        final List<Throwable> caught = new CopyOnWriteArrayList<>();

        private static long odd(boolean now, long v) {
            if (now) throw new IllegalStateException("뜻밖");
            return v;
        }

        @Override public void caught(Throwable e) { caught.add(e); }

        /** 쉬는 앱을 정리해 달라고 하면 할 일. 없으면 부탁할 곳이 없다 */
        volatile Runnable maker;
        final java.util.concurrent.atomic.AtomicInteger asks = new java.util.concurrent.atomic.AtomicInteger();

        @Override public PhoneMemory memory() { return new PhoneMemory(available, zramFree, 300, pool); }
        @Override public boolean makeRoom() {
            asks.incrementAndGet();
            if (maker == null) return false;
            maker.run();
            return true;
        }

        @Override public VmWhy refusal() { return refusal; }
        @Override public int limitMb() { return limit; }
        @Override public String lang() { return lang; }
        @Override public int appLimitMb() { return appLimit; }
        @Override public long zramFreeMb() { return zramFree; }
        @Override public long pinnedMb() { return odd(pinless, pinned); }
        @Override public int pageBytes() { return page; }
        @Override public int cores() { return cores; }
        @Override public Net net() { return net; }
        @Override public long clock() { return odd(clockless, clock); }
        @Override public long availableMb() { return odd(blind, available); }
        @Override public long freeMb(File dir) { return free; }
        @Override public Held held(File disk) { return held; }
        @Override public int boots() { return boots; }
        @Override public long upMs() { return up; }
    }

    @BeforeEach void setUp() throws IOException {
        packed.put("Image", kernel(1));
        packed.put("initrd", new byte[] {1, 2, 3});
        Files.write(new File(dir, "system.img").toPath(), new byte[] {1});
        Files.write(new File(dir, "home.img").toPath(), new byte[] {1});
        times.dial = 5;
        times.relink = 10;
        times.guard = 10;
        times.guardLow = 5;
        times.powerOff = 5000;
        times.low = 5000;
        times.disk = 100;
        times.killed = 100;
        times.boot = 10_000;
        engine = make();
    }

    /** 다 꺼질 때까지 기다린다: 도는 스레드가 남으면 지우는 폴더에 기록을 쓴다 */
    @AfterEach void tearDown() throws Exception {
        vm.silentDeath = false;
        engine.stop(true);
        await("꺼짐", () -> !engine.status().live());
        main.shutdown();
    }

    static byte[] kernel(int filler) {
        byte[] b = new byte[200];
        b[0] = (byte) filler;
        b[56] = 'A';
        b[57] = 'R';
        b[58] = 'M';
        b[59] = 0x64;
        return b;
    }

    private VmFiles files(String build) {
        return new VmFiles(dir, new VmDisks(dir, 1 << 20, 2 << 20), name -> {
            byte[] b = packed.get(name);
            if (b == null) throw new IOException(name);
            return new ByteArrayInputStream(b);
        }, build);
    }

    private VmEngine make() {
        VmEngine[] e = new VmEngine[1];
        return e[0] = new VmEngine(files("1"), new VmLog(dir), phone, vm, times, "t", () -> {
            if (changedThrows) throw new IllegalStateException("뜻밖");
            seen.add(e[0].status().state());
        }, linked, swaps);
    }

    private static void await(String what, BooleanSupplier done) throws InterruptedException {
        long by = System.nanoTime() + 5_000_000_000L;
        while (!done.getAsBoolean()) {
            if (System.nanoTime() > by) throw new AssertionError("오지 않음: " + what);
            Thread.sleep(2);
        }
    }

    private void until(State s) throws InterruptedException {
        try {
            await(s.name(), () -> engine.status().state() == s);
        } catch (AssertionError e) {
            throw new AssertionError(e.getMessage() + ", 지금 " + engine.status());
        }
    }

    private void on() throws InterruptedException {
        engine.start(0);
        until(State.UP);
    }

    private VmWhy.Kind why() { return engine.status().why() == null ? null : engine.status().why().kind(); }

    private String log() throws IOException { return String.join("\n", new VmLog(dir).tail(false, 1000)); }

    // ================= 켜기와 끄기 =================

    @Test void 켜면_우분투가_답할_때까지_켜는_중이다() throws Exception {
        vm.booted = false;
        engine.start(0);
        await("켜라는 말", () -> vm.now != null);
        Thread.sleep(50);
        assertEquals(State.STARTING, engine.status().state());
        vm.booted = true;
        until(State.UP);
        VmStatus s = engine.status();
        assertEquals(2048, s.memMb());
        assertEquals(8, s.cpus());
        assertTrue(s.network() && s.answers());
        VmSpec spec = vm.started.get(0);
        assertEquals(List.of("system.img", "home.img"), spec.disks().stream().map(File::getName).toList());
        assertTrue(files("1").markedOn(), "켜져 있는 동안 표시가 남는다");
        assertTrue(log().contains("started: 2048 MB, 8 cores, network on"), log());
    }

    @Test void 메모리가_모자라_끝난_프로그램은_상태와_기록에_남는다() throws Exception {
        VmDesk desk = desk();
        on();
        assertFalse(desk.status().contains("메모리가 부족하여"), desk.status());
        vm.now.tell("{\"event\":\"oom\",\"killed\":2,\"last\":\"cc1plus\"}");
        await("끝남", () -> engine.status().ended().count() == 2);
        assertTrue(desk.status().contains("\n메모리가 부족하여 우분투가 종료한 프로그램: 2개 (마지막: cc1plus)"), desk.status());
        String log = String.join("\n", new VmLog(dir).tail(false, 100));
        assertTrue(log.contains("ended a program: cc1plus (2 since it started)"), log);
        engine.stop(false);
        until(State.OFF);
        assertEquals(VmStatus.Ended.NONE, engine.status().ended());
    }

    @Test void 켤_때마다_지금_고른_언어를_우분투에_준다() throws Exception {
        for (String lang : List.of("ko_KR.UTF-8", "en_US.UTF-8")) {   // 설치 가이드에서 바꾸면 이 프로세스는 그대로 떠 있다
            phone.lang = lang;
            on();
            assertTrue(vm.started.get(vm.started.size() - 1).params().contains("pocketop.lang=" + lang));
            engine.stop(false);
            until(State.OFF);
        }
    }

    @Test void 폰의_몫으로_코어_둘을_남긴다() throws Exception {
        for (int[] c : new int[][] {{12, 8}, {8, 6}, {4, 2}, {2, 1}, {1, 1}}) {
            phone.cores = c[0];
            on();
            assertEquals(c[1], engine.status().cpus(), "코어가 " + c[0] + "개인 폰");
            engine.stop(false);
            until(State.OFF);
        }
    }

    @Test void 붙이는_쪽이_던져도_우분투는_돈다() throws Exception {
        linksThrow = true;
        on();
        await("붙이기", () -> links.equals(List.of("on")));
        Thread.sleep(100);
        assertEquals(State.UP, engine.status().state());
        assertEquals(0, vm.kills);
        engine.stop(false);
        until(State.OFF);
        assertEquals(0, vm.kills);
        assertEquals(List.of("on", "off"), links);
    }

    @Test void 정상으로_끄면_우분투에_말하고_끊지_않는다() throws Exception {
        on();
        engine.stop(false);
        until(State.OFF);
        assertNull(why());
        assertEquals(List.of(false), vm.powerOffs);
        assertEquals(0, vm.kills);
        assertEquals(1, vm.releases);
        assertFalse(files("1").markedOn());
        assertEquals(List.of(State.STARTING, State.UP, State.STOPPING, State.OFF), seen.stream().distinct().toList());
    }

    @Test void 끄라는_말에_답하고도_꺼지지_않으면_한도_뒤에_끊는다() throws Exception {
        times.powerOff = 400;
        vm.deaf = true;
        on();
        long t = System.nanoTime();
        engine.stop(false);
        until(State.OFF);
        assertTrue(System.nanoTime() - t >= 380_000_000L, "한도까지 기다린다");
        assertEquals(1, vm.kills);
        assertEquals(VmWhy.Kind.FORCED, why());
    }

    @Test void 바로_끄기는_말하지_않고_끊는다() throws Exception {
        on();
        engine.stop(true);
        until(State.OFF);
        assertEquals(List.of(), vm.powerOffs);
        assertEquals(1, vm.kills);
        assertNull(why());
    }

    @Test void 켜는_중에_끄면_답할_때까지_걸어_정상으로_끈다() throws Exception {
        vm.booted = false;
        engine.start(0);
        await("켜라는 말", () -> vm.now != null);
        engine.stop(false);
        vm.booted = true;
        until(State.OFF);
        assertEquals(List.of(false), vm.powerOffs);
        assertEquals(0, vm.kills);
        assertFalse(seen.contains(State.UP));
    }

    @Test void 끄는_중에_켜라고_하면_꺼진_뒤에_켠다() throws Exception {
        times.powerOff = 100;
        vm.deaf = true;
        on();
        engine.stop(false);
        vm.deaf = false;
        engine.start(3072);
        await("다시 켜기", () -> vm.started.size() == 2);
        until(State.UP);
        assertEquals(3072, engine.status().memMb());
    }

    @Test void 두_번_켜라고_해도_하나다() throws Exception {
        engine.start(0);
        engine.start(0);
        until(State.UP);
        engine.start(3072);
        Thread.sleep(30);
        assertEquals(1, vm.started.size());
    }

    @Test void 네트워크를_달고_안_되면_없이_켠다() throws Exception {
        vm.refuseNetwork = true;
        on();
        assertFalse(engine.status().network());
        assertEquals(2, vm.started.size());
        assertEquals(vm.started.get(0).offline(), vm.started.get(1));
    }

    @Test void 안드로이드가_켜지_못하면_꺼짐이고_표시가_남지_않는다() throws Exception {
        vm.refuse = true;
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.START);
        assertEquals(State.OFF, engine.status().state());
        assertFalse(files("1").markedOn());
    }

    // ================= 스스로 멈춤과 답 없음 =================

    @Test void 스스로_죽으면_죽음과_까닭을_말한다() throws Exception {
        on();
        vm.now.end(6);
        until(State.DIED);
        assertEquals(VmWhy.of(VmWhy.Kind.DIED, 6).toString(), engine.status().why().toString());
        assertEquals(1, vm.releases);
        assertThrows(IOException.class, () -> engine.socket(7001));
        assertThrows(IOException.class, () -> engine.window());
        on();
    }

    @Test void 우분투가_스스로_끄면_죽음이_아니다() throws Exception {
        on();
        vm.now.end(3);
        until(State.OFF);
        assertEquals(VmWhy.Kind.GUEST_OFF, why());
    }

    /** 우분투가 다시 시작해 앱이 다시 켠다 */
    private void restarts() throws InterruptedException {
        vm.ubuntu = true;
        await("디스크의 우분투", () -> engine.status().ubuntu() != VmClient.Ubuntu.ABSENT);
        long run = engine.status().run();
        vm.now.end(5);
        await("다시 켜짐", () -> engine.status().run() != run && engine.status().state() == State.UP);
    }

    @Test void 우분투가_다시_시작하면_꺼졌다고_하지_않고_같은_크기로_다시_켠다() throws Exception {
        vm.ubuntu = true;
        engine.start(3072);
        until(State.UP);
        restarts();
        assertEquals(2, vm.started.size());
        assertEquals(3072, vm.started.get(1).memMb());
        assertEquals(1, vm.releases);
        assertFalse(seen.contains(State.OFF), seen.toString());
    }

    @Test void 켜지자마자_다시_시작하기를_되풀이하면_세_번째에는_켜지_않고_사람이_켜면_처음부터_센다() throws Exception {
        vm.ubuntu = vm.restless = true;
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.RESTARTING);
        assertEquals(State.OFF, engine.status().state());
        assertEquals(1 + VmFiles.RESTARTS_MAX, vm.started.size());
        assertTrue(log().contains("off: RESTARTING"), log());
        vm.restless = false;
        on();
        restarts();
        restarts();
    }

    @Test void 드물게_다시_시작하는_것은_되풀이가_아니다() throws Exception {
        vm.ubuntu = true;
        on();
        for (int i = 0; i < 5; i++) {
            restarts();
            phone.up += VmFiles.AGAIN_WINDOW_MS / 2;
        }
    }

    @Test void 사람이_껐다_켜면_다시_시작한_수를_잊는다() throws Exception {
        vm.ubuntu = true;
        for (int i = 0; i < 2; i++) {
            on();
            restarts();
            restarts();
            engine.stop(false);
            until(State.OFF);
        }
    }

    @Test void 사이에_다시_시작해도_갑자기_꺼진_수를_잊지_않는다() throws Exception {
        vm.ubuntu = true;
        on();
        for (int i = 0; i < 2; i++) {
            vm.now.end(6);
            until(State.DIED);
            on();
            restarts();
        }
        vm.now.end(6);
        until(State.DIED);
        int tried = vm.started.size();
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.CRASHING);
        assertEquals(tried, vm.started.size());
        on();
    }

    @Test void 사이에_다시_시작해도_폰이_다시_켜진_수를_잊지_않는다() throws Exception {
        vm.ubuntu = true;
        on();
        phoneRestarts();
        on();
        restarts();
        phoneRestarts();
        assertEquals(1536, engine.status().lessMb());
    }

    @Test void 다시_시작할_때는_앞의_것이_쓰던_메모리가_돌아오기를_기다린다() throws Exception {
        vm.ubuntu = true;
        on();
        phone.available = 3900;
        vm.now.end(5);
        until(State.STARTING);
        Thread.sleep(100);
        assertEquals(1, vm.started.size(), "모자란 채 켜지 않는다");
        assertEquals(State.STARTING, engine.status().state());
        phone.available = 4096;
        until(State.UP);
        assertEquals(2, vm.started.size());
    }

    @Test void 다시_시작해도_메모리가_돌아오지_않으면_켜지_않는다() throws Exception {
        times.room = 50;
        vm.ubuntu = true;
        on();
        phone.available = 4095;
        vm.now.end(5);
        await("까닭", () -> why() == VmWhy.Kind.MEMORY);
        assertEquals(State.OFF, engine.status().state());
        assertEquals(1, vm.started.size());
    }

    @Test void 껐다_곧바로_켜도_앞의_것이_쓰던_메모리가_돌아오기를_기다린다() throws Exception {
        on();
        phone.available = 3900;
        engine.stop(false);
        until(State.OFF);
        engine.start(0);
        Thread.sleep(100);
        assertEquals(State.STARTING, engine.status().state());
        assertEquals(1, vm.started.size(), "모자란 채 켜지 않는다");
        phone.available = 4096;
        until(State.UP);
        assertEquals(2, vm.started.size());
    }

    @Test void 끄는_중에_켜라고_한_것도_메모리가_돌아오기를_기다린다() throws Exception {
        times.powerOff = 100;
        vm.deaf = true;
        on();
        phone.available = 3900;
        engine.stop(false);
        engine.start(0);
        vm.deaf = false;
        until(State.STARTING);
        Thread.sleep(100);
        assertEquals(State.STARTING, engine.status().state());
        phone.available = 4096;
        until(State.UP);
    }

    @Test void 끈_지_오래면_메모리를_기다리지_않고_모자란다고_한다() throws Exception {
        times.room = 100;
        on();
        engine.stop(false);
        until(State.OFF);
        Thread.sleep(150);
        times.room = 600_000;   // 켤 때부터 새로 기다리면 까닭이 시험의 한도 안에 오지 않는다
        phone.available = 3900;
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.MEMORY);
    }

    @Test void 메모리를_기다리는_동안_끄라고_하면_바로_그만둔다() throws Exception {
        vm.ubuntu = true;
        on();
        phone.available = 3900;
        vm.now.end(5);
        until(State.STARTING);
        engine.stop(false);
        until(State.OFF);
        assertEquals(null, why());
        assertEquals(1, vm.started.size());
    }

    @Test void 디스크의_우분투가_답하기_전에_다시_시작하면_되풀이하지_않는다() throws Exception {
        on();
        vm.now.end(5);
        until(State.OFF);
        assertEquals(VmWhy.Kind.GUEST_OFF, why());
        assertEquals(1, vm.started.size());
    }

    @Test void 끄라고_한_뒤에_우분투가_다시_시작하면_켜지_않는다() throws Exception {
        vm.ubuntu = vm.deaf = true;
        on();
        engine.stop(false);
        await("끄라는 말", () -> !vm.powerOffs.isEmpty());
        vm.now.end(5);
        until(State.OFF);
        assertEquals(1, vm.started.size());
    }

    @Test void 제어가_끊겨도_끄지_않고_다시_붙는다() throws Exception {
        on();
        vm.booted = false;
        vm.now.drop();
        await("끊김", () -> !engine.status().answers());
        assertEquals(State.UP, engine.status().state());
        vm.booted = true;
        await("다시 붙음", () -> engine.status().answers());
        assertEquals(0, vm.kills);
        engine.stop(false);
        until(State.OFF);
        assertEquals(List.of(false), vm.powerOffs);
    }

    @Test void 제어가_이어질_때마다_붙이는_쪽에_알리고_꺼지면_한_번_알린다() throws Exception {
        on();
        await("이어짐", () -> links.equals(List.of("on")));
        vm.now.drop();
        await("다시 이어짐", () -> links.equals(List.of("on", "on")));
        engine.stop(false);
        until(State.OFF);
        assertEquals(List.of("on", "on", "off"), links);
    }

    @Test void 부팅_한도_안에_답이_없으면_끊는다() throws Exception {
        times.boot = 100;
        vm.booted = false;
        engine.start(0);
        until(State.DIED);
        assertEquals(VmWhy.Kind.NO_ANSWER, why());
        assertEquals(1, vm.kills);
    }

    @Test void 커널이_죽은_줄이_콘솔에_나오면_끊는다() throws Exception {
        on();
        vm.now.console("[    1.0] Kernel panic - not sync");
        Thread.sleep(30);
        assertEquals(State.UP, engine.status().state());
        vm.now.console("ing: Attempted to kill init!\n");
        until(State.DIED);
        assertEquals(VmWhy.Kind.PANIC, why());
        assertEquals(1, vm.kills);
    }

    // ================= 시계 =================

    @Test void 붙을_때마다_켜졌다고_하기_전에_시계를_맞춘다() throws Exception {
        long before = System.currentTimeMillis();
        on();
        assertEquals(1, vm.clocks.size(), "켜졌다고 할 때는 이미 맞춰져 있다");
        assertTrue(vm.clocks.get(0) >= before && vm.clocks.get(0) <= System.currentTimeMillis());
        assertTrue(log().contains("the clock in Ubuntu was off by -5 s"), log());
        vm.now.drop();
        await("다시 붙어 맞춤", () -> vm.clocks.size() == 2);
    }

    @Test void 폰의_시각이_바뀌거나_자고_나면_다시_맞춘다() throws Exception {
        on();
        phone.clock += 150;
        Thread.sleep(60);
        assertEquals(1, vm.clocks.size(), "재는 틈은 넘어간다");
        phone.clock += 3_600_000;
        await("앞으로", () -> vm.clocks.size() == 2);
        phone.clock -= 86_400_000;
        await("뒤로", () -> vm.clocks.size() == 3);
        Thread.sleep(60);
        assertEquals(3, vm.clocks.size(), "한 번에 한 번만");
    }

    @Test void 시계의_답을_듣지_못하면_켜졌다고_하고_또_보낸다() throws Exception {
        times.clockAnswer = 100;
        vm.muteClocks = 2;
        on();
        await("답할 때까지", () -> vm.clocks.size() == 3);
        Thread.sleep(150);
        assertEquals(3, vm.clocks.size(), "답을 들었으면 그만");
    }

    // ================= 앱이 죽었다 살아남 =================

    @Test void 켜진_채_앱이_죽었으면_다시_떠서_갑자기_꺼졌다고_말한다() throws Exception {
        files("1").markOn(2048, false, true, 7, 5000);
        engine = make();
        assertEquals(State.DIED, engine.status().state());
        assertEquals(VmWhy.Kind.ABRUPT, why());
        on();
    }

    @Test void 앞_가상_머신이_디스크를_놓을_때까지_기다렸다_켠다() throws Exception {
        times.disk = 5000;
        files("1").markOn(2048, false, true, 7, 5000);
        phone.held = VmPhone.Held.YES;
        engine = make();
        engine.start(0);
        Thread.sleep(60);
        assertEquals(0, vm.started.size(), "놓기 전에는 켜지 않는다");
        phone.held = VmPhone.Held.NO;
        until(State.UP);
    }

    @Test void 디스크를_놓지_않으면_켜지_않고_표시도_남긴다() throws Exception {
        files("1").markOn(2048, false, true, 7, 5000);
        phone.held = VmPhone.Held.YES;
        engine = make();
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.DISK_BUSY);
        assertEquals(0, vm.started.size());
        assertTrue(files("1").markedOn());
    }

    @Test void 디스크를_물어볼_수_없으면_켜지_않고_폰이_다시_켜지면_켠다() throws Exception {
        files("1").markOn(2048, false, true, 7, 5000);
        phone.held = VmPhone.Held.UNKNOWN;
        engine = make();
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.DISK_UNSURE);
        assertEquals(0, vm.started.size());
        assertTrue(files("1").markedOn(), "다시 눌러도 막는다");
        phone.boots = -1;   // 횟수를 모르면 증거가 아니다
        engine.start(0);
        await("다시", () -> engine.status().state() == State.OFF && why() == VmWhy.Kind.DISK_UNSURE);
        assertEquals(0, vm.started.size());
        phone.boots = 8;
        on();
        engine.stop(false);
        until(State.OFF);
        on();   // 멈춘 것을 보았으면 물어볼 것도 없다
    }

    @Test void 켜진_횟수를_모르는_폰도_다시_시작하면_켠다() throws Exception {
        files("1").markOn(2048, false, true, -1, 5000);
        phone.held = VmPhone.Held.UNKNOWN;
        phone.boots = -1;
        engine = make();
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.DISK_UNSURE);
        assertEquals(0, vm.started.size());
        phone.up = 4000;   // 켜진 뒤 흐른 시간이 줄었다
        on();
    }

    @Test void 디스크를_물어볼_수_없는_폰도_네트워크_없이_다시_켠다() throws Exception {
        phone.held = VmPhone.Held.UNKNOWN;
        vm.refuseNetwork = true;
        on();
        assertEquals(2, vm.started.size(), "첫 켜기가 아무것도 남기지 않았다고 들었다");
    }

    @Test void 끊었는데_멈춘_것을_보지_못하면_그렇게_말하고_새로_켜지_않는다() throws Exception {
        vm.silentDeath = true;
        on();
        engine.stop(true);
        await("까닭", () -> why() == VmWhy.Kind.STUCK);
        assertEquals(State.STOPPING, engine.status().state());
        assertTrue(files("1").markedOn());
        engine.start(3072);
        await("다시 끊기", () -> vm.kills >= 2);
        assertEquals(1, vm.started.size(), "멈춘 것을 보기 전에는 켜지 않는다");
        vm.silentDeath = false;
        until(State.UP);
        assertEquals(2, vm.started.size());
        assertEquals(3072, engine.status().memMb());
    }

    @Test void 네트워크를_달고_켜다_만_것이_디스크를_쥔_사이에_끄면_둘째를_켜지_않는다() throws Exception {
        times.disk = 5000;
        vm.refuseNetwork = true;
        phone.held = VmPhone.Held.YES;
        engine.start(0);
        await("첫 켜기", () -> vm.started.size() == 1);
        Thread.sleep(50);
        engine.stop(false);
        until(State.OFF);
        assertEquals(1, vm.started.size());
        assertTrue(files("1").markedOn(), "디스크가 쥐여 있으므로 다음에도 살핀다");
        phone.held = VmPhone.Held.NO;
        vm.refuseNetwork = false;
        on();
    }

    @Test void 켜다_만_것이_남았으면_끊고_멈춘_뒤에야_끝난다() throws Exception {
        vm.halfStarted = vm.silentDeath = true;
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.STUCK);
        assertEquals(1, vm.started.size(), "네트워크 없이 다시 켜지도 않는다");
        vm.silentDeath = false;
        until(State.OFF);
        assertEquals(VmWhy.Kind.START, why());
        assertFalse(files("1").markedOn());
    }

    @Test void 걸_때마다_뜻밖의_예외가_나면_부팅_한도에_끊는다() throws Exception {
        times.boot = 100;
        vm.broken = true;
        engine.start(0);
        until(State.DIED);
        assertEquals(VmWhy.Kind.NO_ANSWER, why());
        assertEquals(1, vm.kills);
        assertEquals(1, vm.releases);
        assertEquals(1, phone.caught.size(), "되풀이되는 것은 한 번만 남긴다");
    }

    @Test void 켜진_뒤_거는_데_뜻밖의_예외가_나도_끄지_않고_다시_붙는다() throws Exception {
        on();
        vm.broken = true;
        vm.now.drop();
        await("예외", () -> !phone.caught.isEmpty());
        Thread.sleep(50);
        assertEquals(State.UP, engine.status().state());
        vm.broken = false;
        await("다시 붙음", () -> engine.status().answers());
        assertEquals(0, vm.kills);
    }

    @Test void 폰의_메모리를_잠깐_읽지_못해도_끄지_않고_다시_지킨다() throws Exception {
        on();
        phone.blind = phone.clockless = true;
        await("예외", () -> phone.caught.size() == 2);
        Thread.sleep(50);
        assertEquals(State.UP, engine.status().state());
        assertEquals(2, phone.caught.size(), "되풀이되는 것은 한 번만 남긴다");
        phone.blind = phone.clockless = false;
        await("다시 봄", () -> { try { return log().contains("watching again: free memory"); } catch (IOException e) { return false; } });
        assertTrue(log().contains("internal error, carrying on (free memory)"), log());
        phone.available = 1000;
        until(State.DIED);
        assertEquals(VmWhy.Kind.LOW_MEMORY, why());
    }

    @Test void 폰의_메모리를_오래_읽지_못하면_까닭을_남기고_정상으로_끈다() throws Exception {
        times.blind = 100;
        on();
        phone.blind = true;
        until(State.DIED);
        assertEquals(VmWhy.Kind.BLIND, why());
        assertEquals(List.of(false), vm.powerOffs, "디스크를 맞출 틈을 준다");
        assertEquals(0, vm.kills);
    }

    @Test void 메모리를_읽지_못해_끄는데_우분투가_버티면_한도_뒤에_끊는다() throws Exception {
        times.blind = 50;
        times.powerOff = 100;
        vm.deaf = true;
        on();
        phone.blind = true;
        until(State.DIED);
        assertEquals(VmWhy.Kind.BLIND, why());
        assertEquals(1, vm.kills);
    }

    @Test void 메모리를_읽지_못하는_동안에는_스왑을_더_담지_않는다() throws Exception {
        phone.limit = 2048;
        vm.ubuntu = true;
        swaps.held = 300;
        on();
        await("스왑", () -> swaps.limit > 300);
        phone.blind = true;
        await("멈춤", () -> swaps.limit == 300);
        phone.blind = false;
        await("다시", () -> swaps.limit > 300);
        assertEquals(State.UP, engine.status().state());
    }

    @Test void 붙잡힌_메모리를_더는_읽지_못하면_말없이_지나가지_않는다() throws Exception {
        times.blind = 100;
        phone.limit = 2048;
        phone.pinned = 100;
        vm.ubuntu = true;
        on();
        phone.pinned = -1;
        until(State.DIED);
        assertEquals(VmWhy.Kind.BLIND, why());
        assertTrue(log().contains("pinned memory"), log());
    }

    @Test void 상태를_알리는_쪽이_던져도_우분투는_돈다() throws Exception {
        on();
        changedThrows = true;
        vm.now.tell("{\"event\":\"ports\",\"list\":[]}");
        await("예외", () -> !phone.caught.isEmpty());
        changedThrows = false;
        assertEquals(State.UP, engine.status().state());
        assertEquals(0, vm.kills);
    }

    @Test void 안드로이드의_서비스가_죽었으면_디스크를_놓았는지_모른다() throws Exception {
        on();
        vm.now.end(-1);
        until(State.DIED);
        assertTrue(files("1").markedOn());
        on();
        vm.now.end(6);
        until(State.DIED);
        assertFalse(files("1").markedOn());
    }

    @Test void 네트워크_없이_다시_켜기_전에도_디스크를_살핀다() throws Exception {
        vm.refuseNetwork = true;
        phone.held = VmPhone.Held.YES;
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.DISK_BUSY);
        assertEquals(1, vm.started.size());
        assertTrue(files("1").markedOn());
    }

    // ================= 메모리 =================

    @Test void 켜고_나서_남을_메모리가_모자라면_켜지_않는다() throws Exception {
        phone.available = 2048 + 2048 - 1;
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.MEMORY);
        assertEquals(0, vm.started.size());
        phone.available++;
        on();
    }

    @Test void 모자라면_쉬는_앱을_정리하고_자리가_나면_켠다() throws Exception {
        phone.available = 3500;
        phone.maker = () -> main.execute(() -> {
            phone.available = 4300;
            engine.roomMade(800);
        });
        on();
        assertEquals(1, phone.asks.get());
        assertEquals(1, vm.started.size());
    }

    @Test void 정리해도_모자라면_켜지_않고_얼마가_모자란지_말한다() throws Exception {
        phone.available = 3000;
        phone.maker = () -> main.execute(() -> {
            phone.available = 3500;
            engine.roomMade(500);
        });
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.MEMORY);
        assertEquals("596", engine.status().why().args()[1]);
        assertEquals(0, vm.started.size());
    }

    @Test void 정리했다는_답이_없어도_켜기를_끝없이_기다리지_않는다() throws Exception {
        times.makeRoom = 50;
        phone.available = 3000;
        phone.maker = () -> { };
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.MEMORY);
    }

    @Test void 정리를_기다리는_동안_끄라고_하면_바로_그만둔다() throws Exception {
        times.makeRoom = 60_000;
        phone.available = 3000;
        phone.maker = () -> { };
        engine.start(0);
        await("부탁", () -> phone.asks.get() == 1);
        engine.stop(false);
        until(State.OFF);
        assertEquals(0, vm.started.size());
    }

    @Test void 그래픽_드라이버가_쥔_것은_켤_때만_반까지_친다() throws Exception {
        phone.available = 3196;
        phone.pool = 1798;
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.MEMORY);
        assertEquals("1", engine.status().why().args()[1]);
        phone.pool = 1800;
        on();
        phone.pool = 3000;
        phone.available = 1535;
        until(State.DIED);
        assertEquals(VmWhy.Kind.LOW_MEMORY, why(), "끄는 선에는 치지 않는다");
    }

    /** S26 에서 꺼진 뒤 본 값 그대로: 꺼진 렌더러가 놓은 것을 드라이버가 쥐고 있어 켜지지 않았다 */
    @Test void 꺼지며_놓은_그래픽_메모리_때문에_못_켜지는_않는다() throws Exception {
        phone.available = 3835;
        phone.pool = 2283;
        on();
        assertEquals(1, phone.asks.get(), "그래도 쉬는 앱은 먼저 정리한다");
    }

    @Test void 도는_동안_끄는_선보다_한참_위에서_정리를_부탁한다() throws Exception {
        on();
        phone.maker = () -> main.execute(() -> engine.roomMade(900));
        phone.available = 3071;
        await("부탁", () -> phone.asks.get() == 1);
        Thread.sleep(100);
        assertEquals(1, phone.asks.get(), "곧바로 되풀이하지 않는다");
        assertEquals(State.UP, engine.status().state());
    }

    @Test void 꺼진_순간의_몫들이_남고_몇_번_켜지_못해도_밀려나지_않는다() throws Exception {
        times.room = 50;
        phone.pool = 2000;
        on();
        phone.available = 1500;
        until(State.DIED);
        phone.pool = 0;
        for (int i = 0; i < 3; i++) {
            int asked = phone.asks.get();
            engine.start(0);
            await("거절", () -> phone.asks.get() > asked && why() == VmWhy.Kind.MEMORY && !engine.status().live());
        }
        assertTrue(log().contains("memory at that moment: 1500 MB left on the phone, GPU 300 MB in use and 2000 MB freed but kept by its driver"), log());
        assertTrue(log().contains("not started: 1500 MB left"), log());
    }

    @Test void 도는_동안_선_아래로_가면_디스크를_맞추고_끈다() throws Exception {
        on();
        phone.available = 1535;
        until(State.DIED);
        assertEquals(VmWhy.Kind.LOW_MEMORY, why());
        assertEquals(List.of(true), vm.powerOffs, "서비스를 기다리지 않는 끄기");
        assertEquals(0, vm.kills);
    }

    @Test void 메모리가_모자란데_꺼지지_않으면_곧_끊는다() throws Exception {
        vm.deaf = true;
        times.powerOff = 60_000;
        times.low = 100;
        on();
        phone.available = 1535;
        until(State.DIED);
        assertEquals(List.of(true), vm.powerOffs);
        assertEquals(1, vm.kills);
        assertEquals(VmWhy.Kind.LOW_MEMORY, why());
    }

    @Test void 끄는_중에_메모리가_모자라면_서비스를_기다리지_말라고_다시_말한다() throws Exception {
        vm.deaf = true;
        times.low = 300;
        on();
        engine.stop(false);
        await("끄라는 말", () -> vm.powerOffs.size() == 1);
        phone.available = 1400;
        until(State.OFF);
        assertEquals(List.of(false, true), vm.powerOffs);
        assertEquals(1, vm.kills);
        assertEquals(VmWhy.Kind.LOW_MEMORY, why());
    }

    @Test void 메모리가_아주_모자라면_기다리지_않고_끊는다() throws Exception {
        vm.deaf = true;
        times.low = times.powerOff = 60_000;
        on();
        phone.available = 1279;
        until(State.DIED);
        assertEquals(1, vm.kills);
    }

    @Test void 답_없는_동안_메모리가_모자라면_바로_끊는다() throws Exception {
        times.low = 60_000;
        vm.booted = false;
        engine.start(0);
        await("켜라는 말", () -> vm.now != null);
        phone.available = 1500;
        until(State.DIED);
        assertEquals(VmWhy.Kind.LOW_MEMORY, why());
        assertEquals(1, vm.kills);
    }

    @Test void 칩의_한도를_넘기거나_너무_작으면_켜지_않는다() throws Exception {
        for (int mb : new int[] {5121, 1023}) {
            engine.start(mb);
            await("까닭", () -> engine.status().why() != null && engine.status().why().args()[0].equals("" + mb));
            assertEquals(VmWhy.Kind.SIZE, why());
        }
        assertEquals(0, vm.started.size());
        engine.start(5120);
        until(State.UP);
    }

    // ================= 갖출 것 =================

    @Test void 없는_파일을_이름으로_말하고_켜지_않는다() throws Exception {
        packed.remove("initrd");
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.MISSING);
        assertEquals("initrd", engine.status().why().args()[0]);
        assertEquals(0, vm.started.size());
    }

    /** 켜려다 덜 깔렸다고 거절된다 */
    private void unfinished() throws Exception {
        engine.start(0);
        assertEquals(State.OFF, engine.status().state());
        assertEquals(VmWhy.Kind.UNFINISHED, why());
        assertEquals(0, vm.started.size());
    }

    @Test void 설치가_덜_끝났거나_디스크가_없으면_설치만_켤_수_있다() throws Exception {
        VmDisks disks = new VmDisks(dir, 1 << 20, 2 << 20);
        assertTrue(disks.installed());
        File mark = new File(dir, "installing");
        assertTrue(mark.createNewFile());   // 읽지 못하는 표시도 표시다
        unfinished();
        for (boolean old : new boolean[] {true, false}) {
            disks.write(new VmDisks.Setup(true, 0, false, old, true));
            unfinished();
            assertEquals(1, disks.home().length(), "사람의 홈이 그대로다");
            assertEquals(1, disks.system().length());
        }
        disks.done();
        assertTrue(disks.home().delete());
        unfinished();
        assertFalse(disks.home().exists(), "보통의 켜기는 디스크를 만들지 않는다");
    }

    @Test void 거절된_켜기의_바로_앞뒤에_설치가_켜도_된다() throws Exception {
        VmDisks disks = new VmDisks(dir, 1 << 20, 2 << 20);
        disks.write(new VmDisks.Setup(false, 0, false, false, true));
        engine.start(0);
        engine.install(() -> VmDisks.Fresh.SYSTEM);
        engine.start(0);
        until(State.UP);
        assertEquals(1 << 20, disks.system().length());
        assertEquals(1, disks.home().length());
    }

    @Test void 끄는_중에_온_설치를_보통의_켜기가_밀어내지_않는다() throws Exception {
        on();
        new VmDisks(dir, 1 << 20, 2 << 20).write(new VmDisks.Setup(false, 0, false, true, true));
        synchronized (engine) {
            engine.stop(false);
            engine.install(() -> VmDisks.Fresh.SYSTEM);
            engine.start(0);
        }
        await("다시 켜짐", () -> vm.started.size() == 2 && engine.status().state() == State.UP);
        assertEquals(1 << 20, new File(dir, "system.img").length());
    }

    @Test void 디스크를_만들지_못하면_네트워크를_탓하지_않고_그렇게_말한다() throws Exception {
        new VmDisks(dir, 1 << 20, 2 << 20).write(new VmDisks.Setup(false, 0, false, true, true));
        File block = new File(dir, "system.img.new");
        assertTrue(block.mkdir() && new File(block, "x").createNewFile());
        engine.install(() -> VmDisks.Fresh.SYSTEM);
        await("까닭", () -> why() == VmWhy.Kind.DISK_NEW);
        assertEquals(0, vm.started.size());
    }

    @Test void 네트워크_없이_다시_켤_때_디스크를_또_만들지_않는다() throws Exception {
        new VmDisks(dir, 1 << 20, 2 << 20).write(new VmDisks.Setup(false, 0, false, false, true));
        vm.refuseNetwork = true;
        int[] taken = {0};
        engine.install(() -> taken[0]++ == 0 ? VmDisks.Fresh.ALL : null);
        until(State.UP);
        assertEquals(1, taken[0]);
        assertEquals(2, vm.started.size());
    }

    @Test void 새_디스크는_켤_수_있을_때만_만들고_쥔_것이_있으면_기다린다() throws Exception {
        VmDisks disks = new VmDisks(dir, 1 << 20, 2 << 20);
        disks.write(new VmDisks.Setup(false, 0, false, true, true));
        phone.available = 3000;
        engine.install(() -> VmDisks.Fresh.SYSTEM);
        await("까닭", () -> why() == VmWhy.Kind.MEMORY);
        assertEquals(1, disks.system().length(), "켜지 못했으면 쓰던 우분투는 그대로다");
        assertTrue(disks.setup().old());

        phone.available = 9000;
        files("1").markOn(2048, false, true, 7, 5000);
        phone.held = VmPhone.Held.YES;
        engine.install(() -> VmDisks.Fresh.SYSTEM);
        await("까닭", () -> why() == VmWhy.Kind.DISK_BUSY);
        assertEquals(1, disks.system().length(), "앞 가상 머신이 쥔 디스크를 바꾸지 않는다");

        phone.held = VmPhone.Held.NO;
        engine.install(() -> VmDisks.Fresh.SYSTEM);
        until(State.UP);
        assertEquals(1 << 20, disks.system().length());
        assertEquals(1, disks.home().length(), "홈은 그대로다");
        assertFalse(disks.setup().old());
    }

    @Test void 디스크가_아직_없어도_설치면_만들어_켠다() throws Exception {
        assertTrue(new File(dir, "system.img").delete());
        assertTrue(new File(dir, "home.img").delete());
        new VmDisks(dir).write(new VmDisks.Setup(false, 0, false, false, false));
        files("1").markOn(2048, false, true, 7, 5000);
        phone.held = VmPhone.Held.UNKNOWN;   // 없는 파일은 물어볼 수 없다
        engine.install(() -> VmDisks.Fresh.SYSTEM);
        until(State.UP);
        assertEquals(2 << 20, new File(dir, "home.img").length());
    }

    @Test void 우분투가_알린_것의_마지막을_꺼질_때까지_쥔다() throws Exception {
        on();
        await("사건", () -> engine.events().containsKey("boot"));
        vm.now.tell("{\"event\":\"install\",\"step\":3}");
        vm.now.tell("{\"event\":\"install\",\"step\":4}");
        vm.now.tell("{\"event\":\"other\"}");
        vm.now.tell("{\"event\":\"ports\",\"ports\":[]}");
        await("포트", () -> engine.events().containsKey("ports"));
        assertTrue(engine.events().get("install").contains("4"));
        assertFalse(engine.events().containsKey("other"));
        vm.now.drop();
        assertTrue(engine.events().containsKey("install"), "까는 도중 연결이 한 번 끊긴다");
        engine.stop(true);
        until(State.OFF);
        assertTrue(engine.events().isEmpty());
    }

    @Test void 켜졌어도_디스크의_우분투가_답하고_다_깔렸다고_할_때까지는_그렇게_말하지_않는다() throws Exception {
        on();
        assertEquals(VmClient.Ubuntu.ABSENT, engine.status().ubuntu(), "까는 중의 initrd");
        vm.now.tell("{\"event\":\"install\",\"state\":\"running\",\"step\":5}");
        vm.booted = false;   // 우분투로 넘어가며 제어가 한 번 끊긴다
        vm.now.drop();
        await("끊김", () -> !engine.status().answers());
        assertEquals(VmClient.Ubuntu.ABSENT, engine.status().ubuntu());
        vm.ubuntu = vm.booted = true;
        await("우분투", () -> engine.status().ubuntu() == VmClient.Ubuntu.RUNNING);
        vm.now.tell("{\"event\":\"install\",\"state\":\"done\"}");
        await("다 깔림", () -> engine.status().ubuntu() == VmClient.Ubuntu.INSTALLED);
        vm.booted = false;
        vm.now.drop();
        await("또 끊김", () -> !engine.status().answers());
        assertEquals(VmClient.Ubuntu.INSTALLED, engine.status().ubuntu(), "연결만 끊긴 것이다");
        engine.stop(true);
        until(State.OFF);
        assertEquals(VmClient.Ubuntu.ABSENT, engine.status().ubuntu());
    }

    @Test void 권한이나_자리가_없으면_켜지_않는다() throws Exception {
        phone.refusal = VmWhy.of(VmWhy.Kind.PERMISSION);
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.PERMISSION);
        phone.refusal = null;
        phone.free = 1023;
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.STORAGE);
        assertEquals(0, vm.started.size());
    }

    @Test void 압축된_커널은_켜지_않는다() throws Exception {
        packed.put("Image", new byte[] {0x1f, (byte) 0x8b, 8});
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.BROKEN);
        assertEquals(0, vm.started.size());
        engine.start(0);
        Thread.sleep(50);
        assertEquals(VmWhy.Kind.BROKEN, why(), "두 번째에도 풀린 것으로 치지 않는다");
    }

    @Test void 앱이_바뀌면_커널을_다시_푼다() throws Exception {
        files("1").unpack();
        packed.put("Image", kernel(2));
        files("1").unpack();
        assertEquals(1, Files.readAllBytes(new File(dir, "Image").toPath())[0]);
        files("2").unpack();
        assertEquals(2, Files.readAllBytes(new File(dir, "Image").toPath())[0]);
    }

    // ================= 명령 쪽 =================

    /** 엔진에 바로 붙은 {@link VmDesk}. Binder 처럼 상태를 다른 스레드에서 듣는다 */
    private VmDesk desk() { return desk(5000); }

    private VmDesk desk(long quitMs) {
        List<VmClient.StatusListener> listeners = new CopyOnWriteArrayList<>();
        VmEngine[] e = new VmEngine[1];
        // 서비스처럼 나중에, 그때의 상태를 읽어 알린다
        engine = e[0] = new VmEngine(files("1"), new VmLog(dir), phone, vm, times, "t", () -> main.execute(() -> {
            VmStatus s = e[0].status();
            for (VmClient.StatusListener l : listeners) l.status(s);
        }), linked, swaps);
        return new VmDesk(() -> new VmDesk.Remote() {
            @Override public void watch(VmClient.StatusListener l) {
                listeners.add(l);
                l.status(engine.status());
            }
            @Override public void start(int memMb) { engine.start(memMb); }
            @Override public void install(VmDisks.Permit p) { engine.install(p); }
            @Override public void stop(boolean force) { engine.stop(force); }
            @Override public void swap(SwapPlan.Choice choice) throws IOException { engine.swap(choice); }
            private boolean holds;
            @Override public void hold() { engine.hold(holds = true); }
            @Override public void close() {
                listeners.clear();
                if (holds) engine.hold(false);
            }
        }, new VmLog(dir), quitMs);
    }

    @Test void 명령은_켜지고_꺼질_때까지_기다린다() throws Exception {
        TestTexts.use("en");
        VmDesk desk = desk();
        List<String> progress = new ArrayList<>();
        assertTrue(desk.status().startsWith("Virtual machine off\n"), desk.status());
        String on = desk.start(3072, progress::add);
        assertTrue(on.contains("Virtual machine on") && on.contains("Memory: 3072 MB") && on.contains("limit on this phone: 5120 MB"), on);
        assertEquals(List.of("Virtual machine starting"), progress);
        assertEquals(on, desk.start(0, progress::add), "켜져 있으면 그대로");
        assertTrue(desk.stop(false, progress::add).startsWith("Virtual machine off\n"));
        assertEquals(List.of("Virtual machine starting", "Virtual machine shutting down"), progress);
        assertTrue(desk.log(false, 1).get(0).contains("off"), "" + desk.log(false, 1));
    }

    @Test void 켜지_못하면_명령이_까닭으로_실패하고_또_하면_또_말한다() throws Exception {
        TestTexts.use("en");
        VmDesk desk = desk();
        phone.available = 3000;
        for (int i = 0; i < 2; i++) {
            ShownFailure f = assertThrows(ShownFailure.class, () -> desk.start(0, p -> { }));
            assertEquals("Couldn’t start the virtual machine: Not enough free memory: 3000 MB free, 1096 MB more needed", f.text());
        }
    }

    @Test void 끄는_중에_다른_쪽이_켜도_끄기_명령은_돌아온다() throws Exception {
        TestTexts.use("en");
        vm.deaf = true;
        times.powerOff = 200;
        VmDesk desk = desk();
        on();
        ExecutorService other = Executors.newSingleThreadExecutor();
        Future<String> stop = other.submit(() -> desk.stop(false, p -> { }));
        other.shutdown();
        until(State.STOPPING);
        engine.start(0);
        await("다시 켜기", () -> vm.started.size() == 2);
        stop.get(3, TimeUnit.SECONDS);
    }

    @Test void 끊지_못했으면_끄기와_켜기_명령이_까닭으로_실패한다() throws Exception {
        TestTexts.use("en");
        vm.silentDeath = true;
        VmDesk desk = desk();
        on();
        String why = " the virtual machine: Android hasn’t confirmed that it stopped, so it may still be running";
        assertEquals("Couldn’t stop" + why, assertThrows(ShownFailure.class, () -> desk.stop(true, p -> { })).text());
        assertEquals("Couldn’t start" + why, assertThrows(ShownFailure.class, () -> desk.start(0, p -> { })).text());
        assertEquals("Couldn’t stop" + why, assertThrows(ShownFailure.class, () -> desk.stop(false, p -> { })).text());
        assertEquals(1, vm.started.size());
    }

    @Test void 업데이트하는_동안에는_누가_켜도_거절하고_놓으면_켜진다() throws Exception {
        TestTexts.use("en");
        VmDesk desk = desk();
        on();
        java.io.Closeable held = desk.hold();
        assertEquals(State.UP, engine.status().state(), "켜져 있는 것은 그대로");
        assertEquals("OFF", desk.powerOff());
        for (int i = 0; i < 2; i++) {
            ShownFailure f = assertThrows(ShownFailure.class, () -> desk.start(0, p -> { }));
            assertEquals("Couldn’t start the virtual machine: Pocketop is being updated. Finish or cancel the install first", f.text());
        }
        engine.start(0);   // 명령을 지나지 않는 쪽
        assertEquals(State.OFF, engine.status().state());
        assertEquals(1, vm.started.size());
        held.close();
        assertNull(engine.status().why(), "놓은 뒤에는 까닭도 지난 것이다");
        assertTrue(desk.start(0, p -> { }).startsWith("Virtual machine on"));
    }

    @Test void 끄는_중에_켜라고_해_둔_것도_업데이트가_붙잡으면_켜지_않는다() throws Exception {
        vm.deaf = true;
        times.powerOff = 200;
        on();
        engine.stop(false);
        engine.start(0);
        engine.hold(true);
        await("까닭", () -> why() == VmWhy.Kind.UPDATING);
        assertEquals(State.OFF, engine.status().state());
        assertEquals(1, vm.started.size());
        engine.hold(false);
        assertEquals(VmWhy.Kind.FORCED, why(), "앞에서 끊긴 까닭은 남는다");
    }

    @Test void 앱이_내려가기_전에_정상으로_끄고_꺼진_것을_본다() throws Exception {
        VmDesk desk = desk();
        assertEquals("OFF", desk.powerOff(), "꺼져 있으면 바로");
        on();
        assertEquals("OFF", desk.powerOff());
        assertEquals(List.of(false), vm.powerOffs);
        assertEquals(0, vm.kills);
        assertFalse(engine.status().live());
    }

    @Test void 앱이_내려가기_전에_끊었으면_다시_떠서_말하고_한_번_켜면_잊는다() throws Exception {
        TestTexts.use("en");
        times.powerOff = 100;
        vm.deaf = true;
        VmDesk desk = desk();
        on();
        assertEquals("OFF FORCED[0]", desk.powerOff());
        desk = desk();   // 앱이 내려갔다 다시 떴다
        String cut = "Virtual machine off: Ubuntu didn’t shut down within 0 seconds, so it was powered off";
        assertTrue(desk.status().startsWith(cut + "\n"), desk.status());
        List<String> progress = new ArrayList<>();
        desk.start(0, progress::add);
        assertEquals(List.of(cut, "Virtual machine starting"), progress);
        vm.deaf = false;
        desk.stop(false, p -> { });
        assertTrue(desk().status().startsWith("Virtual machine off\n"));
    }

    @Test void 앱이_내려가기_전의_한도를_넘기면_던지고_표시가_남는다() throws Exception {
        vm.deaf = true;
        VmDesk desk = desk(100);
        on();
        assertThrows(IOException.class, desk::powerOff);
        assertTrue(files("1").markedOn(), "이대로 앱이 내려가면 다음에 갑자기 꺼졌다고 말한다");
    }

    // ================= 갑자기 꺼지는 것이 잇따름 =================

    /** 켜진 채 앱이 죽었다 다시 떴다. 앞의 것은 멈췄다고 치고 이 시험에서는 남겨 두지 않는다 */
    private void appDies() throws Exception {
        VmEngine dead = engine;
        byte[] left = Files.readAllBytes(new File(dir, "data.json").toPath());
        vm.now.end(3);
        await("앞의 것", () -> !dead.status().live());
        Files.write(new File(dir, "data.json").toPath(), left);
        engine = make();
    }

    /** 켜진 채 폰이 다시 켜졌다 */
    private void phoneRestarts() throws Exception {
        phone.boots++;
        phone.up = 100;
        appDies();
    }

    private int memory() { return vm.started.get(vm.started.size() - 1).memMb(); }

    @Test void 앱이_되풀이해_죽으면_세_번째에는_한_번_켜지_않는다() throws Exception {
        on();
        for (int i = 0; i < 2; i++) {
            appDies();
            phone.up += 60_000;
            on();
        }
        appDies();
        int tried = vm.started.size();
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.CRASHING);
        assertEquals(tried, vm.started.size());
        assertEquals(State.OFF, engine.status().state());
        assertEquals(VmWhy.Kind.ABRUPT, engine.status().before().kind(), "앞의 것이 꺼진 까닭은 남는다");
        on();   // 이제는 사람이 켜는 것이다
    }

    @Test void 드물게_죽거나_사람이_강제로_끈_것은_되풀이가_아니다() throws Exception {
        on();
        for (int i = 0; i < 4; i++) {
            appDies();
            phone.up += VmFiles.AGAIN_WINDOW_MS / 2;
            on();
        }
        engine.stop(false);
        until(State.OFF);
        vm.deaf = true;
        times.powerOff = 20;
        for (int i = 0; i < 4; i++) {
            on();
            engine.stop(false);
            until(State.OFF);
            assertEquals(VmWhy.Kind.FORCED, why());
        }
    }

    @Test void 네트워크_없이_또_켜는_것은_두_번_세지_않는다() throws Exception {
        vm.refuseNetwork = true;
        on();
        for (int i = 0; i < 2; i++) {
            appDies();
            on();
        }
    }

    @Test void 도는_중에_폰이_두_번_다시_켜지면_메모리를_줄이고_말한다() throws Exception {
        TestTexts.use("en");
        on();
        assertEquals(2048, memory());
        phoneRestarts();
        assertEquals(VmWhy.Kind.PHONE_OFF, why());
        assertFalse(files("1").markedOn(), "다시 떠도 또 세지 않는다");
        engine = make();
        on();
        assertEquals(2048, memory(), "한 번은 우연일 수 있다");
        phoneRestarts();
        on();
        assertEquals(1536, memory());
        String said = desk().status();   // 앱이 다시 떴다
        assertTrue(said.contains("memory is now 1536 MB"), said);
        engine.start(2048);
        on();
        assertEquals(2048, memory(), "사람이 고르면 그것이다");
        assertEquals(0, engine.status().lessMb());
    }

    // ================= 폰의 램을 스왑으로 =================

    /** 가상 머신에 2048MB 까지만 줄 수 있는 폰에서 켜고, 우분투가 스왑을 켰다고 할 때까지 */
    private void onWithSwap() throws Exception {
        phone.limit = 2048;
        vm.ubuntu = true;
        on();
        await("붙음", () -> swaps.limit >= 0);
        vm.now.tell("{\"event\":\"swap\",\"state\":\"on\",\"mb\":4096}");
        await("켜짐", () -> swap() == VmStatus.Swap.Now.ON);
    }

    private VmStatus.Swap.Now swap() { return engine.status().swap().now(); }

    @Test void 메모리를_적게_줄_수_있는_폰에서는_폰의_램을_스왑으로_준다() throws Exception {
        TestTexts.use("en");
        phone.limit = 2048;
        assertTrue(desk().status().contains("Phone memory as swap: up to 6784 MB when on"), desk().status());
        onWithSwap();
        assertEquals(2048, memory());
        assertEquals(SwapPlan.SWAP_MB, vm.started.get(0).swapMb());
        assertEquals(638L << 20, swaps.at);
        assertEquals(SwapPlan.SWAP_MB, swaps.size);
        await("한도", () -> swaps.limit == SwapPlan.SWAP_MB);
        phone.available = 3000;
        swaps.held = 700;
        await("남은 것만큼", () -> swaps.limit == 700 + 3000 - SwapPlan.STOP_MB);
        assertEquals(SwapPlan.SEND_HURRY_MS, swaps.sendAfter, "폰의 메모리가 줄면 담은 것을 서둘러 압축하게 한다");
        engine.stop(false);
        until(State.OFF);
        assertNull(why(), "우분투가 꺼지며 끊은 것은 잃은 것이 아니다");
        swaps.end(null);
        await("닫음", () -> swaps.closed == 1);
        assertNull(why());
    }

    @Test void 폰의_메모리가_모자라면_더_담지_않고_말하고_돌아오면_다시_담는다() throws Exception {
        TestTexts.use("en");
        onWithSwap();
        VmDesk desk = desk();   // 새 엔진이다
        onWithSwap();
        swaps.held = 900;
        phone.available = 1800;
        await("멈춤", () -> swap() == VmStatus.Swap.Now.FULL);
        assertEquals(900, swaps.limit);
        assertTrue(desk.status().contains("up to 6784 MB, 900 MB now. Not growing because the phone is low on memory"), desk.status());
        assertEquals(State.UP, engine.status().state());
        await("기록", () -> { try { return log().contains("holding no more memory for Ubuntu: 900 MB held, 0 MB of it compressed by the phone, 1800 MB left"); } catch (IOException e) { return false; } });
        phone.available = 6000;
        await("다시", () -> swap() == VmStatus.Swap.Now.ON);
        assertEquals(SwapPlan.SEND_MS, swaps.sendAfter);
        phone.zramFree = 500;
        await("폰의 스왑이 차 감", () -> swaps.sendAfter == SwapSender.OFF);
        swaps.out = 600;
        await("보낸 양의 기록", () -> { try { return log().contains("compressed by the phone: 600 MB of the 900 MB held") && log().contains("not asking the phone to compress more"); } catch (IOException e) { return false; } });
        swaps.out = 0;
        phone.appLimit = SwapPlan.APP_MB;
        await("앱의 한도", () -> swaps.limit == 102);
    }

    @Test void 붙은_스왑이_끊기면_까닭을_말하며_끈다() throws Exception {
        onWithSwap();
        swaps.end("모르는 부탁");
        until(State.DIED);
        assertEquals(VmWhy.Kind.SWAP_LOST, why());
        assertEquals(1, vm.kills);
        assertEquals(VmWhy.Kind.SWAP_LOST, files("1").lastCut().kind());
        on();
        await("다시 붙음", () -> swaps.opened == 2);
        swaps.end(null);   // 우분투 쪽이 끊었는데 가상 머신이 멈추지 않는다
        until(State.DIED);
        assertEquals(VmWhy.Kind.SWAP_LOST, why());
    }

    @Test void 스왑이_붙지_않아도_우분투는_돈다() throws Exception {
        TestTexts.use("en");
        phone.limit = 2048;
        vm.ubuntu = true;
        swaps.refuse = true;
        VmDesk desk = desk();
        on();
        await("안 됨", () -> swap() == VmStatus.Swap.Now.FAILED);
        assertTrue(desk.status().contains("Phone memory as swap: couldn’t connect"), desk.status());
        assertTrue(log().contains("no swap on the phone's memory"), log());
        engine.stop(false);
        until(State.OFF);
        swaps.refuse = false;
        swaps.silent = true;
        times.swapRedial = 10;
        times.swapBy = 50;
        on();
        await("인사 없음", () -> swap() == VmStatus.Swap.Now.FAILED && swaps.closed == 1);
        assertEquals(State.UP, engine.status().state());
        assertEquals(0, vm.kills);
    }

    @Test void 우분투가_스왑을_켜지_못했다고_하면_그렇게_말한다() throws Exception {
        phone.limit = 2048;
        vm.ubuntu = true;
        on();
        vm.now.tell("{\"event\":\"swap\",\"state\":\"failed\",\"error\":\"swapon\"}");
        await("안 됨", () -> swap() == VmStatus.Swap.Now.FAILED);
        assertEquals(State.UP, engine.status().state());
    }

    @Test void 디스크의_우분투가_답하기_전에는_스왑을_붙이지_않는다() throws Exception {
        phone.limit = 2048;
        on();   // initrd 가 답했다
        assertEquals(0, swaps.opened);
        assertEquals(VmStatus.Swap.Now.WAITING, swap());
        vm.ubuntu = true;
        vm.now.drop();
        await("붙음", () -> swaps.opened == 1);
        vm.now.drop();
        await("다시 이어짐", () -> engine.status().answers());
        Thread.sleep(50);
        assertEquals(1, swaps.opened, "제어가 다시 이어져도 스왑은 하나다");
    }

    @Test void 한_번에_붙지_않으면_다시_건다() throws Exception {
        times.swapRedial = 10;
        swaps.deafTimes = 2;
        onWithSwap();
        assertEquals(3, swaps.dialed);
        assertEquals(1, swaps.opened);
        assertEquals(State.UP, engine.status().state());
    }

    @Test void 붙잡힌_메모리가_선을_넘은_채로_있으면_디스크를_맞추고_끈다() throws Exception {
        times.guard = 40;
        phone.pinned = 300;
        onWithSwap();
        assertTrue(log().contains("pinned memory before the start: 300 MB"), log());
        phone.pinned = 300 + 2048 + 640 + GpuRoom.MOST_MB;   // 가상 머신의 메모리를 다 만지고 창(두 번 세어진다)과 창 밖의 그림도 가득 쓴다
        await("늘어난 것을 적음", () -> { try { return log().contains("pinned memory: 3712 MB more"); } catch (IOException e) { return false; } });
        Thread.sleep(400);
        assertEquals(State.UP, engine.status().state());
        phone.pinned += SwapPlan.PINNED_OVER_MB + 1;
        Thread.sleep(60);
        phone.pinned--;   // 다른 앱이 잠깐 붙잡았다 놓았다
        Thread.sleep(400);
        assertEquals(State.UP, engine.status().state());
        phone.pinned++;
        until(State.DIED);
        assertEquals(List.of(true), vm.powerOffs, "디스크를 맞추고, 서비스는 기다리지 않는다");
        assertEquals(VmWhy.of(VmWhy.Kind.PINNED, 3813).text(), engine.status().why().text());
        assertEquals(0, vm.kills);
    }

    @Test void 메모리_쪽이_4KB_가_아닌_폰에서는_스왑_없이_켜고_까닭을_말한다() throws Exception {
        TestTexts.use("en");
        phone.limit = 2048;
        phone.page = 16384;
        VmDesk desk = desk();
        assertTrue(desk.status().contains("not available, this phone’s memory pages aren’t 4 KB"), desk.status());
        desk.swap("on");
        on();
        assertEquals(2048, memory());
        assertEquals(0, vm.started.get(0).swapMb());
        assertTrue(desk.status().contains("not available"), desk.status());
    }

    @Test void 스왑을_끄면_다음에_켤_때부터_예전처럼_켠다() throws Exception {
        TestTexts.use("en");
        phone.limit = 2048;
        VmDesk desk = desk();
        assertEquals("Set to off", desk.swap("off"));
        assertEquals("Phone memory as swap: off. To turn it on: pocketop vm swap auto", desk.swap(null));
        on();
        assertEquals(2048, memory());
        assertEquals(0, vm.started.get(0).swapMb());
        assertTrue(desk.swap("auto").contains("next time"));
        assertEquals(0, swaps.opened);
        engine.stop(false);
        until(State.OFF);
        on();
        assertEquals(2048, memory());
        phone.limit = 5120;
        engine.stop(false);
        until(State.OFF);
        assertTrue(desk.status().contains("not used, this phone can give Ubuntu more memory directly"), desk.status());
    }

    @Test void 줄여도_데스크탑이_뜨는_크기까지다() throws Exception {
        on();
        for (int i = 0; i < 8; i++) {
            phoneRestarts();
            on();
        }
        assertEquals(VmEngine.MIN_MB, memory());
    }

    @Test void 제대로_끄면_폰이_다시_켜진_것을_처음부터_센다() throws Exception {
        for (int i = 0; i < 3; i++) {
            on();
            phoneRestarts();
            on();
            engine.stop(false);
            until(State.OFF);
        }
        on();
        assertEquals(2048, memory());
    }

    @Test void 폰이_꺼진다고_하면_끄고_버티면_서비스를_기다리지_않게_한다() throws Exception {
        times.phoneOff = 50;
        vm.deaf = true;
        on();
        engine.phoneOff();
        await("서두름", () -> vm.powerOffs.equals(List.of(false, true)));
        vm.now.end(3);
        until(State.OFF);
    }

    @Test void 안드로이드가_폰을_끈_것은_다_끄지_못했어도_멎은_것으로_세지_않는다() throws Exception {
        vm.deaf = true;   // 우분투가 제때 꺼지지 못했다
        for (int i = 0; i < 4; i++) {
            on();
            engine.phoneOff();
            phoneRestarts();
            assertEquals(VmWhy.Kind.PHONE_OFF, why());
        }
        on();
        assertEquals(2048, memory());
    }

    @Test void 앞에_갑자기_꺼진_까닭과_고친_디스크를_켜진_뒤에도_말한다() throws Exception {
        TestTexts.use("en");
        on();
        appDies();
        VmDesk desk = desk();
        on();
        vm.now.tell("{\"event\":\"boot\",\"state\":\"checking\",\"disk\":\"home\"}");
        await("확인 중", () -> engine.status().disk() == VmStatus.Disk.CHECKING);
        vm.now.tell("{\"event\":\"boot\",\"state\":\"ok\",\"system\":\"clean\",\"home\":\"repaired\"}");
        await("고침", () -> engine.status().disk() == VmStatus.Disk.REPAIRED);
        String said = desk.status();
        assertTrue(said.startsWith("Virtual machine on\n"), said);
        assertTrue(said.contains("\nLast time it stopped: The app process holding it ended\nThe Ubuntu disk was checked and repaired"), said);
        String log = String.join("\n", new VmLog(dir).tail(false, 100));
        assertTrue(log.contains("the last run did not shut down properly: ABRUPT") && log.contains("disk check: state=ok system=clean home=repaired"), log);
        engine.stop(false);
        until(State.OFF);
        assertNull(engine.status().before());
    }

    // ================= 콘솔 기록 =================

    @Test void 기록은_이번_것과_앞_것만_두고_차면_앞쪽을_버린다() throws Exception {
        VmLog log = new VmLog(dir, 100);
        log.begin();
        for (int i = 0; i < 50; i++) log.console(("line " + i + "\n").getBytes(StandardCharsets.UTF_8), i < 10 ? 7 : 8);
        List<String> l = log.tail(false, 1000);
        assertEquals("line 49", l.get(l.size() - 1));
        assertTrue(l.size() > 12 && l.size() <= 25, "" + l.size());
        assertEquals(List.of("line 48", "line 49"), log.tail(false, 2));
        log.begin();
        assertEquals(List.of(), log.tail(false, 10));
        assertEquals("line 49", log.tail(true, 1).get(0));
        log.console("새 것\n".getBytes(StandardCharsets.UTF_8), 8);
        assertEquals(List.of("새 것"), log.tail(false, 10));
    }

    private static final String GETTING = "{\"event\":\"install\",\"state\":\"running\",\"what\":\"desktop\"}";

    /** 까는 중으로 켠다 */
    private void installing(boolean agreed) throws Exception {
        new VmDisks(dir, 1 << 20, 2 << 20).write(new VmDisks.Setup(agreed, 0, false, false, false));
        engine.install(() -> VmDisks.Fresh.MISSING);
        until(State.UP);
    }

    private void tell(String event) throws Exception {
        vm.now.tell(event);
        await("사건", () -> engine.events().containsKey("install") && engine.events().get("install").contains(event.contains("done") ? "done" : event.contains("setup") ? "setup" : "desktop"));
    }

    @Test void 까는_동안_허락받지_않은_모바일_데이터가_되면_끄고_까닭을_남긴다() throws Exception {
        installing(false);
        tell(GETTING);
        phone.net = Net.NONE;
        Thread.sleep(100);
        assertEquals(State.UP, engine.status().state(), "네트워크가 없는 것은 우분투가 기다린다");
        phone.net = Net.METERED;
        until(State.OFF);
        assertEquals(VmWhy.Kind.METERED, why());
        assertEquals(List.of(false), vm.powerOffs);
        assertEquals(0, vm.kills);
    }

    @Test void 허락의_표시를_읽지_못하면_허락이_없는_것이다() throws Exception {
        installing(true);
        Files.write(new File(dir, VmDisks.INSTALLING).toPath(), new byte[] {'{'});
        tell(GETTING);
        phone.net = Net.METERED;
        until(State.OFF);
        assertEquals(VmWhy.Kind.METERED, why());
    }

    @Test void 허락했거나_받지_않는_걸음이거나_다_깔렸으면_끄지_않는다() throws Exception {
        phone.net = Net.METERED;
        installing(true);
        tell(GETTING);
        Thread.sleep(100);
        assertEquals(State.UP, engine.status().state(), "허락했다");
        tell("{\"event\":\"install\",\"state\":\"running\",\"what\":\"desktop-setup\"}");
        installing(false);   // 받는 걸음이 끝난 뒤에 거둔다. 먼저 거두면 그 틈에 지킴이가 끈다
        Thread.sleep(100);
        assertEquals(State.UP, engine.status().state(), "받지 않는 걸음이다");
        tell("{\"event\":\"install\",\"state\":\"done\",\"what\":\"desktop\"}");
        Thread.sleep(100);
        assertEquals(State.UP, engine.status().state(), "다 깔렸다고 우분투가 말했다. 표시는 화면 쪽이 지운다");
        new VmDisks(dir, 1 << 20, 2 << 20).done();
        tell(GETTING);
        Thread.sleep(100);
        assertEquals(State.UP, engine.status().state(), "쓰는 중에는 보지 않는다");
    }

    @Test void 더_새_앱이_쓰던_디스크면_까닭을_말하고_아무것도_쓰지_않는다() throws Exception {
        Files.writeString(new File(dir, "format.json").toPath(), "{\"system.img\": 9}");
        engine.start(0);
        await("까닭", () -> why() == VmWhy.Kind.DISK_NEWER);
        until(State.OFF);
        assertEquals(0, vm.started.size());
        assertEquals(1, new File(dir, "system.img").length());
        assertEquals(1, new File(dir, "home.img").length());
        assertFalse(new File(dir, "Image").exists(), "커널을 풀지도 않는다");
        assertFalse(files("1").markedOn());

        assertTrue(new File(dir, "format.json").delete());   // 앱을 다시 새것으로
        on();
    }
}
