package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup.Job;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.InstallStep;
import io.github.gjaku1031.pocketop.vm.VmDisks;
import io.github.gjaku1031.pocketop.vm.VmDisks.Fresh;
import io.github.gjaku1031.pocketop.vm.VmDisks.Setup;
import io.github.gjaku1031.pocketop.vm.VmFacts;
import io.github.gjaku1031.pocketop.vm.VmInstall;
import io.github.gjaku1031.pocketop.vm.VmPort;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** avf 판의 설치: 무엇을 어느 차례로 하고, 끊기거나 안 됐을 때 무엇이 남는지. 가상 머신은 가짜다 */
class AvfSetupTest {
    private static final long MB = 1L << 20;
    private static final InstallStep DOWNLOADING = new InstallStep("desktop", 6, 7, -1, 10 * MB, 40 * MB, 0, "");

    @TempDir File dir;
    private final List<String> did = new ArrayList<>();
    private final List<Runnable> waiting = new ArrayList<>();
    private final GuestWork work = new GuestWork();
    private boolean metered, granted = true, paired = true, alone;
    private String unable;
    private long free = 10_000 * MB, used;
    private VmDisks disks;
    private AvfSetup setup;
    /** 켜는 쪽이 하는 일: 켠 뒤에는 디스크가 만들어져 있다 */
    private Doing inside = w -> { };

    private interface Doing {
        void run(VmInstall.Watch w) throws IOException;
    }

    private final class Phone implements AvfSetup.Phone {
        @Override public void keepAlive() { did.add("붙잡기"); }
        @Override public void main(Runnable r) { r.run(); }
        @Override public boolean metered() { return metered; }
        @Override public long free() { return free; }
        @Override public long used(File f) { return used; }
        @Override public VmFacts.Size size() { return new VmFacts.Size(700 * MB, 3000 * MB); }
        @Override public String unable() { return unable; }
        @Override public boolean alone() { return alone; }
    }

    private final class Vm implements VmPort {
        @Override public String status() { throw new AssertionError(); }
        @Override public String start(int memMb, Consumer<String> progress) { throw new AssertionError(); }
        @Override public String stop(boolean force, Consumer<String> progress) { throw new AssertionError(); }
        @Override public Closeable hold() { throw new AssertionError(); }
        @Override public List<String> log(boolean previous, int lines) { throw new AssertionError(); }
        @Override public String powerOff() { did.add("끄기"); return "OFF"; }

        @Override public void install(VmInstall.Watch w) throws IOException {
            Setup s = disks.setup();
            did.add("깔기 " + s.fresh());
            inside.run(w);
        }
    }

    private final class Grants implements AvfSetup.Grants {
        @Override public boolean missing() { return !granted; }
        @Override public boolean reachable() { return paired; }
        @Override public void get() throws IOException {
            did.add("권한");
            if (!paired) throw new ShownFailure("짝짓기 없음");
            granted = true;
        }
    }

    @BeforeEach void make() {
        disks = new VmDisks(dir);
        setup = new AvfSetup(new Phone(), disks, new Vm(), new Grants(), work, waiting::add);
        setup.setGuestUsers(new UbuntuSetup.GuestUsers() {
            @Override public void stop() { did.add("화면 멈춤"); }
            @Override public void resume() { did.add("화면 다시"); }
            @Override public void installed() { did.add("깔림"); }
        });
    }

    private void go() { while (!waiting.isEmpty()) waiting.remove(0).run(); }

    /** 쓰던 우분투 */
    private void have() throws IOException {
        Files.write(disks.system().toPath(), new byte[] {1});
        Files.write(disks.home().toPath(), new byte[] {2});
    }

    /** 켜는 쪽이 디스크를 만들었다 */
    private void made() throws IOException {
        Setup s = disks.setup();
        have();
        disks.write(new Setup(Fresh.MISSING, s.metered(), s.tries(), s.paused(), false));
    }

    private GuestState state() { return AvfGuest.state(disks); }

    @Test void 처음_깔면_권한을_받고_켜고_다_되면_표시를_지운다() {
        granted = false;
        inside = w -> {
            assertTrue(state().stage1Interrupted(), "까는 동안은 깔린 것이 아니다");
            made();
            w.said(DOWNLOADING);
            assertEquals("6/7 · 데스크톱 받는 중 · 10 MB / 40 MB · 25%", setup.progress());
        };
        GuestRun run = setup.begin(Job.BASE, true);
        assertTrue(run.running() && setup.running());
        go();
        assertEquals(List.of("붙잡기", "권한", "화면 멈춤", "끄기", "깔기 SYSTEM", "화면 다시", "깔림"), did);
        assertNull(run.failure());
        assertTrue(setup.finishedOk() && !setup.running() && state().desktopUsable());
        assertNull(work.now());
        assertNull(disks.setup());
    }

    @Test void 자리가_모자라면_얼마가_더_필요한지_말하고_아무것도_바꾸지_않는다() throws Exception {
        have();
        free = 4000 * MB;
        setup.begin(Job.BASE, true);
        go();
        assertEquals("저장 공간이 부족합니다. 24MB 더 필요", setup.error());
        assertEquals(List.of("붙잡기"), did);
        assertTrue(disks.installed(), "쓰던 우분투는 그대로다");
        used = 3000 * MB;
        assertEquals(1024 * MB, setup.baseFree(), "이미 차지한 만큼은 빼고 센다");
    }

    @Test void 디스크를_바꾸기_전에_안_되면_쓰던_우분투로_돌아간다() throws Exception {
        have();
        inside = w -> { throw new ShownFailure("메모리가 모자람"); };
        setup.begin(Job.BASE, false);
        go();
        assertEquals("메모리가 모자람", setup.error());
        assertEquals("메모리가 모자람", work.failed().why());
        assertTrue(disks.installed());
        assertFalse(did.contains("깔림"));
    }

