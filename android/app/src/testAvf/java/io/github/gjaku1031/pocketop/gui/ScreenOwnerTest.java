package io.github.gjaku1031.pocketop.gui;

import static io.github.gjaku1031.pocketop.vm.VmClient.State.DIED;
import static io.github.gjaku1031.pocketop.vm.VmClient.State.OFF;
import static io.github.gjaku1031.pocketop.vm.VmClient.State.STARTING;
import static io.github.gjaku1031.pocketop.vm.VmClient.State.STOPPING;
import static io.github.gjaku1031.pocketop.vm.VmClient.State.UP;
import static io.github.gjaku1031.pocketop.vm.VmClient.Ubuntu.ABSENT;
import static io.github.gjaku1031.pocketop.vm.VmClient.Ubuntu.INSTALLED;
import static io.github.gjaku1031.pocketop.vm.VmClient.Ubuntu.RUNNING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@Timeout(30)
class ScreenOwnerTest {
    private static final OutputRefresh HZ60 = new OutputRefresh(60, 60);
    /** 일어난 차례 */
    private final LinkedBlockingQueue<String> log = new LinkedBlockingQueue<>();
    /** 데스크탑을 맞췄다고 들은 모니터 */
    private final LinkedBlockingQueue<String> monitors = new LinkedBlockingQueue<>();
    private final AtomicLong clock = new AtomicLong(1_000_000);
    private volatile FakeLink link;
    /** 잇기가 던질 것. null 이면 이어진다 */
    private volatile IOException refuse;
    private volatile boolean cannot;
    /** 렌더러가 크기를 바꾸지 못한다 */
    private volatile boolean cannotResize;
    /** 렌더러를 만들다가 드라이버가 프로세스를 죽인다 */
    private volatile boolean crash;
    /** 렌더러가 멈추지 않는다 */
    private volatile boolean stuck;
    /** 있으면 렌더러를 끝내기 시작했다고 알리고 허락을 기다린다 */
    private volatile CountDownLatch closing, closeMay;
    /** 게스트의 systemctl 이 듣는다 */
    private volatile boolean systemctl = true;
    /** 게스트에 데스크탑이 깔렸다. 아니면 켜라는 말이 됐다고만 하고 아무것도 켜지 않는다 */
    private volatile boolean desktop = true;
    /** 게스트의 세션이 떠 있다 */
    private volatile boolean running;
    /** 세션이 정말로 뜬 수 */
    private volatile int launches;
    /** 메인이 재는 것 (모니터의 "오래 걸려요" 안내) */
    private final DesktopLife life = new DesktopLife();
    @TempDir File dir;
    private ScreenOwner<String> owner;
    /** 이음이 끝난 뒤 가상 머신의 말을 기다리는 한도. 시계가 가짜라 0 이 아니면 말이 오거나 시계를 돌릴 때까지 기다린다 */
    private long settle;
    private Thread thread;

    /** 진짜는 프로세스가 끝나 돌아오지 않는다 */
    private static final class Dead extends RuntimeException { }

