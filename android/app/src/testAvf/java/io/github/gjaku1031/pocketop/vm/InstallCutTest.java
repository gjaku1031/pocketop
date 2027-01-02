package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.AvfSetup;
import io.github.gjaku1031.pocketop.guest.SetupForTest;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup.Job;
import io.github.gjaku1031.pocketop.relay.RelayControl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 다시 깔기를 허락한 뒤의 걸음마다 앱이나 {@code :vm} 을 끊고, 그다음에 켜는 길(모니터의 데스크탑, {@code vm start}, 앱이 뜰 때의 잇기)을
 * 어느 차례로 불러도 디스크가 그대로인지. 설치 일꾼, 켜고 끄는 차례, 디스크는 진짜이고 AVF 와 프로세스 사이의 Binder 만 가짜다.
 */
class InstallCutTest {
    /** 폰의 파일은 이 시험과 상관없다 */
    private static final VmEngine.Linked NOTHING_LINKED = new VmEngine.Linked() {
        @Override public void on(Hypervisor.Machine machine, RelayControl wire) { }
        @Override public void off() { }
    };

    /** 끊는 자리 */
    private enum Cut { GRANT, POWER_OFF, ASKED, BEFORE, SYSTEM_MADE, HOME_MADE, INSTALLING }

    private enum Dies { APP, VM, BOTH }

    private static final List<List<String>> ORDERS = List.of(
            List.of("데스크탑", "vm start", "잇기"), List.of("데스크탑", "잇기", "vm start"), List.of("vm start", "데스크탑", "잇기"),
            List.of("vm start", "잇기", "데스크탑"), List.of("잇기", "데스크탑", "vm start"), List.of("잇기", "vm start", "데스크탑"));

    @TempDir File root;
    private int dirs;

    /** 그 프로세스가 그 자리에서 죽었다 */
    private static final class Killed extends Error { }

    private static void await(String what, BooleanSupplier done) throws InterruptedException {
        long by = System.nanoTime() + 10_000_000_000L;
        while (!done.getAsBoolean()) {
            if (System.nanoTime() > by) throw new AssertionError("오지 않음: " + what);
            Thread.sleep(1);
        }
    }

    /** 폰 한 대: {@code :vm} 하나와 앱의 화면 쪽 하나. 저마다 죽었다 다시 뜬다 */
    private final class Device {
        final File dir = new File(root, "" + dirs++);
        final VmDisks disks = new VmDisks(dir, 1 << 14, 1 << 15);
        final FakeVm fake = new FakeVm();
        final List<VmClient.StatusListener> watchers = new CopyOnWriteArrayList<>();
        volatile VmEngine engine;
        volatile App app;
        volatile Cut cut;
        volatile Dies dies;
        volatile boolean wasCut;

        Device() throws Exception {
            assertTrue(dir.mkdirs());
            for (File f : disks.all()) {
                byte[] b = new byte[8192];
                Arrays.fill(b, (byte) 7);
                Files.write(f.toPath(), b);
            }
            openVm();
            app = new App(this);
        }

        void openVm() {
            VmDisks own = new VmDisks(dir, 1 << 14, 1 << 15);
            int[] at = {Cut.BEFORE.ordinal()};
            own.between = () -> reach(Cut.values()[at[0]++]);
            VmEngine[] e = new VmEngine[1];
            VmFiles files = new VmFiles(dir, own, name -> new ByteArrayInputStream(name.equals("Image") ? VmEngineTest.kernel(1) : new byte[] {1}), "1");
            VmEngine.Times t = new VmEngine.Times();
            t.dial = t.relink = t.guard = 2;
            t.killed = 100;
            engine = e[0] = new VmEngine(files, new VmLog(dir), new VmEngineTest.Phone(), fake, t, "t",
                    () -> { if (engine == e[0]) tell(e[0]); }, NOTHING_LINKED, new FakeSwap());
        }

        private void tell(VmEngine e) { for (VmClient.StatusListener l : watchers) tell(l, e); }

        private void tell(VmClient.StatusListener l, VmEngine e) {
            VmStatus s = e.status();
            l.status(s);
            e.events().forEach((name, json) -> l.event(s.run(), name, json));
        }

        /** 이 자리에서 끊기로 했으면 끊는다. 부른 쪽의 프로세스가 죽으면 던진다 */
        void reach(Cut here) {
            if (here != cut || wasCut) return;
            wasCut = true;
            boolean inVm = here.ordinal() >= Cut.BEFORE.ordinal() && here != Cut.INSTALLING;
            if (dies != Dies.VM) app.die();
            if (dies != Dies.APP) killVm();
            if (inVm ? dies == Dies.APP : dies == Dies.VM) return;
            Thread.currentThread().setUncaughtExceptionHandler((t, e) -> { });
            throw new Killed();
        }

