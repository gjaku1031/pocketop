package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.guest.MarkedProcesses;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.BackupTrip;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.TestNotices;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/** 확장의 저절로 도는 프로그램 (규격 3.9). 시간은 가짜다: 기다리면 그만큼 흐른다 */
@Timeout(30)
class ServicesTest {
    /** 프로세스 하나 */
    private static final class Proc {
        final int pid;
        final String mark;
        /** 끝나면 부를 것. 낳은 프로세스면 null */
        final IntConsumer ended;
        boolean stubborn;
        Proc(int pid, String mark, IntConsumer ended) { this.pid = pid; this.mark = mark; this.ended = ended; }
    }

    /** 우분투 없는 폰. 온 일은 부른 스레드에서 차례대로 한다 */
    private static final class Phone implements Services.Port {
        private record Later(long at, int order, Runnable r) { }

        FakeExtensionPort guest;
        Fit.Ubuntu ubuntu = Fit.Ubuntu.DESKTOP;
        boolean desktopUp, broken;
        long now = 1_000_000;
        private int next = 100, order;
        final Map<Integer, Proc> alive = new TreeMap<>();
        /** 띄우고 신호를 보낸 차례 */
        final List<String> log = new ArrayList<>();
        private final PriorityQueue<Later> later = new PriorityQueue<>(Comparator.comparingLong(Later::at).thenComparingInt(Later::order));
        private final List<Runnable> queue = new ArrayList<>();
        private boolean working;

        @Override public synchronized Map<String, Records.Entry> records() { return Records.read(guest.guestHome()); }
        @Override public boolean placed(Records.Entry e) { return new File(guest.guestRoot(), e.dir()).isDirectory(); }
        @Override public Fit.Ubuntu ubuntu() { return ubuntu; }
        @Override public boolean desktopUp() { return desktopUp; }

        @Override public void start(Services.Key key, boolean desktop, IntConsumer ended) throws IOException {
            if (broken) throw new IOException("없음");
            alive.put(next, new Proc(next, key.mark(), ended));
            next++;
            log.add("start " + key.mark() + (desktop ? " desktop" : ""));
        }

        /** 앞의 프로그램이 낳은 것. 부모가 끝나도 남는다 */
        Proc child(String mark) {
            Proc p = new Proc(next++, mark, null);
            alive.put(p.pid, p);
            return p;
        }

        Proc find(String mark) { return alive.values().stream().filter(p -> p.mark.equals(mark) && p.ended != null).findFirst().orElseThrow(() -> new AssertionError(mark + " 이 없음: " + log)); }

        void exit(String mark, int code) {
            Proc p = find(mark);
            alive.remove(p.pid);
            p.ended.accept(code);
        }

        @Override public List<Integer> marked(Predicate<String> mark) { return alive.values().stream().filter(p -> mark.test(p.mark)).map(p -> p.pid).toList(); }

        @Override public void signal(int pid, boolean kill) {
            Proc p = alive.get(pid);
            log.add((kill ? "KILL " : "TERM ") + p.mark + (p.ended == null ? " 자식" : ""));
            if (p.stubborn && !kill) return;
            alive.remove(pid);
            if (p.ended != null) p.ended.accept(kill ? 137 : 143);
        }

        @Override public long now() { return now; }
        @Override public void pause(long ms) { now += ms; }

        @Override public synchronized void post(long delay, Runnable r) {
            if (delay > 0) { later.add(new Later(now + delay, order++, r)); return; }
            queue.add(r);
            if (working) return;
            working = true;
            while (!queue.isEmpty()) queue.remove(0).run();
            working = false;
        }

        /** 시간이 흐른다. 그 사이에 할 일이 된 것을 한다 */
        void pass(long ms) {
            long end = now + ms;
            while (!later.isEmpty() && later.peek().at <= end) {
                Later l = later.remove();
                now = Math.max(now, l.at);
                post(0, l.r);
            }
            now = Math.max(now, end);
        }