    private final class FakeLink implements ScreenOwner.Link<String> {
        @Override public void start() throws IOException {
            if (refuse != null) throw refuse;
            log.add("start");
        }
        @Override public void show(String s, ScreenFit fit, float wantedHz) { log.add("show " + s + " x" + fit.scale + " " + wantedHz); }
        @Override public void hide() { log.add("hide"); }
        @Override public void refresh(float hz) { log.add("refresh " + hz); }
        @Override public void resize(int w, int h, float hz) throws IOException {
            log.add("resize " + w + "x" + h + " " + hz);
            if (cannotResize) throw new IOException("no memory");
        }
        @Override public boolean close() {
            if (closing != null) {
                closing.countDown();
                try {
                    closeMay.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
            log.add("close");
            return !stuck;
        }
    }

    private final ScreenOwner.Port<String> port = new ScreenOwner.Port<>() {
        @Override public void startMachine() { log.add("machine"); }
        @Override public void die() {
            log.add("die");
            throw new Dead();
        }
        @Override public ScreenOwner.Link<String> open(int w, int h, float hz) throws IOException {
            log.add("open " + w + "x" + h + " " + hz);
            if (cannot) throw new IOException("no renderer");
            if (crash) throw new Dead();
            return link = new FakeLink();
        }
        @Override public void session(boolean on) throws IOException {
            boolean heard = systemctl;
            if (heard) {
                if (on && desktop && !running) launches++;
                running = on && desktop;
            }
            log.add(on ? "session" : "session off");   // 다 한 뒤에: 이것을 본 시험이 곧바로 게스트를 바꾼다
            if (!heard) throw new IOException("systemctl: not found");
        }
        @Override public void state(int state) {
            if (state == DesktopCodes.DESKTOP_STARTING) life.starting(clock.get());
            log.add(switch (state) {
                case DesktopCodes.DESKTOP_UP -> "UP";
                case DesktopCodes.DESKTOP_STARTING -> "STARTING";
                case DesktopCodes.DESKTOP_GAVE_UP -> "GAVE_UP";
                case DesktopCodes.DESKTOP_UBUNTU_OFF -> "OFF";
                case DesktopCodes.DESKTOP_FAILED -> "FAILED";
                default -> "state " + state;
            });
        }
        @Override public void fit(ScreenFit fit) { }
        @Override public void monitor(int w, int h, int dpi) { monitors.add(w + "x" + h + " " + dpi); }
        @Override public long now() { return clock.get(); }
    };

    @BeforeEach void run() {
        spawn(ends("7/1"));
    }

    @AfterEach void quit() throws InterruptedException {
        owner.quit();
        thread.join();
    }

    private void spawn(LinkEnds ends) {
        owner = new ScreenOwner<>(port, ends, settle);
        thread = new Thread(owner, "owner");
        thread.setUncaughtExceptionHandler((t, e) -> { if (!(e instanceof Dead)) log.add(e.toString()); });
        thread.start();
        owner.ubuntu(INSTALLED);
    }

    /** 드라이버 탓일 수 있다고 들은 것 */
    private final List<GpuDriver.Why> lost = new ArrayList<>();

    private LinkEnds ends(String era) { return new LinkEnds(new File(dir, "link-ends"), era, clock.get(), lost::add); }

    /** 프로세스가 죽고 메인이 새로 띄운다 */
    private void respawn(String era) throws InterruptedException {
        LinkEnds left = ends(era);   // 살아 있으면 아래에서 끝내며 또 적는다: 그 전의 파일을 읽는다
        quit();
        log.clear();
        stuck = false;
        spawn(left);
    }

    /** 프로세스가 죽고 새로 뜬다. 가상 머신은 돌고 있고 메인은 같은 모니터의 새 창을 준다 */
    private void reborn(String surface) throws InterruptedException {
        respawn("7/1");
        owner.machine(UP);
        owner.surface(surface, 1920, 1080, HZ60, 96);
    }

    /** 이어지고 첫 장이 나온다 */
    private void linked(String surface) throws InterruptedException {
        expect("STARTING", "open 1920x1080 60.0", "show " + surface + " x1.0 60.0", "refresh 60.0", "start", "session");
        owner.painted(link);
        expect("UP");
    }

    private void expect(String... events) throws InterruptedException {
        for (String e : events) assertEquals(e, log.poll(5, TimeUnit.SECONDS));
    }

    /** 더 일어난 것이 없다 */
    private void quiet() throws InterruptedException { assertEquals(null, log.poll(100, TimeUnit.MILLISECONDS)); }

    /** 1080p 60Hz 모니터에 데스크탑이 떠 있다 */
    private void upOn(String surface) throws InterruptedException {
        owner.machine(UP);
        owner.surface(surface, 1920, 1080, HZ60, 96);
        expect("STARTING", "open 1920x1080 60.0", "show " + surface + " x1.0 60.0", "refresh 60.0", "start", "session");
        owner.painted(link);
        expect("UP");
    }

    @Test void 창이_오면_가상_머신을_켜고_켜지면_이으며_첫_장이_나오면_떴다고_한다() throws Exception {
        owner.surface("a", 2560, 1440, new OutputRefresh(120, 60), 96);
        quiet();   // 가상 머신의 지금을 아직 모른다
        owner.machine(OFF);
        expect("STARTING", "machine");
        owner.machine(STARTING);
        quiet();
        owner.machine(UP);
        expect("STARTING", "open 2560x1440 120.0", "show a x1.0 120.0", "refresh 60.0", "start", "session");
        assertFalse(owner.up());
        owner.painted(link);
        expect("UP");
        assertTrue(owner.up());
    }

    @Test void 가상_머신이_켜지지_않으면_한_번만_해_보고_그만둔다() throws Exception {
        owner.machine(OFF);
        owner.surface("a", 1920, 1080, HZ60, 96);
        expect("STARTING", "machine");
        owner.machine(OFF);
        expect("FAILED");
        quiet();
        owner.surface("b", 1920, 1080, HZ60, 96);   // 모니터를 다시 꽂았다: 새 기회
        expect("STARTING", "machine");
    }

    @Test void 뽑았다_다시_꽂으면_이음은_그대로고_창만_바꾼다() throws Exception {
        upOn("a");
        owner.clear();
        expect("hide");
        owner.surface("b", 1920, 1080, HZ60, 96);
        expect("show b x1.0 60.0", "refresh 60.0");
        quiet();
        assertTrue(owner.up());
    }

    /** 모니터가 바뀐 뒤의 짬이 지났다 */
    private void settled() {
        clock.addAndGet(ScreenOwner.SETTLE_MS);
        owner.machine(UP);   // 시계가 가짜라 깨운다
    }

    private void heard(String monitor) throws InterruptedException { assertEquals(monitor, monitors.poll(5, TimeUnit.SECONDS)); }

    @Test void 다른_크기의_모니터로_바꾸면_이음은_둔_채_데스크탑을_맞춘다() throws Exception {
        upOn("a");
        settled();
        heard("1920x1080 96");
        owner.clear();
        expect("hide");
        owner.surface("b", 3840, 2160, HZ60, 160);
        expect("show b x2.0 60.0", "refresh 60.0");   // 그때까지는 있던 그림을 맞춰 늘린다
        quiet();
        settled();
        expect("resize 3840x2160 60.0", "show b x1.0 60.0", "refresh 60.0");
        heard("3840x2160 160");
        quiet();
        assertTrue(owner.up());
    }

    @Test void 같은_모니터로_돌아오면_아무것도_바꾸지_않는다() throws Exception {
        upOn("a");
        settled();
        heard("1920x1080 96");
        owner.clear();
        owner.surface("b", 2560, 1600, HZ60, 168);
        owner.clear();
        owner.surface("c", 1920, 1080, new OutputRefresh(59.94f, 59.94f), 96);
        expect("hide", "show b x1.3333334 60.0", "refresh 60.0", "hide", "show c x1.0 59.94", "refresh 59.94");
        settled();
        quiet();
        assertTrue(monitors.isEmpty());
    }

    @Test void 잇달아_바뀌면_마지막_모니터에만_맞춘다() throws Exception {
        upOn("a");
        settled();
        heard("1920x1080 96");
        for (int w : new int[] {1280, 2560, 3840}) {
            clock.addAndGet(ScreenOwner.SETTLE_MS - 1);
            owner.surface("b", w, w * 9 / 16, HZ60, 96);
            assertTrue(log.poll(5, TimeUnit.SECONDS).startsWith("show b"));
            expect("refresh 60.0");
        }
        settled();
        expect("resize 3840x2160 60.0", "show b x1.0 60.0", "refresh 60.0");
        heard("3840x2160 96");
        quiet();
    }

    @Test void 주사율만_다른_모니터에도_맞추고_인치만_다르면_알리기만_한다() throws Exception {
        upOn("a");
        settled();
        heard("1920x1080 96");
        owner.surface("b", 1920, 1080, new OutputRefresh(120, 60), 96);
        expect("show b x1.0 120.0", "refresh 60.0");
        settled();
        expect("resize 1920x1080 120.0", "show b x1.0 120.0", "refresh 60.0");
        heard("1920x1080 96");
        owner.surface("c", 1920, 1080, new OutputRefresh(120, 60), 160);
        expect("show c x1.0 120.0", "refresh 60.0");
        settled();
        heard("1920x1080 160");
        quiet();
    }

    @Test void 맞추지_못하면_그림을_늘린_채_두고_다시_꽂을_때_또_해_본다() throws Exception {
        upOn("a");
        settled();
        heard("1920x1080 96");
        cannotResize = true;
        owner.surface("b", 3840, 2160, HZ60, 96);
        expect("show b x2.0 60.0", "refresh 60.0");
        settled();
        expect("resize 3840x2160 60.0");
        quiet();
        assertTrue(owner.up());
        assertTrue(monitors.isEmpty());
        cannotResize = false;
        owner.surface("c", 3840, 2160, HZ60, 96);
        expect("show c x2.0 60.0", "refresh 60.0");
        settled();
        expect("resize 3840x2160 60.0", "show c x1.0 60.0", "refresh 60.0");
        heard("3840x2160 96");
    }

    @Test void 도는_주사율이_바뀌면_박자만_따른다() throws Exception {
        upOn("a");
        owner.refresh(119.998f);
        expect("refresh 119.998");
        quiet();
    }

    @Test void 렌더러가_멈추면_1초_뒤_다시_잇고_잇달아_멈추면_그만둔다() throws Exception {
        upOn("a");
        FakeLink first = link;
        owner.stopped(first);
        expect("hide", "close", "STARTING");
        quiet();   // 바로 잇지 않는다
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        owner.machine(UP);   // 시계는 가짜라 깨워 준다
        expect("STARTING", "open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "start", "session");
        owner.painted(first);   // 앞의 이음이 늦게 한 말
        quiet();
        owner.painted(link);
        expect("UP");
        owner.stopped(link);
        expect("hide", "close", "GAVE_UP");
        quiet();
    }

    @Test void 모니터가_없는_동안_렌더러가_멈추면_꽂을_때_다시_잇는다() throws Exception {
        upOn("a");
        owner.clear();
        expect("hide");
        owner.stopped(link);
        expect("hide", "close");
        quiet();
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        owner.surface("b", 2560, 1440, HZ60, 96);   // 이때는 새 모니터의 크기로 잇는다
        expect("STARTING", "open 2560x1440 60.0", "show b x1.0 60.0", "refresh 60.0", "start", "session");
    }

    @Test void 게스트가_아직_듣지_않으면_될_때까지_다시_잇는다() throws Exception {
        refuse = new IOException("the guest is not listening");
        owner.machine(UP);
        owner.surface("a", 1920, 1080, HZ60, 96);
        expect("STARTING");
        for (int i = 0; i < 120; i++) {
            expect("open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "hide", "close");
            if (i == 119) refuse = null;
            clock.addAndGet(ScreenOwner.AGAIN_MS);
            owner.machine(UP);
        }
        expect("open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "start", "session");
        assertEquals(120 * ScreenOwner.AGAIN_MS, life.startingMs(clock.get()), "다시 해 보는 동안에도 메인의 시계는 간다: 90초 안내가 나와야 한다");
    }

    @Test void 렌더러가_거절하면_몇_번_만에_그만두고_까닭을_남긴다() throws Exception {
        refuse = new ScreenOwner.Refused("version 3, not 4");
        owner.machine(UP);
        owner.surface("a", 1920, 1080, HZ60, 96);
        expect("STARTING");
        for (int i = 0; i < ScreenOwner.REFUSALS; i++) {
            expect("open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "hide", "close");
            if (i < ScreenOwner.REFUSALS - 1) clock.addAndGet(ScreenOwner.AGAIN_MS);
            owner.machine(UP);
        }
        expect("FAILED");
        assertTrue(owner.describe().contains("version 3, not 4"));
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        owner.machine(UP);   // 같은 상태를 다시 들은 것은 새 기회가 아니다
        quiet();
        refuse = null;
        owner.surface("b", 1920, 1080, HZ60, 96);
        expect("STARTING", "open 1920x1080 60.0", "show b x1.0 60.0", "refresh 60.0", "start", "session");
        assertFalse(owner.describe().contains("version 3, not 4"));
    }

    @Test void 거절당한_이음을_끝내는_사이_온_새_모니터는_새_기회다() throws Exception {
        refuse = new ScreenOwner.Refused("version 3, not 4");
        owner.machine(UP);
        owner.surface("a", 1920, 1080, HZ60, 96);
        expect("STARTING");
        for (int i = 1; i < ScreenOwner.REFUSALS; i++) {
            expect("open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "hide", "close");
            if (i == ScreenOwner.REFUSALS - 1) {
                closeMay = new CountDownLatch(1);
                closing = new CountDownLatch(1);
            }
            clock.addAndGet(ScreenOwner.AGAIN_MS);
            owner.machine(UP);
        }
        assertTrue(closing.await(5, TimeUnit.SECONDS));
        owner.surface("b", 1920, 1080, HZ60, 96);
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        refuse = null;
        closeMay.countDown();
        expect("open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "hide", "close",
                "STARTING", "open 1920x1080 60.0", "show b x1.0 60.0", "refresh 60.0", "start", "session");
    }

    @Test void 이음을_끝내는_동안에도_창을_거두면_손을_뗀_뒤에_돌아온다() throws Exception {
        upOn("a");
        closeMay = new CountDownLatch(1);
        closing = new CountDownLatch(1);
        owner.stopped(link);
        assertTrue(closing.await(5, TimeUnit.SECONDS));
        owner.clear();
        assertEquals("hide", log.poll(), "렌더러가 아직 끝나지 않았는데 창을 쥐고 있다");
        closeMay.countDown();
        expect("close");
        quiet();
    }

    @Test void 렌더러를_쓸_수_없는_폰이면_바로_그만둔다() throws Exception {
        cannot = true;
        owner.machine(UP);
        owner.surface("a", 1920, 1080, HZ60, 96);
        expect("STARTING", "open 1920x1080 60.0", "FAILED");
        quiet();
    }

    @Test void 죽은_가상_머신은_한_번_다시_켠다() throws Exception {
        upOn("a");
        owner.machine(DIED);
        expect("hide", "close", "STARTING", "STARTING", "machine");
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        owner.machine(UP);
        expect("STARTING", "open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "start", "session");
        owner.machine(DIED);
        expect("hide", "close", "GAVE_UP");
        quiet();
    }

    @Test void 렌더러가_먼저_알고_가상_머신이_죽었다는_말이_나중에_와도_한_번_다시_켠다() throws Exception {
        upOn("a");
        owner.stopped(link);
        expect("hide", "close", "STARTING");
        owner.machine(UP);   // 제어 연결이 끊겨도 같은 상태를 다시 알린다
        owner.machine(DIED);
        expect("STARTING", "machine");
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        owner.machine(STARTING);
        owner.machine(UP);
        expect("STARTING", "open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "start", "session");
        owner.stopped(link);
        expect("hide", "close");
        owner.machine(DIED);
        expect("GAVE_UP");
        quiet();
    }

    @Test void 렌더러가_멈춘_적이_있어도_죽은_가상_머신은_다시_켠다() throws Exception {
        upOn("a");
        owner.stopped(link);
        expect("hide", "close", "STARTING");
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        owner.machine(UP);
        expect("STARTING", "open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "start", "session");
        owner.painted(link);
        expect("UP");
        owner.stopped(link);   // 가상 머신이 죽어서 끊겼지만 아직 모른다
        expect("hide", "close", "GAVE_UP");
        owner.machine(DIED);
        expect("STARTING", "machine");
        owner.machine(STARTING);
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        owner.machine(UP);
        expect("STARTING", "open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "start", "session");
        owner.painted(link);
        expect("UP");
        owner.stopped(link);   // 새 게스트에서는 처음부터 센다
        expect("hide", "close", "STARTING");
    }

    @Test void 렌더러를_끝내지_못하면_프로세스를_끝내고_새_프로세스가_이어_센다() throws Exception {
        upOn("a");
        stuck = true;
        owner.stopped(link);
        expect("hide", "close", "STARTING", "die");   // 드라이버가 커널에서 막혀 프로세스가 남아도 메인의 시계는 간다
        reborn("b");
        linked("b");
        stuck = true;
        owner.stopped(link);
        expect("hide", "close", "STARTING", "die");
        reborn("c");
        expect("GAVE_UP");   // 10분에 두 번째다
        quiet();
        owner.surface("d", 1920, 1080, HZ60, 96);   // 모니터를 다시 꽂았다
        expect("STARTING", "open 1920x1080 60.0", "show d x1.0 60.0", "refresh 60.0", "start", "session");
    }

    @Test void 드라이버가_프로세스를_죽여도_센다() throws Exception {
        upOn("a");
        reborn("b");
        expect("STARTING", "open 1920x1080 60.0", "show b x1.0 60.0", "refresh 60.0", "start", "session");
        owner.stopped(link);
        expect("hide", "close", "GAVE_UP");
    }

    @Test void 렌더러를_만들다_프로세스가_죽어도_센다() throws Exception {
        crash = true;
        owner.machine(UP);
        owner.surface("a", 1920, 1080, HZ60, 96);
        expect("STARTING", "open 1920x1080 60.0");
        thread.join(5000);
        reborn("b");
        expect("STARTING", "open 1920x1080 60.0");
        thread.join(5000);
        reborn("c");
        expect("GAVE_UP");
        quiet();
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void 가상_머신이_죽으며_렌더러도_막히면_새_프로세스가_한_번만_다시_켠다(boolean stateFirst) throws Exception {
        upOn("a");
        for (String next : new String[] {"b", "c"}) {
            clock.addAndGet(30_000);
            stuck = true;
            owner.machine(DIED);
            expect("hide", "close", "STARTING", "die");
            respawn("7/1");
            if (stateFirst) owner.machine(DIED);
            owner.surface(next, 1920, 1080, HZ60, 96);
            owner.machine(DIED);
            if (next.equals("c")) break;
            expect("STARTING", "machine");
            owner.machine(STARTING);
            owner.machine(UP);
            linked(next);
        }
        expect("GAVE_UP");
        quiet();
        owner.surface("d", 1920, 1080, HZ60, 96);   // 모니터를 다시 꽂았다
        expect("STARTING", "machine");
    }

    @Test void 가상_머신과_함께_프로세스가_바로_죽어도_끝없이_켜지_않는다() throws Exception {
        upOn("a");
        respawn("7/1");   // 죽었다는 말을 듣기 전에 죽었다
        owner.surface("b", 1920, 1080, HZ60, 96);
        owner.machine(DIED);
        expect("STARTING", "machine");
        owner.machine(UP);
        linked("b");
        respawn("7/1");
        owner.surface("c", 1920, 1080, HZ60, 96);
        owner.machine(DIED);
        expect("GAVE_UP");
        quiet();
    }

    @Test void 앱을_새로_깔아서_죽은_것은_세지_않는다() throws Exception {
        upOn("a");
        for (int i = 2; i < 6; i++) {
            clock.addAndGet(60_000);
            respawn("7/" + i);
            owner.machine(OFF);
            owner.surface("a", 1920, 1080, HZ60, 96);
            expect("STARTING", "machine");
            owner.machine(UP);
            linked("a");
        }
    }

    @Test void 일부러_껐다_켠_게스트에서는_렌더러를_처음부터_센다() throws Exception {
        upOn("a");
        owner.stopped(link);
        expect("hide", "close", "STARTING");
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        owner.machine(UP);
        linked("a");
        owner.stopped(link);
        expect("hide", "close", "GAVE_UP");
        owner.machine(STOPPING);
        owner.machine(OFF);
        expect("OFF");
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        owner.machine(STARTING);
        expect("STARTING");
        owner.machine(UP);
        linked("a");
        owner.stopped(link);
        expect("hide", "close", "STARTING");
    }

    @Test void 끄다가_못_멈춘_것과_모니터가_없을_때_죽은_것은_세지_않는다() throws Exception {
        upOn("a");
        stuck = true;
        owner.wanted(false);
        expect("session off", "hide", "close", "die");
        assertFalse(ends("7/1").takeDied());
        reborn("b");
        expect("STARTING", "open 1920x1080 60.0", "show b x1.0 60.0", "refresh 60.0", "start", "session");
        owner.clear();
        assertFalse(ends("7/1").takeDied());
    }

    @Test void 끝난_때는_부팅마다_새로_세고_틀린_파일은_버린다() throws Exception {
        File f = new File(dir, "other");
        new LinkEnds(f, "7/1", 0, lost::add).shown(true);
        assertTrue(new LinkEnds(f, "7/1", 1000, lost::add).takeDied());
        new LinkEnds(f, "7/1", 0, lost::add).shown(true);
        assertFalse(new LinkEnds(f, "8/1", 1000, lost::add).takeDied());
        Files.write(f.toPath(), "7/1 ".getBytes());
        LinkEnds e = new LinkEnds(f, "7/1", 1000, lost::add);
        assertFalse(e.takeDied() || e.linksTooMany() || e.machinesTooMany());
        assertTrue(e.linkEnded(1000));
        assertTrue(e.machineDied(1500));
        assertFalse(new LinkEnds(f, "7/1", 1000, lost::add).linkEnded(2000));
        assertTrue(new LinkEnds(f, "7/1", 2000, lost::add).linksTooMany());
        assertFalse(new LinkEnds(f, "7/1", 2000, lost::add).machinesTooMany());
        assertTrue(new LinkEnds(f, "7/1", 1000, lost::add).linkEnded(2000 + DesktopRestarts.WINDOW_MS + 1));
    }

    @Test void 드라이버_탓일_수_있는_끝만_알린다() {
        File f = new File(dir, "lost");
        new LinkEnds(f, "7/1", 0, lost::add).shown(true);
        new LinkEnds(f, "7/2", 1000, lost::add).shown(true);   // 앱을 새로 깔아 죽었다
        assertEquals(List.of(), lost);
        new LinkEnds(f, "8/2", 1000, lost::add).shown(true);
        assertEquals(List.of(GpuDriver.Why.PHONE_RESTARTED), lost);
        LinkEnds e = new LinkEnds(f, "8/2", 2000, lost::add);
        e.machineDied(2500);
        e.shown(false);
        assertEquals(List.of(GpuDriver.Why.PHONE_RESTARTED, GpuDriver.Why.ENDED), lost);
        new LinkEnds(f, "9/2", 0, lost::add).linkEnded(10);
        assertEquals(3, lost.size());
    }

    @Test void 잇는_사이에_죽은_가상_머신도_한_번만_다시_켠다() throws Exception {
        refuse = new IOException("the guest is not listening");
        owner.machine(UP);
        owner.surface("a", 1920, 1080, HZ60, 96);
        expect("STARTING", "open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "hide", "close");
        owner.machine(DIED);
        expect("STARTING", "machine");
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        owner.machine(UP);
        expect("STARTING", "open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "hide", "close");
        owner.machine(DIED);
        expect("GAVE_UP");
        quiet();
    }

    @Test void 끄는_중을_거쳐_죽은_것은_일부러_끈_것이다() throws Exception {
        upOn("a");
        owner.stopped(link);
        expect("hide", "close", "STARTING");
        owner.machine(STOPPING);   // 폰의 메모리가 모자라 서비스가 껐다
        owner.machine(DIED);
        expect("OFF");
        quiet();
    }

    @Test void 일부러_끈_가상_머신은_다시_켜지_않고_밖에서_켜면_다시_잇는다() throws Exception {
        upOn("a");
        owner.machine(STOPPING);
        quiet();   // 꺼지는 동안에도 우분투의 프로그램들은 화면을 쓴다
        owner.machine(OFF);
        expect("hide", "close", "OFF");
        quiet();
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        owner.machine(STARTING);
        expect("STARTING");
        owner.machine(UP);
        expect("STARTING", "open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "start", "session");
    }

    @Test void 우분투_안에서_끄면_그만둔_것이_아니라_꺼졌다고_한다() throws Exception {
        upOn("a");
        owner.machine(OFF);   // 끄는 중을 거치지 않는다: 앱은 다 꺼진 뒤에야 안다
        expect("hide", "close", "OFF");
        quiet();
    }

    @Test void 렌더러가_먼저_끊기고_꺼졌다는_말이_나중에_와도_꺼졌다고_한다() throws Exception {
        upOn("a");
        owner.stopped(link);
        expect("hide", "close", "STARTING");
        owner.machine(OFF);
        expect("OFF");
        quiet();
    }

    @Test void 렌더러를_그만둔_뒤에_꺼져도_꺼졌다고_한다() throws Exception {
        upOn("a");
        owner.stopped(link);
        expect("hide", "close", "STARTING");
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        owner.machine(UP);
        linked("a");
        owner.stopped(link);
        expect("hide", "close", "GAVE_UP");
        owner.machine(OFF);
        expect("OFF");
        quiet();
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void 렌더러가_먼저_끊겨도_꺼졌다는_말이_곧_오면_다시_시작_중이라고_하지_않는다(boolean second) throws Exception {
        quit();
        settle = 500;
        spawn(ends("7/1"));
        upOn("a");
        if (second) {   // 앞서 한 번 멈춘 렌더러가 있으면 이번 것까지 세어 그만둘 차례다
            owner.stopped(link);
            expect("hide", "close");
            quiet();   // 아직 정하지 않는다
            clock.addAndGet(ScreenOwner.AGAIN_MS);
            owner.machine(UP);
            expect("STARTING");
            linked("a");
        }
        owner.stopped(link);
        expect("hide", "close");
        owner.machine(OFF);
        expect("OFF");
        quiet();
    }

    @Test void 켜다가_죽은_가상_머신은_되풀이해_죽었다고_하지_않는다() throws Exception {
        owner.machine(OFF);
        owner.surface("a", 1920, 1080, HZ60, 96);
        expect("STARTING", "machine");
        owner.machine(DIED);
        expect("FAILED");
        quiet();
    }

    @Test void 우분투를_다시_시작하면_다시_켜지는_중이라고_하고_렌더러를_처음부터_센다() throws Exception {
        upOn("a");
        for (int i = 0; i < 3; i++) {
            owner.stopped(link);
            expect("hide", "close", "STARTING");
            owner.machine(STARTING);
            quiet();
            clock.addAndGet(ScreenOwner.AGAIN_MS);
            owner.machine(UP);
            linked("a");
        }
    }

    @Test void 데스크탑을_끄면_세션을_먼저_내리고_한_번만_내린다() throws Exception {
        upOn("a");
        owner.wanted(false);
        expect("session off", "hide", "close");
        assertFalse(owner.up());
        quiet();
        owner.quit();   // 끄기는 이어서 이것도 보낸다 (GuiClient.quit)
        thread.join(5000);
        quiet();
    }

    @Test void 데스크탑을_껐다_켜면_새로_잇는다() throws Exception {
        upOn("a");
        owner.wanted(false);
        expect("session off", "hide", "close");
        owner.surface("a", 1920, 1080, HZ60, 96);
        quiet();
        owner.wanted(true);
        expect("STARTING", "open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "start", "session");
    }

    @Test void 꺼_둔_데스크탑과_끝내는_데스크탑은_가상_머신이_죽어도_다시_켜지_않는다() throws Exception {
        upOn("a");
        owner.wanted(false);
        expect("session off", "hide", "close");
        owner.machine(DIED);
        quiet();
        owner.quit();   // Pocketop 종료: 곧이어 가상 머신도 꺼진다
        owner.machine(STOPPING);
        owner.machine(DIED);
        thread.join(5000);
        assertFalse(thread.isAlive());
        quiet();
    }

    @Test void 끝낼_때는_세션을_내리고_이음을_끝낸다() throws Exception {
        upOn("a");
        owner.quit();
        expect("session off", "hide", "close");
        thread.join(5000);
        assertFalse(thread.isAlive());
    }

    @Test void 우분투가_꺼지는_중에_끝내면_다_꺼진_뒤에_이음을_끝낸다() throws Exception {
        upOn("a");
        owner.machine(STOPPING);   // 앱의 종료가 우분투를 끈다. 세션은 그쪽이 내린다
        owner.quit();
        quiet();
        assertTrue(thread.isAlive());
        owner.machine(OFF);
        expect("hide", "close");
        thread.join(5000);
        assertFalse(thread.isAlive());
        quiet();
    }

    @Test void 꺼지는_중에_렌더러가_멈췄으면_기다리지_않는다() throws Exception {
        upOn("a");
        owner.machine(STOPPING);
        owner.wanted(false);
        quiet();
        owner.stopped(link);
        expect("hide", "close");
        quiet();
    }

    // ================= 세션을 켜는 때 =================
    /** 1080p 모니터를 꽂아 이어졌다. 세션은 아직이다 */
    private void plugged() throws InterruptedException {
        owner.surface("a", 1920, 1080, HZ60, 96);
        expect("STARTING", "open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "start");
    }

    /** 켜라고 해 봤다가 안 돼 쉬고 있다. 그 전에 시계를 돌리면 쉬는 때가 돌린 시계부터 잡힌다 */
    private void refused() throws InterruptedException {
        expect("session");
        while (thread.getState() != Thread.State.TIMED_WAITING) Thread.sleep(1);
    }

    /** 우분투로 넘어가고, 데스크탑이 깔리고, 다 깔렸다고 우분투와 메인이 저마다 말한다 */
    private void finishInstall() throws InterruptedException {
        owner.ubuntu(RUNNING);
        expect("session");
        assertEquals(0, launches, "데스크탑이 아직 깔리지 않았다");
        desktop = true;
        owner.ubuntu(INSTALLED);
        expect("session");
        owner.installed();
        expect("session");
        assertEquals(1, launches);
        owner.painted(link);
        expect("UP");
        quiet();
    }

    @Test void 모니터를_꽂은_채_처음_깔면_다_깔린_뒤_한_번_켜진다() throws Exception {
        desktop = systemctl = false;
        owner.ubuntu(ABSENT);
        owner.machine(OFF);
        owner.surface("a", 1920, 1080, HZ60, 96);
        expect("STARTING", "machine");
        owner.machine(OFF);   // 깔린 것이 없어 켜지지 않는다
        expect("FAILED");
        owner.machine(STARTING);   // 설치가 켰다
        expect("STARTING");
        owner.machine(UP);
        expect("STARTING", "open 1920x1080 60.0", "show a x1.0 60.0", "refresh 60.0", "start");
        quiet();   // initrd 에는 켜라고 하지 않는다
        systemctl = true;
        finishInstall();
    }

    @Test void 까는_동안_꽂아도_다_깔린_뒤_한_번_켜진다() throws Exception {
        desktop = false;
        owner.ubuntu(ABSENT);
        owner.machine(STARTING);
        owner.machine(UP);
        quiet();
        plugged();
        quiet();
        finishInstall();
    }

    @Test void 우분투로_넘어간_뒤에_꽂아도_다_깔린_뒤_한_번_켜진다() throws Exception {
        desktop = false;
        owner.ubuntu(ABSENT);
        owner.machine(UP);
        owner.ubuntu(RUNNING);
        plugged();
        expect("session");
        desktop = true;
        owner.ubuntu(INSTALLED);
        expect("session");
        assertEquals(1, launches);
        quiet();
    }

    @Test void 다_깔린_뒤에_꽂으면_한_번_켜진다() throws Exception {
        owner.machine(UP);
        plugged();
        expect("session");
        owner.ubuntu(INSTALLED);   // 같은 말이 되풀이해 온다
        quiet();
        assertEquals(1, launches);
    }

    @Test void 디스크를_오래_살피는_부팅에서는_우분투가_답할_때_한_번_켜진다() throws Exception {
        systemctl = false;
        owner.ubuntu(ABSENT);
        owner.machine(STARTING);
        owner.machine(UP);
        plugged();
        quiet();
        systemctl = true;
        owner.ubuntu(RUNNING);
        expect("session");
        owner.painted(link);
        expect("UP");
        owner.ubuntu(INSTALLED);   // 우분투는 켤 때마다 다 깔렸다고 한 번 말한다
        expect("session");
        quiet();
        assertEquals(1, launches);
    }

    @Test void 뜨지_못한_데스크탑은_다시_꽂거나_껐다_켜면_다시_켜진다() throws Exception {
        owner.machine(UP);
        plugged();
        expect("session");
        running = false;   // 첫 장을 내기 전에 죽었다
        owner.clear();
        expect("hide");
        quiet();
        owner.surface("b", 1920, 1080, HZ60, 96);
        expect("show b x1.0 60.0", "refresh 60.0", "session");
        assertEquals(2, launches);
        running = false;
        owner.wanted(false);
        expect("session off", "hide", "close");
        owner.wanted(true);
        expect("STARTING", "open 1920x1080 60.0", "show b x1.0 60.0", "refresh 60.0", "start", "session");
        assertEquals(3, launches);
        quiet();
    }

    @Test void 떠_있는_데스크탑은_다시_꽂아도_세션을_건드리지_않는다() throws Exception {
        upOn("a");
        owner.clear();
        expect("hide");
        owner.surface("b", 1920, 1080, HZ60, 96);
        expect("show b x1.0 60.0", "refresh 60.0");
        quiet();
    }

    @Test void 켜라는_말이_안_되면_될_때까지_다시_하고_까닭을_쥔다() throws Exception {
        systemctl = false;
        owner.machine(UP);
        plugged();
        refused();
        quiet();   // 바로 되풀이하지 않는다
        assertTrue(owner.describe().contains("systemctl: not found"), owner.describe());
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        refused();
        assertEquals(0, launches);
        systemctl = true;
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        expect("session");
        quiet();
        assertEquals(1, launches);
        assertFalse(owner.describe().contains("systemctl"), owner.describe());
        clock.addAndGet(ScreenOwner.AGAIN_MS);
        quiet();
    }

    @Test void 켜지_못하는_동안_메인의_시계는_처음으로_돌아가지_않는다() throws Exception {
        systemctl = false;
        owner.machine(UP);
        plugged();
        for (int i = 0; i < 2; i++) {
            refused();
            clock.addAndGet(50_000);
        }
        assertTrue(life.startingMs(clock.get()) > io.github.gjaku1031.pocketop.monitorapp.MonitorNotice.STARTING_LIMIT_MS, "모니터가 시작되지 않는다고 말한다");
    }

    @Test void 뽑혀_있는_동안_다_깔리면_꽂을_때_켜진다() throws Exception {
        owner.ubuntu(ABSENT);
        owner.machine(UP);
        plugged();
        owner.clear();
        expect("hide");
        owner.ubuntu(INSTALLED);
        quiet();
        owner.surface("a", 1920, 1080, HZ60, 96);
        expect("show a x1.0 60.0", "refresh 60.0", "session");
        assertEquals(1, launches);
    }

    @Test void 끈_데스크탑은_다_깔려도_켜지_않는다() throws Exception {
        owner.ubuntu(ABSENT);
        owner.machine(UP);
        plugged();
        owner.wanted(false);
        expect("hide", "close");   // initrd 에는 내리라고도 하지 않는다
        owner.ubuntu(INSTALLED);
        quiet();
        assertEquals(0, launches);
    }
}