    @Test void 까는_도중에_안_되면_남은_것부터_다시_하고_홈을_지우지_않는다() {
        inside = w -> {
            made();
            throw new ShownFailure("네트워크");
        };
        setup.begin(Job.BASE, false);
        go();
        assertTrue(state().stage1Interrupted());
        assertNull(setup.resume(), "안 된 것을 앱이 스스로 되풀이하지 않는다");
        assertTrue(waiting.isEmpty());

        did.clear();
        inside = w -> { };
        assertTrue(setup.start(Job.REFRESH, false));
        go();
        assertEquals(List.of("붙잡기", "깔기 MISSING", "깔림"), did);
    }

    @Test void 멈추면_나중에_이어진다() {
        inside = w -> {
            made();
            assertNull(w.stop(DOWNLOADING));
            assertTrue(setup.cancelReplace());
            assertFalse(setup.replaceStoppable());
            throw w.stop(DOWNLOADING);
        };
        GuestRun run = setup.begin(Job.BASE, true);
        go();
        assertEquals("멈춤", run.failure().get());
        assertNull(setup.error(), "사람이 멈춘 것을 실패라고 하지 않는다");
        assertNull(work.failed());
        assertTrue(disks.setup().paused());
        assertFalse(setup.cancelReplace());
    }

    @Test void 허락하지_않은_모바일_데이터로_바뀌면_받는_걸음에서만_멈춘다() {
        inside = w -> {
            made();
            metered = true;
            assertNull(w.stop(new InstallStep("desktop-setup", 7, 7, 3, 0, 0, 0, "")));
            assertNotNull(w.stop(DOWNLOADING));
            metered = false;
        };
        setup.begin(Job.BASE, true);
        go();
        assertTrue(setup.finishedOk());

        metered = true;   // 켜 둔 채로 시작했으면 화면이 이미 물은 것이다
        inside = w -> assertNull(w.stop(DOWNLOADING));
        setup.begin(Job.BASE, true);
        go();
        assertTrue(setup.finishedOk());
    }

    @Test void 앱이_죽었다_뜨면_세_번까지_스스로_잇는다() throws Exception {
        have();
        disks.write(new Setup(Fresh.MISSING, false, 3, false, false));
        assertNotNull(setup.resume(), "세 번 이었으면 사람을 기다린다");
        assertTrue(disks.setup().paused() && waiting.isEmpty());

        disks.write(new Setup(Fresh.MISSING, false, 2, false, false));
        inside = w -> assertEquals(3, disks.setup().tries());
        assertNull(setup.resume());
        assertTrue(setup.running());
        go();
        assertTrue(setup.finishedOk());
    }

    @Test void 와이파이에서_시작한_것을_모바일_데이터에서_스스로_잇지_않는다() throws Exception {
        have();
        disks.write(new Setup(Fresh.MISSING, false, 0, false, false));
        metered = true;
        assertTrue(setup.resume().contains("모바일 데이터"));
        assertTrue(waiting.isEmpty());
        disks.write(new Setup(Fresh.MISSING, true, 0, false, false));
        assertNull(setup.resume());
        assertEquals(1, waiting.size());
    }

    @Test void 디스크를_바꾸기_전에_앱이_죽었으면_쓰던_우분투를_그대로_쓴다() throws Exception {
        have();
        disks.write(new Setup(Fresh.ALL, false, 0, false, true));
        assertTrue(setup.replaces());
        assertTrue(setup.resume().contains("삭제된 것 없음"));
        assertTrue(disks.installed());
    }

    @Test void 깔린_것을_마저_깔라고_하거나_없는_일을_시키면_까닭을_준다() throws Exception {
        have();
        assertEquals("우분투가 이미 설치되어 있음", setup.begin(Job.DESKTOP, false).refused().get());
        assertNotNull(setup.begin(Job.DESKTOP_REMOVE, false).refused());
        assertFalse(setup.start(Job.REFRESH, false));
        assertTrue(waiting.isEmpty());
        assertEquals("Ubuntu: installed", Texts.inTerminal(() -> setup.debug("status")));
    }

    @Test void 한_번에_하나만_돈다() {
        assertTrue(setup.start(Job.BASE, true));
        assertNull(setup.begin(Job.BASE, true));
    }

    @Test void 짝짓지_않았으면_무선_디버깅부터이고_안_되는_폰이면_그렇게_말한다() {
        assertNull(setup.before());
        granted = paired = false;
        assertTrue(setup.before().wireless());
        paired = true;
        assertNull(setup.before(), "짝지었으면 설치가 스스로 받는다");
        unable = "안 됨";
        assertEquals("안 됨", setup.before().text());
        assertFalse(setup.before().wireless());
        assertNull(setup.caution());
        alone = true;
        assertNotNull(setup.caution());
    }

    @Test void 깔린_뒤_권한이_없어지면_앱이_뜰_때_다시_받는다() throws Exception {
        granted = false;
        setup.checksAfterStart();
        assertTrue(did.isEmpty(), "우분투가 없으면 설치가 받는다");
        have();
        setup.checksAfterStart();
        assertEquals(List.of("권한"), did);
    }

    @Test void 상태가_바뀔_때만_다시_읽게_한다() {
        int[] read = {0};
        setup.addListener(setup.onGuestChanged(() -> read[0]++));
        inside = w -> {
            made();
            for (int i = 0; i < 5; i++) w.said(DOWNLOADING);
        };
        setup.begin(Job.BASE, true);
        go();
        assertTrue(read[0] >= 1 && read[0] <= 3, "진행마다 디스크를 읽지 않는다: " + read[0]);
    }
}