        List<String> take() {
            List<String> out = List.copyOf(log);
            log.clear();
            return out;
        }
    }

    @TempDir Path dir;
    private final Phone phone = new Phone();
    private FakeExtensionPort port;
    private Services services;
    /** 깔린 것을 다시 읽으라고 한 횟수 */
    private int settled;

    @BeforeEach void make() {
        port = new FakeExtensionPort(dir.toFile());
        phone.guest = port;
        services = new Services(phone, () -> settled++);
        port.services = services::hold;
    }

    @Test void 깔린_것을_다시_읽는_것은_일이_다_끝난_뒤_한_번() {
        services.refresh();
        assertEquals(0, settled, "끊긴 일을 정리하기 전에는 읽지 않는다");
        services.on();
        assertEquals(1, settled);
        Runnable one = services.hold(List.of("example.a")), all = services.holdAll();
        services.desktop(true);
        one.run();
        assertEquals(1, settled, "하나라도 내려 둔 동안에는 읽지 않는다");
        all.run();
        assertEquals(2, settled);
        services.off();
        assertEquals(2, settled);
    }

    @Test void 앱의_배경_사진은_확장이_없어도_우분투를_쓰는_동안_엔진에_시킬_수_있다() {
        assertFalse(services.ready(ExtensionSetting.APP));
        services.on();
        assertTrue(services.ready(ExtensionSetting.APP));
        Runnable all = services.holdAll();
        assertFalse(services.ready(ExtensionSetting.APP), "우분투를 갈아 끼우는 중");
        all.run();
        assertTrue(services.ready(ExtensionSetting.APP));
        phone.ubuntu = Fit.Ubuntu.NONE;
        services.refresh();
        assertFalse(services.ready(ExtensionSetting.APP));
    }

    private static Map<String, Object> program(String id, String when, String restart) {
        Map<String, Object> m = Examples.object("id", id, "cmd", Examples.array(id), "when", when);
        if (restart != null) m.put("restart", restart);
        return m;
    }

    /** services 는 "이름 when [restart]" */
    private static Map<String, Object> manifest(String id, String version, List<String> services, List<String> startup) {
        Map<String, Object> m = FakeExtensionPort.manifest(id, version);
        List<Object> s = new ArrayList<>(), u = new ArrayList<>();
        for (String one : services) { String[] w = one.split(" "); s.add(program(w[0], w[1], w.length > 2 ? w[2] : null)); }
        for (String one : startup) { String[] w = one.split(" "); u.add(program(w[0], w[1], null)); }
        if (!s.isEmpty()) m.put("services", s);
        if (!u.isEmpty()) m.put("startup", u);
        return m;
    }

    private void installed(String id, List<String> services, List<String> startup) { port.installed(manifest(id, "1.0.0", services, startup), "official"); }

    // ================= 때 =================
    @Test void 우분투가_켜지면_base_를_데스크탑이_뜨면_desktop_을() {
        installed("aa", List.of("run base", "bar desktop"), List.of("once base", "layout desktop"));
        services.refresh();
        assertEquals(List.of(), phone.take(), "아직 켜지 않았다");
        services.on();
        assertEquals(List.of("start startup:aa/once", "start service:aa/run"), phone.take());
        phone.desktopUp = true;
        services.desktop(true);
        assertEquals(List.of("start startup:aa/layout desktop", "start service:aa/bar desktop"), phone.take());
        services.desktop(true);
        services.refresh();
        assertEquals(List.of(), phone.take(), "맞는 것은 건드리지 않는다");
        phone.exit("startup:aa/layout", 0);
        services.desktop(false);
        assertEquals(List.of("TERM service:aa/bar"), phone.take());
        services.desktop(true);
        assertEquals(List.of("start startup:aa/layout desktop", "start service:aa/bar desktop"), phone.take(), "데스크탑이 뜰 때마다");
    }