        private void killVm() {
            VmStatus was = engine.status();
            FakeVm.Running r = fake.now;
            fake.now = null;
            openVm();
            if (r != null) r.end(-1);
            if (was.live()) for (VmClient.StatusListener l : watchers) l.status(new VmStatus(VmClient.State.DIED, VmWhy.of(VmWhy.Kind.ABRUPT), 0, 0, false, false, 2048, was.run(), VmClient.Ubuntu.ABSENT, null, 0, VmStatus.Disk.FINE, VmStatus.Swap.NONE, VmStatus.Ended.NONE));
        }

        void settle() throws InterruptedException {
            await("가상 머신이 멎기: " + engine.status(), () -> switch (engine.status().state()) {
                case STARTING, STOPPING -> false;
                case UP -> engine.status().answers();
                default -> true;
            });
        }

        void close() throws InterruptedException {
            app.die();
            engine.stop(true);
            settle();
        }

        /** 디스크의 inode 와 내용 */
        byte[][] look() throws IOException {
            byte[][] out = new byte[4][];
            int i = 0;
            for (File f : disks.all()) {
                out[i++] = String.valueOf(Files.readAttributes(f.toPath(), java.nio.file.attribute.BasicFileAttributes.class).fileKey()).getBytes();
                out[i++] = Files.readAllBytes(f.toPath());
            }
            return out;
        }

        boolean homeKept() throws IOException { return disks.home().length() == 8192 && Files.readAllBytes(disks.home().toPath())[0] == 7; }
    }

    /** 앱의 화면 쪽 프로세스 하나 */
    private static final class App {
        final Device d;
        final AvfSetup setup;
        final VmDesk desk;
        volatile boolean dead;
        private volatile Thread worker;

        App(Device d) {
            this.d = d;
            desk = new VmDesk(() -> new Remote(this), new VmLog(d.dir), 5000);
            setup = new SetupForTest().make(new VmDisks(d.dir, 1 << 14, 1 << 15), new Port(this), new AvfSetup.Grants() {
                @Override public boolean missing() { return true; }
                @Override public boolean reachable() { return true; }
                @Override public void get() { d.reach(Cut.GRANT); }
            }, r -> {
                worker = new Thread(() -> {
                    try {
                        r.run();
                    } catch (Killed e) {
                        // 죽었다
                    }
                });
                worker.start();
            });
        }

        void die() {
            dead = true;
            d.tell(d.engine);   // 기다리던 것을 깨워 죽은 것을 보게 한다
        }

        void join() throws InterruptedException {
            if (worker == null) return;
            worker.join(10_000);
            assertFalse(worker.isAlive(), "일꾼이 끝나지 않는다");
        }
    }

    /** 앱에서 {@code :vm} 에 닿는 길. {@link VmClient} 와 같은 차례이고, 앱이 죽었으면 허락도 답하지 못한다 */
    private static final class Remote implements VmDesk.Remote {
        private final App app;
        private volatile VmClient.StatusListener to;

        Remote(App app) { this.app = app; }

        @Override public void watch(VmClient.StatusListener l) {
            to = l;
            app.d.watchers.add(l);
            app.d.tell(l, app.d.engine);
        }

        @Override public void start(int memMb) { app.d.engine.start(memMb); }

        @Override public void install(VmDisks.Permit p) {
            VmDisks.Permit asks = () -> app.dead ? null : p.take();
            if (app.d.cut == Cut.ASKED && !app.d.wasCut) {
                try {
                    app.d.reach(Cut.ASKED);
                } finally {
                    if (app.d.dies == Dies.APP) app.d.engine.install(asks);   // 켜라는 말은 이미 갔고 앱만 죽었다
                }
            }
            app.d.engine.install(asks);
        }

        @Override public void stop(boolean force) { app.d.engine.stop(force); }

        @Override public void hold() { throw new AssertionError(); }
        @Override public void swap(SwapPlan.Choice choice) { throw new AssertionError(); }

        @Override public void close() { app.d.watchers.remove(to); }
    }

    /** 진짜 {@link VmDesk} 앞에서 끊는 자리만 본다 */
    private record Port(App app) implements VmPort {
        @Override public String status() throws IOException { return app.desk.status(); }
        @Override public String start(int memMb, Consumer<String> progress) throws IOException { return app.desk.start(memMb, progress); }
        @Override public String stop(boolean force, Consumer<String> progress) { throw new AssertionError(); }
        @Override public Closeable hold() { throw new AssertionError(); }
        @Override public String swap(String choice) { throw new AssertionError(); }
        @Override public List<String> log(boolean previous, int lines) { throw new AssertionError(); }