    @Test void 종료하면_모두_내리고_다시_띄우지_않는다() {
        installed("aa", List.of("run base always"), List.of());
        services.on();
        phone.take();
        services.off();
        assertEquals(List.of("TERM service:aa/run"), phone.take());
        services.desktop(true);
        phone.pass(3_600_000);
        assertEquals(List.of(), phone.take());
    }

    @Test void 켤_때_지난_앱이_남긴_것부터_치운다() {
        installed("aa", List.of("run base"), List.of());
        phone.child("service:aa/run");
        phone.child("service:gone/x");
        services.on();
        assertEquals(List.of("TERM service:aa/run 자식", "TERM service:gone/x 자식", "start service:aa/run"), phone.take());
    }

    @Test void 하다_만_것과_조건이_사라진_것은_띄우지_않는다() throws Exception {
        port.record(manifest("aa", "1.0.0", List.of("run base"), List.of()), "official", "updating");
        Map<String, Object> desktop = manifest("bb", "1.0.0", List.of("run base"), List.of());
        desktop.put("needs", Examples.object("ubuntu", "desktop"));
        port.installed(desktop, "official");
        installed("cc", List.of("run base"), List.of());
        phone.ubuntu = Fit.Ubuntu.NONE;
        services.on();
        assertEquals(List.of(), phone.take());
        phone.ubuntu = Fit.Ubuntu.BASE;
        services.refresh();
        assertEquals(List.of("start service:cc/run"), phone.take());
        phone.ubuntu = Fit.Ubuntu.DESKTOP;
        services.refresh();
        assertEquals(List.of("start service:bb/run"), phone.take());
        removeFolder("bb", "1.0.0");   // 우분투를 다시 깔면 기록만 남는다
        services.refresh();
        assertEquals(List.of("TERM service:bb/run"), phone.take());
    }

    private void removeFolder(String id, String version) throws IOException {
        Path folder = port.guestRoot().toPath().resolve("opt/pocketop/ext/" + id + "/" + version);
        Files.delete(folder.resolve("extension.json"));
        Files.delete(folder);
    }

    // ================= 죽으면 =================
    @Test void 죽으면_간격을_늘려_가며_다시_띄우고_거듭_죽으면_고장이다() {
        installed("aa", List.of("run base"), List.of());
        services.on();
        phone.take();
        for (long delay : new long[] {1_000, 2_000, 4_000, 8_000}) {
            phone.exit("service:aa/run", 1);
            phone.pass(delay - 1);
            assertEquals(List.of(), phone.take(), "" + delay);
            phone.pass(1);
            assertEquals(List.of("start service:aa/run"), phone.take(), "" + delay);
            assertEquals(Set.of(), services.broken());
        }
        phone.exit("service:aa/run", 1);
        assertEquals(Set.of("aa"), services.broken());
        phone.pass(3_600_000);
        services.refresh();
        assertEquals(List.of(), phone.take());
        services.hold(List.of("aa")).run();   // 업데이트나 다시 설치
        assertEquals(Set.of(), services.broken());
        assertEquals(List.of("start service:aa/run"), phone.take());
    }

    @Test void 오래_돌다_죽은_것은_처음부터_센다() {
        installed("aa", List.of("run base"), List.of());
        services.on();
        for (int i = 0; i < 20; i++) {
            phone.pass(Services.STEADY_MS);
            phone.take();
            phone.exit("service:aa/run", 137);
            phone.pass(1_000);
            assertEquals(List.of("start service:aa/run"), phone.take());
        }
        assertEquals(Set.of(), services.broken());
    }

    @Test void 다시_띄우는_규칙() {
        installed("aa", List.of("fail base on-failure", "always base always", "never base never"), List.of());
        services.on();
        phone.take();
        phone.exit("service:aa/fail", 0);
        phone.exit("service:aa/always", 0);
        phone.exit("service:aa/never", 1);
        phone.pass(60_000);
        assertEquals(List.of("start service:aa/always"), phone.take());
        assertEquals(Set.of(), services.broken());
        for (int i = 0; i < 10; i++) {   // 잘 끝나고 또 도는 것은 고장이 아니지만, 쉬지 않고 돌게 두지도 않는다
            phone.exit("service:aa/always", 0);
            phone.pass(Services.MAX_DELAY_MS);
            assertEquals(List.of("start service:aa/always"), phone.take());
        }
        phone.exit("service:aa/always", 0);
        phone.pass(Services.MAX_DELAY_MS - 1);
        assertEquals(List.of(), phone.take());
        assertEquals(Set.of(), services.broken());
    }

    @Test void 다시_띄우기_전에_앞의_것이_낳은_것을_치운다() {
        installed("aa", List.of("run base"), List.of());
        services.on();
        phone.child("service:aa/run");
        phone.take();
        phone.exit("service:aa/run", 1);
        assertEquals(List.of("TERM service:aa/run 자식"), phone.take());
        phone.pass(1_000);
        assertEquals(List.of("start service:aa/run"), phone.take());
    }

    @Test void 띄우지도_못하면_죽은_것으로_친다() {
        installed("aa", List.of("run base"), List.of());
        phone.broken = true;
        services.on();
        phone.pass(60_000);
        assertEquals(Set.of("aa"), services.broken());
    }

    /** 중첩 KWin 이 죽으면 그 창들은 함께 죽는다 (#114). 데스크탑이 내려갔다는 소식은 안 올 수 있다 */
    @Test void 데스크탑이_없어져_죽은_것은_고장으로_세지_않고_돌아오면_띄운다() {
        installed("aa", List.of("bar desktop"), List.of());
        services.on();
        phone.desktopUp = true;
        services.desktop(true);
        phone.take();
        phone.desktopUp = false;
        phone.exit("service:aa/bar", 1);
        phone.pass(600_000);
        assertEquals(List.of(), phone.take());
        assertEquals(Set.of(), services.broken());
        phone.desktopUp = true;
        phone.pass(Services.MAX_DELAY_MS);
        assertEquals(List.of("start service:aa/bar desktop"), phone.take());
    }

    // ================= startup =================
    @Test void startup_은_한_번_돌고_30초를_넘기면_내린다() {
        installed("aa", List.of(), List.of("quick base", "slow base", "fails base"));
        services.on();
        phone.take();
        phone.exit("startup:aa/quick", 0);
        phone.exit("startup:aa/fails", 3);
        phone.child("startup:aa/quick");
        phone.pass(Services.STARTUP_MS);
        assertEquals(List.of("TERM startup:aa/slow"), phone.take(), "끝난 것이 남긴 프로세스는 그대로 둔다");
        phone.pass(3_600_000);
        assertEquals(List.of(), phone.take());
        services.hold(List.of("aa")).run();
        assertEquals(List.of("TERM startup:aa/quick 자식"), phone.take(), "남긴 것은 서비스처럼 정리하고, 업데이트로 다시 돌지 않는다");
        services.holdAll().run();
        assertEquals(List.of(), phone.take(), "백업 내보내기와 데스크탑 지우기: 우분투는 꺼진 적이 없다");
        Runnable up = services.holdAll();
        services.ubuntuOff();
        assertEquals(List.of(), phone.take());
        up.run();
        assertEquals(List.of("start startup:aa/quick", "start startup:aa/slow", "start startup:aa/fails"), phone.take(), "우분투가 꺼졌다 켜졌다");
    }