        @Override public String powerOff() throws IOException {
            app.d.reach(Cut.POWER_OFF);
            return app.desk.powerOff();
        }

        @Override public void install(VmDisks.Fresh fresh, VmInstall.Watch w) throws IOException {
            app.desk.install(fresh, new VmInstall.Watch() {
                private void alive() { if (app.dead) throw new Killed(); }

                @Override public void said(InstallStep s) {
                    alive();
                    if (s.what().equals("desktop")) app.d.reach(Cut.INSTALLING);
                    w.said(s);
                }

                @Override public IOException stop(InstallStep s) {
                    alive();
                    return w.stop(s);
                }

                @Override public void joined() { w.joined(); }
            });
        }
    }

    /** 켜는 길 하나를 지난다 */
    private static void turnOn(Device d, String how) throws Exception {
        boolean unfinished = d.disks.setup() != null, live = d.engine.status().live();
        int before = d.fake.started.size();
        switch (how) {
            case "데스크탑" -> d.engine.start(0);   // gui/VmDesktop.startMachine
            case "vm start" -> {
                try {
                    d.app.desk.start(0, p -> { });
                } catch (IOException e) {
                    assertTrue(unfinished, String.valueOf(e));
                }
            }
            case "잇기" -> {
                d.app.setup.resume();
                return;
            }
            default -> throw new AssertionError(how);
        }
        if (unfinished && !live) {
            assertEquals(VmWhy.Kind.UNFINISHED, d.engine.status().why() == null ? null : d.engine.status().why().kind());
            assertEquals(before, d.fake.started.size(), "덜 깔린 우분투를 켠다");
        }
    }

    @Test void 어디서_끊겼다_어느_차례로_켜도_디스크를_바꾸지_않는다() throws Exception {
        int cuts = 0;
        for (Cut cut : Cut.values()) for (Dies dies : Dies.values()) for (boolean keep : new boolean[] {true, false}) for (List<String> order : ORDERS) {
            if (dies == Dies.VM && cut.ordinal() <= Cut.ASKED.ordinal()) continue;   // 그때까지 :vm 이 하는 일이 없다
            String where = cut + " " + dies + (keep ? " 홈만 남기기 " : " 전부 지우기 ") + order;
            Device d = new Device();
            try {
                d.engine.start(0);   // 쓰던 우분투가 켜져 있다
                d.settle();
                d.cut = cut;
                d.dies = dies;
                d.app.setup.start(Job.BASE, keep);
                if (cut == Cut.INSTALLING) {
                    await("켜짐: " + where, () -> d.fake.started.size() == 2 && d.engine.status().answers());
                    d.fake.now.tell("{\"event\":\"install\",\"state\":\"running\",\"step\":6,\"of\":7,\"what\":\"desktop\"}");
                }
                d.app.join();
                assertTrue(d.wasCut, "끊는 자리를 지나지 않았다: " + where);
                d.settle();
                cuts++;
                if (keep || cut.ordinal() <= Cut.SYSTEM_MADE.ordinal() && dies != Dies.APP || cut.ordinal() <= Cut.ASKED.ordinal())
                    assertTrue(d.homeKept(), where);
                if (d.app.dead) d.app = new App(d);
                byte[][] was = d.look();
                for (String how : order) {
                    turnOn(d, how);
                    d.settle();
                }
                byte[][] now = d.look();
                for (int i = 0; i < was.length; i++) assertArrayEquals(was[i], now[i], where + ": " + (i < 2 ? "system.img" : "home.img"));
            } catch (AssertionError e) {
                throw new AssertionError(where, e);
            } finally {
                d.close();
            }
            d.app.join();
        }
        assertEquals((7 * 2 + 4) * 2 * ORDERS.size(), cuts);
    }

    @Test void 끊긴_뒤_다시_고르면_그때_허락한_대로_깔린다() throws Exception {
        Device d = new Device();
        d.cut = Cut.POWER_OFF;
        d.dies = Dies.BOTH;
        d.app.setup.start(Job.BASE, false);
        d.app.join();
        d.app = new App(d);
        d.engine.start(0);
        assertEquals(VmWhy.Kind.UNFINISHED, d.engine.status().why().kind());
        d.app.setup.start(Job.BASE, false);
        await("켜짐", () -> d.fake.started.size() == 1 && d.engine.status().answers());
        assertFalse(d.homeKept());
        d.fake.now.tell("{\"event\":\"install\",\"state\":\"done\"}");
        d.app.join();
        assertNull(d.app.setup.error());
        assertTrue(d.disks.installed());
        d.close();
    }
}