    @Test void 모두_내렸다_놓으면_서비스는_다시_뜨고_데스크탑이_없어진_확장의_것은_안_뜬다() {
        installed("aa", List.of("run base"), List.of("once base"));
        installed("bb", List.of("bar desktop"), List.of("layout desktop"));
        services.on();
        services.desktop(true);
        phone.take();
        Runnable up = services.holdAll();
        assertEquals(Set.of("TERM startup:aa/once", "TERM service:aa/run", "TERM startup:bb/layout", "TERM service:bb/bar"), Set.copyOf(phone.take()));
        services.refresh();
        assertEquals(List.of(), phone.take(), "놓을 때까지 띄우지 않는다");
        services.desktop(false);
        up.run();
        assertEquals(List.of("start service:aa/run"), phone.take());
        services.desktop(true);
        assertEquals(Set.of("start startup:bb/layout desktop", "start service:bb/bar desktop"), Set.copyOf(phone.take()), "데스크탑은 꺼졌다 켜졌다");
    }

    /** 메인 프로세스만 죽었다 다시 뜸 (F-150): 화면이 붙기 전에는 데스크탑이 떠 있다고 말해 주는 것이 없다 */
    @Test void 켤_때_데스크탑이_이미_떠_있으면_남은_것을_치우고_한_벌_띄운다() {
        installed("aa", List.of("bar desktop"), List.of());
        phone.child("service:aa/bar");
        phone.desktopUp = true;
        services.on();
        assertEquals(List.of("TERM service:aa/bar 자식", "start service:aa/bar desktop"), phone.take());
        services.desktop(true);
        assertEquals(List.of(), phone.take(), "화면이 붙어도 그대로");
        services.desktop(false);
        assertEquals(List.of("TERM service:aa/bar"), phone.take());
    }

    /** 엔진은 새 판의 설치 폴더를 지우고, 옛 판의 reload 를 돌리고(1분까지), 그다음에 기록을 옛 판으로 돌린다 */
    @Test void 되돌리는_동안_데스크탑이_떠도_이미_돈_startup_을_잊지_않는다() throws Exception {
        installed("aa", List.of("run base"), List.of("once base"));
        services.on();
        phone.exit("startup:aa/once", 0);
        Runnable up = services.hold(List.of("aa"));
        phone.take();
        port.record(manifest("aa", "1.1.0", List.of("run base"), List.of("once base")), "official", "updating");
        removeFolder("aa", "1.1.0");
        services.desktop(true);
        services.desktop(false);
        assertEquals(List.of(), phone.take());
        installed("aa", List.of("run base"), List.of("once base"));
        up.run();
        assertEquals(List.of("start service:aa/run"), phone.take());
        Files.delete(Path.of(record()));   // 지운 것은 잊는다: 새로 깔면 다시 돈다
        services.refresh();
        installed("aa", List.of(), List.of("once base"));
        services.refresh();
        assertEquals(List.of("TERM service:aa/run", "start startup:aa/once"), phone.take());
    }

    @Test void 내렸다_놓으면_차례의_번호가_달라진다() throws Exception {
        installed("aa", List.of("run base"), List.of());
        installed("bb", List.of("run base"), List.of());
        assertEquals(0, services.turn("aa"), "아직 켜지 않았다");
        services.on();
        long aa = services.turn("aa"), bb = services.turn("bb");
        assertTrue(aa != 0 && services.ready("aa"));
        services.refresh();
        assertEquals(aa, services.turn("aa"));
        Runnable up = services.hold(List.of("aa"));
        assertEquals(0, services.turn("aa"));
        assertFalse(services.ready("aa"));
        up.run();
        assertTrue(services.turn("aa") != 0 && services.turn("aa") != aa);
        assertEquals(bb, services.turn("bb"), "내리지 않은 것은 그대로");
        services.holdAll().run();
        assertTrue(services.turn("bb") != bb);
    }

    // ================= 내리기 =================
    @Test void 낳은_것까지_TERM_하고_남으면_KILL_한다() {
        installed("aa", List.of("run base"), List.of());
        installed("bb", List.of("run base"), List.of());
        services.on();
        phone.child("service:aa/run").stubborn = true;
        phone.take();
        long before = phone.now;
        Runnable up = services.hold(List.of("aa"));
        assertEquals(List.of("TERM service:aa/run", "TERM service:aa/run 자식", "KILL service:aa/run 자식"), phone.take(), "bb 는 그대로");
        assertTrue(phone.now - before >= MarkedProcesses.GRACE_MS && phone.now - before < MarkedProcesses.GRACE_MS + MarkedProcesses.KILL_MS);
        services.refresh();
        phone.pass(60_000);
        assertEquals(List.of(), phone.take(), "놓을 때까지 띄우지 않는다");
        up.run();
        assertEquals(List.of("start service:aa/run"), phone.take());
    }

    @Test void 기다리던_다시_띄우기가_내린_것을_되살리지_않는다() {
        installed("aa", List.of("run base"), List.of());
        services.on();
        phone.exit("service:aa/run", 1);
        phone.take();
        Runnable up = services.hold(List.of("aa"));
        phone.pass(10_000);
        assertEquals(List.of(), phone.take());
        up.run();
        phone.pass(10_000);
        assertEquals(List.of("start service:aa/run"), phone.take(), "한 벌만");
    }

    // ================= 업데이트 (이슈 #36 의 완료 조건) =================
    private Extensions.Result update(String install) throws Exception {
        installed("aa", List.of("old base"), List.of("once base"));
        services.on();
        assertEquals(List.of("start startup:aa/once", "start service:aa/old"), phone.take());
        port.engine.put("install", install);
        Extensions extensions = new Extensions(port, TestNotices.make());
        Map<String, Object> next = manifest("aa", "1.1.0", List.of("old base"), List.of("once base"));
        return extensions.install(FakeExtensionPort.offer(next, FakeExtensionPort.OFFICIAL), Set.of(), (id, from) -> null);
    }

    private String record() { return port.guestHome().toPath().resolve(".local/state/pocketop/engine/records/aa.json").toString(); }

    @Test void 업데이트가_실패하면_옛_판의_서비스가_다시_뜬다() throws Exception {
        // 엔진은 스크립트가 실패하면 기록을 옛 판 그대로 되돌린 뒤에 답한다 (ext_engine_update_test.py test_a_failed_update_leaves_the_old_version)
        Extensions.Result r = update("cp '" + record() + "' '" + dir + "/old' && sed -i 's/\"installed\"/\"updating\"/' '" + record() + "' && mv '" + dir + "/old' '" + record()
                + "'; echo '{\"ok\": false, \"error\": {\"code\": \"script-failed\", \"exit\": 1, \"ext\": \"aa\"}, \"notes\": []}'; exit 1");
        assertFalse(r.done());
        assertEquals(List.of("check", "hold aa", "install", "up"), port.events);
        assertEquals(List.of("TERM startup:aa/once", "TERM service:aa/old", "start service:aa/old"), phone.take());
    }

    @Test void 업데이트가_되면_새_판의_서비스가_뜬다() throws Exception {
        Extensions.Result r = update("mkdir '" + port.guestRoot() + "/opt/pocketop/ext/aa/1.1.0'; sed -i -e 's/1\\.0\\.0/1.1.0/g' -e 's/\"old\"/\"new\"/g' '" + record() + "'; echo '{\"ok\": true, \"result\": {\"id\": \"aa\"}}'");
        assertTrue(r.done(), r.title());
        assertEquals(List.of("TERM startup:aa/once", "TERM service:aa/old", "start service:aa/new"), phone.take());
    }

    @Test void 되돌리지도_못했으면_띄우지_않고_다음에_정리한_뒤에_뜬다() throws Exception {
        port.engine.put("recover", "kill -9 $$");
        Extensions.Result r = update("sed -i 's/\"installed\"/\"updating\"/' '" + record() + "'; kill -9 $$");
        assertFalse(r.done());
        assertEquals(List.of("TERM startup:aa/once", "TERM service:aa/old"), phone.take());
        port.engine.put("recover", "sed -i 's/\"updating\"/\"installed\"/' '" + record()
                + "'; echo '{\"ok\": true, \"result\": {\"recovered\": [{\"id\": \"aa\", \"version\": \"1.0.0\", \"was\": \"updating\", \"now\": \"kept\", \"notes\": []}]}}'");
        assertEquals(List.of("업데이트가 끊겨 이전 버전으로 되돌림: aa 1.0.0"), new Extensions(port, TestNotices.make()).recover());
        assertEquals(List.of("start service:aa/old"), phone.take());
    }

    @Test void 고장난_확장은_같은_판을_다시_깔_수_있고_그러면_다시_띄운다() throws Exception {
        installed("aa", List.of("run base"), List.of("once base"));
        services.on();
        phone.exit("startup:aa/once", 0);
        for (int i = 0; i < Services.GIVE_UP; i++) {
            phone.exit("service:aa/run", 1);
            phone.pass(Services.MAX_DELAY_MS);
        }
        port.broken = services.broken();
        assertEquals(Set.of("aa"), port.broken);
        phone.take();
        Extensions.Result r = new Extensions(port, TestNotices.make())
                .install(FakeExtensionPort.offer(manifest("aa", "1.0.0", List.of("run base"), List.of("once base")), FakeExtensionPort.OFFICIAL), Set.of(), (id, from) -> null);
        assertTrue(r.done(), r.title());
        assertEquals(Set.of(), services.broken());
        assertEquals(List.of("start service:aa/run"), phone.take(), "업데이트처럼 startup 은 다시 돌지 않는다");
    }

    // ================= 우분투가 바뀐 뒤 묻는 동안 (#35) =================
    private final Notices notices = TestNotices.make();

    /** 깔아 장부와 묶음까지 남긴 뒤 켠다 */
    private void kept() throws Exception {
        Map<String, Object> m = manifest("aa", "1.0.0", List.of("run base"), List.of("once base"));
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(() -> new Extensions(port, notices).install(FakeExtensionPort.offer(m, FakeExtensionPort.OFFICIAL), Set.of(), (id, from) -> null));
        TestNotices.first(notices);
        port.installed(m, "official");
        AgainTest.allow(notices);
        assertTrue(f.get(20, TimeUnit.SECONDS).done());
        services.on();
        phone.exit("startup:aa/once", 0);
        phone.take();
    }

    /** 앱이 죽고 다시 떴다: 앞 앱이 내려 둔 것도, 돌린 startup 도 모른다. PocketopService 의 차례로 */
    private Extensions reborn() throws Exception {
        BackupTrip.reopen(port.files());
        services = new Services(phone, () -> settled++);
        port.services = services::hold;
        Extensions e = new Extensions(port, notices);
        e.recover();
        services.on();
        return e;
    }

    private CompletableFuture<Extensions.Result> asked(Extensions e) throws Exception {
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(e::again);
        TestNotices.first(notices);
        return f;
    }

    @Test void 가져온_뒤에는_앱이_다시_뜰_때까지_내린_채이고_다시_깔아도_한_벌씩이다() throws Exception {
        kept();
        BackupTrip backup = BackupTrip.export(port.files(), dir.resolve("backup-ubuntu"));
        services.holdAll();   // BackupRunner: 됐으면 놓지 않는다
        assertEquals(List.of("TERM service:aa/run"), phone.take());
        backup.swap(port.files());
        BackupTrip.finish(port.files());
        Extensions before = new Extensions(port, notices);
        CompletableFuture<Extensions.Result> f = asked(before);   // 앱이 다시 뜨기 전에 화면이 보여 먼저 물었다
        before.cancel();
        f.get(20, TimeUnit.SECONDS);
        assertEquals(List.of(), phone.take(), "곧 죽을 앱이 띄우면 두 벌이 된다");

        Extensions now = reborn();
        assertEquals(List.of("start startup:aa/once", "start service:aa/run"), phone.take());
        phone.exit("startup:aa/once", 0);
        f = asked(now);
        assertEquals(List.of(), phone.take(), "묻는 동안은 그대로 돈다");
        AgainTest.allow(notices);
        assertTrue(f.get(20, TimeUnit.SECONDS).done());
        assertEquals(List.of("TERM service:aa/run", "start service:aa/run"), phone.take(), "startup 은 또 돌지 않는다");
        assertEquals(1, phone.alive.size());
    }

    @Test void 가져온_뒤_거절하면_도는_것을_건드리지_않는다() throws Exception {
        kept();
        BackupTrip backup = BackupTrip.export(port.files(), dir.resolve("backup-ubuntu"));
        services.holdAll();
        backup.swap(port.files());
        BackupTrip.finish(port.files());
        Extensions now = reborn();
        phone.take();
        CompletableFuture<Extensions.Result> f = asked(now);
        notices.deny(TestNotices.first(notices).id());
        f.get(20, TimeUnit.SECONDS);
        assertEquals(List.of(), phone.take());
    }

    @Test void 우분투를_다시_깔면_허용한_뒤에야_한_벌_뜬다() throws Exception {
        kept();
        Runnable back = services.holdAll();   // GuestInstall
        services.ubuntuOff();   // GuestInstall.stopGuest
        port.freshUbuntu(true);
        back.run();
        assertEquals(List.of("TERM service:aa/run"), phone.take());
        CompletableFuture<Extensions.Result> f = asked(new Extensions(port, notices));
        assertEquals(List.of(), phone.take());
        port.engine.put("install", "mkdir -p '" + port.guestRoot() + "/opt/pocketop/ext/aa/1.0.0'; echo '{\"ok\": true, \"result\": {\"id\": \"aa\"}}'");
        AgainTest.allow(notices);
        assertTrue(f.get(20, TimeUnit.SECONDS).done());
        assertEquals(List.of("start startup:aa/once", "start service:aa/run"), phone.take());
    }

    @Test void 제거하면_내려간_채로_남는다() {
        installed("aa", List.of("run base"), List.of());
        services.on();
        phone.take();
        port.engine.put("uninstall", "rm '" + record() + "'; echo '{\"ok\": true, \"result\": {\"id\": \"aa\"}}'");
        assertTrue(new Extensions(port, TestNotices.make()).remove("aa", false, false, false).done());
        phone.pass(60_000);
        assertEquals(List.of("TERM service:aa/run"), phone.take());
    }

    /** 엔진이 넣는 꼴과 앱이 찾는 꼴이 같다 */
    @Test void 표시는_엔진이_넣는_것과_같다() throws Exception {
        String engine = Files.readString(Path.of("../../guest/rootfs/usr/local/lib/pocketop/ext_engine.py"));
        assertTrue(engine.contains(MarkedProcesses.VARIABLE + "=\"%s:%s/%s\" % (\"%s-%s\" % (kind, how) if how else kind, ext_id, name)"));
        assertEquals("tile-monitor:a.b/term", new ExtensionRun("a.b", ExtensionRun.Kind.TILE, "term", ExtensionRun.How.MONITOR).mark());
        assertEquals("a.b", ExtensionRun.ext("tile-monitor:a.b/term"));
        assertEquals("a.b", ExtensionRun.ext("service:a.b/run"));
        for (ExtensionRun.Kind k : ExtensionRun.Kind.values()) assertEquals(k != ExtensionRun.Kind.SETTING, ExtensionRun.opened(new ExtensionRun("a.b", k, "x", ExtensionRun.How.GUEST).mark()), k.name());
        assertFalse(ExtensionRun.opened("service:a.b/run"));
        assertEquals("service:a.b/run", new Services.Key("a.b", Records.Program.Kind.SERVICE, "run").mark());
        for (Records.Program.Kind k : Records.Program.Kind.values()) assertTrue(engine.contains("\"" + k.word + "\":"), k.word);
    }
}
