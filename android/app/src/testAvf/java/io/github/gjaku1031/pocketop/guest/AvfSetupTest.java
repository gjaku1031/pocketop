package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup.Job;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup.Loss;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup.Plan;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.InstallStep;
import io.github.gjaku1031.pocketop.vm.Net;
import io.github.gjaku1031.pocketop.vm.DisksForTest;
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
    private boolean granted = true, paired = true, alone;
    private Net net = Net.FREE;
    private IOException stuck;
    /** 끄는 동안 */
    private Runnable whileOff = () -> { };
    /** 설치에 건네진 허락 */
    private Fresh permitted;
    private String unable, noChip, video;
    private boolean videoOn;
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
        @Override public Net net() { return net; }
        @Override public void clearNotice() { }
        @Override public long free() { return free; }
        @Override public long used(File f) { return used; }
        @Override public VmFacts.Size size() { return new VmFacts.Size(700 * MB, 3000 * MB); }
        @Override public String unable() { return unable; }
        @Override public boolean alone() { return alone; }
        @Override public String videoUnable() { return noChip; }
        @Override public boolean videoWanted() { return videoOn; }
        @Override public String video() { return video; }
    }

    private final class Vm implements VmPort {
        @Override public String status() { throw new AssertionError(); }
        @Override public String start(int memMb, Consumer<String> progress) { throw new AssertionError(); }
        @Override public String stop(boolean force, Consumer<String> progress) { throw new AssertionError(); }
        @Override public Closeable hold() { throw new AssertionError(); }
        @Override public String swap(String choice) { throw new AssertionError(); }
        @Override public List<String> log(boolean previous, int lines) { throw new AssertionError(); }
        @Override public String powerOff() throws IOException {
            did.add("끄기");
            whileOff.run();
            if (stuck != null) throw stuck;
            return "OFF";
        }

        @Override public void install(Fresh fresh, VmInstall.Watch w) throws IOException {
            assertNotNull(disks.setup());
            permitted = fresh;
            did.add("깔기 " + fresh);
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
        disks = DisksForTest.small(dir);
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
        disks.write(new Setup(s.metered(), s.tries(), s.paused(), false, false));
    }

    private GuestState state() { return AvfGuest.state(disks); }

    @Test void 영상_해독의_지금은_안_되는_까닭_꺼짐_데스크탑_없음_준비됨_쓰는_중의_차례로_답한다() throws IOException {
        noChip = "해독기 없음";
        assertTrue(setup.videoDecode().contains("해독기 없음"), setup.videoDecode());
        noChip = null;
        assertEquals("영상 하드웨어 해독 꺼짐", setup.videoDecode());
        videoOn = true;
        assertEquals("영상 하드웨어 해독 켜짐: 데스크톱 설치 대기 중", setup.videoDecode());
        have();
        String ready = setup.videoDecode();
        assertTrue(ready.contains("다시 열 때부터"), ready);
        video = "쓰는 중";
        assertEquals("쓰는 중", setup.videoDecode());
    }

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
            net = Net.METERED;
            assertNull(w.stop(new InstallStep("desktop-setup", 7, 7, 3, 0, 0, 0, "")));
            assertNotNull(w.stop(DOWNLOADING));
            net = Net.FREE;
        };
        setup.begin(Job.BASE, true);
        go();
        assertTrue(setup.finishedOk());

        net = Net.METERED;   // 켜 둔 채로 시작했으면 화면이 이미 물은 것이다
        inside = w -> assertNull(w.stop(DOWNLOADING));
        setup.begin(Job.BASE, true);
        go();
        assertTrue(setup.finishedOk());
    }

    @Test void 앱이_죽었다_뜨면_세_번까지_스스로_잇는다() throws Exception {
        have();
        disks.write(new Setup(false, 3, false, false, false));
        assertNotNull(setup.resume(), "세 번 이었으면 사람을 기다린다");
        assertTrue(disks.setup().paused() && waiting.isEmpty());

        disks.write(new Setup(false, 2, false, false, false));
        inside = w -> assertEquals(3, disks.setup().tries());
        assertNull(setup.resume());
        assertTrue(setup.running());
        go();
        assertTrue(setup.finishedOk());
    }

    @Test void 와이파이에서_시작한_것을_모바일_데이터에서_스스로_잇지_않는다() throws Exception {
        have();
        disks.write(new Setup(false, 0, false, false, false));
        net = Net.METERED;
        assertTrue(setup.resume().contains("모바일 데이터"));
        assertTrue(waiting.isEmpty());
        disks.write(new Setup(true, 0, false, false, false));
        assertNull(setup.resume());
        assertEquals(1, waiting.size());
    }

    @Test void 디스크를_바꾸기_전에_앱이_죽었으면_쓰던_우분투를_그대로_쓴다() throws Exception {
        have();
        disks.write(new Setup(false, 0, false, true, true));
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
        assertEquals("안 됨", setup.begin(Job.BASE, true).refused().get());
        assertTrue(waiting.isEmpty() && did.isEmpty(), "명령으로 시켜도 권한조차 받지 않는다");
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

    // ================= 리뷰 (#436) =================

    /** 앱이나 폰이 그 자리에서 죽었다 */
    private static final class Killed extends Error { }

    @Test void 디스크를_바꾸다_죽으면_어디서_죽었든_덜_깔린_것이다() throws Exception {
        for (Fresh f : List.of(Fresh.SYSTEM, Fresh.ALL)) for (int at = 0; at < 3; at++) {
            have();
            disks.write(new Setup(false, 0, false, true, true));
            assertThrows(Killed.class, renewUntil(f, at));
            byte[] system = Files.readAllBytes(disks.system().toPath());
            String said = setup.resume();
            if (system.length != 1) assertFalse(disks.installed(), "빈 디스크를 다 깔린 우분투로 본다: " + f + " " + at);
            if (said != null) assertFalse(said.contains("삭제된 것 없음"), f + " " + at);
            waiting.clear();
            work.free();
            make();
        }
    }

    private org.junit.jupiter.api.function.Executable renewUntil(Fresh f, int at) {
        int[] left = {at};
        return () -> DisksForTest.renew(disks, f, () -> { if (left[0]-- == 0) throw new Killed(); });
    }

    @Test void 홈에_파일이_있으면_덜_깔렸어도_홈까지_지운다고_말한다() throws Exception {
        have();
        disks.write(new Setup(false, 0, true, false, false));   // 홈은 두고 다시 깔다 멈췄다
        Plan says = setup.plan(Job.BASE, false);
        inside = w -> assertEquals(Fresh.ALL, permitted);
        setup.begin(Job.BASE, false, says);
        go();
        assertNull(setup.error());
        assertEquals(Loss.HOME, says.loss());
        assertEquals(Loss.SYSTEM, setup.plan(Job.BASE, true).loss());
    }

    @Test void 허락한_것과_지금_일어날_일이_다르면_시작하지_않는다() throws Exception {
        Plan nothing = setup.plan(Job.BASE, false);
        assertFalse(nothing.asks());
        have();
        assertNotNull(setup.begin(Job.BASE, false, nothing).refused(), "그 사이 홈이 생겼다");
        Plan free = setup.plan(Job.BASE, true);
        net = Net.METERED;
        assertNotNull(setup.begin(Job.BASE, true, free).refused(), "그 사이 모바일 데이터가 됐다");
        assertTrue(waiting.isEmpty() && did.isEmpty());
        assertNull(setup.begin(Job.BASE, true, setup.plan(Job.BASE, true)).refused());
    }

    @Test void 홈까지_지우려다_끊긴_것은_스스로_잇지_않고_홈을_둔다() throws Exception {
        have();
        disks.write(new Setup(false, 0, false, false, true));
        assertTrue(setup.resume().contains("홈은 유지"));
        assertTrue(disks.setup().paused() && waiting.isEmpty());
        assertEquals(Loss.SYSTEM, setup.plan(Job.REFRESH, false).loss(), "마저 하는 것도 다시 묻는다");
        setup.begin(Job.REFRESH, false, setup.plan(Job.REFRESH, false));
        go();
        assertEquals(Fresh.SYSTEM, permitted);
    }

    @Test void 앱만_죽은_사이_모바일_데이터가_됐으면_돌던_가상_머신을_끄고_말한다() throws Exception {
        have();
        disks.write(new Setup(false, 0, false, false, false));
        net = Net.METERED;
        assertTrue(setup.resume().contains("모바일 데이터"));
        assertEquals(List.of("붙잡기", "끄기"), did);
        assertTrue(!setup.running() && work.now() == null && disks.setup().paused());
    }

    @Test void 끄지_못했으면_멈췄다고_하지_않고_다음에_다시_끈다() throws Exception {
        have();
        disks.write(new Setup(false, 0, false, false, false));
        net = Net.METERED;
        stuck = new IOException("끄지 못함");
        String said = setup.resume();
        assertTrue(said.contains("끌 수 없습니다") && !said.contains("멈춤"), said);
        assertEquals(setup.error(), work.failed().why());
        assertFalse(disks.setup().paused());
        stuck = null;
        assertTrue(setup.resume().contains("모바일 데이터"));
    }

    @Test void 사람이_멈췄는데_끄지_못했으면_그렇게_말한다() {
        inside = w -> {
            made();
            setup.cancelReplace();
            throw new VmInstall.StillOn(w.stop(DOWNLOADING));
        };
        setup.begin(Job.BASE, true);
        go();
        assertTrue(setup.error().contains("끌 수 없습니다"));
    }

    @Test void 네트워크가_없는_동안은_기다리고_모바일_데이터가_되면_멈춘다() {
        inside = w -> {
            made();
            net = Net.NONE;
            assertNull(w.stop(new InstallStep("desktop", 6, 7, 40, 0, 0, 30, "network")));
            assertNull(w.stop(DOWNLOADING));
        };
        setup.begin(Job.BASE, true);
        go();
        assertNull(setup.error());

        // 네트워크가 없을 때 시작한 것은 모바일 데이터를 허락한 것이 아니다
        assertEquals(0, setup.plan(Job.BASE, true).metered());
        inside = w -> {
            made();
            net = Net.METERED;
            assertNotNull(w.stop(DOWNLOADING));
        };
        setup.begin(Job.BASE, true);
        go();
        assertTrue(setup.finishedOk());
    }

    @Test void 돌던_설치에_붙은_것은_잇는_횟수로_세지_않는다() throws Exception {
        have();
        for (int i = 0; i < 5; i++) {
            disks.write(new Setup(false, disks.setup() == null ? 1 : disks.setup().tries(), false, false, false));
            inside = w -> {
                w.joined();
                throw new Killed();
            };
            assertNull(setup.resume());
            assertThrows(Killed.class, this::go);
            assertEquals(1, disks.setup().tries());
            make();
            work.free();
        }
    }

    @Test void 도는_동안에는_언제나_일의_이름이_있다() throws Exception {
        List<String> bad = new ArrayList<>();
        setup.addListener(() -> { if (setup.running() && setup.job() == null) bad.add("running() 인데 job() 이 null"); });
        have();
        disks.write(new Setup(false, 0, false, false, false));
        net = Net.METERED;
        assertNotNull(setup.resume());
        assertEquals(List.of(), bad);
    }

    @Test void 끄는_동안_사람이_멈추면_와이파이가_돌아와도_잇지_않는다() throws Exception {
        have();
        disks.write(new Setup(false, 0, false, false, false));
        net = Net.METERED;
        whileOff = () -> {
            assertTrue(setup.cancelReplace());
            net = Net.FREE;
        };
        assertNull(setup.resume());
        assertTrue(waiting.isEmpty() && disks.setup().paused() && !setup.running());
    }

    @Test void 끄지_못해_남은_다시_깔기를_이어서_하면_끄고_쓰던_우분투를_그대로_쓴다() throws Exception {
        have();
        disks.write(new Setup(false, 0, false, true, true));
        net = Net.METERED;
        stuck = new IOException("끄지 못함");
        assertTrue(setup.resume().contains("끌 수 없습니다"));
        assertFalse(setup.plan(Job.DESKTOP, false).asks(), "지우지도 받지도 않는다");

        GuestRun run = setup.begin(Job.DESKTOP, false);
        go();
        assertTrue(run.failure().get().contains("끌 수 없습니다"));
        assertTrue(disks.setup().old(), "못 껐으면 표시를 둔다");

        stuck = null;
        inside = w -> { throw new AssertionError("깔지 않는다"); };
        did.clear();
        setup.begin(Job.DESKTOP, false);
        go();
        assertTrue(disks.installed() && setup.finishedOk());
        assertNull(setup.error());
        assertTrue(did.contains("깔림"), "거절됐던 데스크탑이 다시 해 본다: " + did);
        assertFalse(setup.running());
    }

    @Test void 앱이_뜨며_쓰던_우분투를_되살리면_데스크탑에_알린다() throws Exception {
        have();
        disks.write(new Setup(false, 0, false, true, true));
        setup.resume();
        assertTrue(disks.installed());
        assertTrue(did.contains("깔림"), did.toString());
    }

    // ================= 멈춘 설치의 안내 =================

    private static InstallStep at(int step, String what) { return new InstallStep(what, step, 7, -1, 0, 0, 0, ""); }

    /** 데스크탑을 받다가 그 까닭으로 안 됐다 */
    private void stopsBy(IOException e) {
        inside = w -> {
            made();
            w.said(at(2, "ubuntu"));
            w.said(DOWNLOADING);
            throw e;
        };
        setup.begin(Job.BASE, true);
        go();
    }

    /** 앱이 죽었다 다시 떴다 */
    private void reborn() {
        waiting.clear();
        work.free();
        make();
    }

    private String home() { return setup.cut().tile(); }

    private static ShownFailure failed(String error) { return new VmInstall.Failed(error, () -> "까닭"); }

    @Test void 멈춘_까닭마다_홈에_할_일을_말하고_앱이_다시_떠도_남는다() {
        String[][] table = {
                {"space", "공간을 비운 뒤 이어서 설치", "저장 공간 부족"},
                {"network", "네트워크 연결 후 이어서 설치", "네트워크 연결 안 됨"},
                {"held", "네트워크 연결 후 이어서 설치", "네트워크 연결 안 됨"},
                {"blocked", "VPN·데이터 절약 먼저 확인", "안드로이드가 Pocketop의 네트워크를 막음"},
                {"metered", "누르면 이어서 설치", "모바일 데이터를 쓰기 전에 멈춤"},
                {"packages", "누르면 이어서 설치", ""},
                {"", "누르면 이어서 설치", ""},
        };
        for (String[] row : table) {
            stopsBy(failed(row[0]));
            reborn();
            assertEquals("설치 중단됨 6/7 — " + row[1], home());
            String why = row[2].isEmpty() ? "" : " · " + row[2];
            assertEquals("우분투 설치 중단됨 · 6/7(데스크톱 받는 중)" + why + " — " + row[1], setup.cut().headline());
            assertEquals("Ubuntu: 끊김 · 6/7(데스크톱 받는 중)" + why + " · 이어서 설치: pocketop ubuntu desktop install", setup.debug("status"));
        }
    }

    /** 와이파이로 깔다 모바일 데이터로 바뀌었는데 끄지 못했다 */
    private void stuckOnMetered() {
        inside = w -> {
            made();
            w.said(DOWNLOADING);
            net = Net.METERED;
            stuck = new IOException("끄지 못함");
            throw new VmInstall.StillOn(w.stop(DOWNLOADING));
        };
        setup.begin(Job.BASE, true);
        go();
    }

    private void saysStillOn() {
        assertEquals(InstallCut.Why.STILL_ON, setup.cut().why());
        assertEquals("가상 머신을 끌 수 없음 — 폰 다시 시작", home());
        assertEquals("가상 머신을 끌 수 없음 · 6/7(데스크톱 받는 중) · 우분투가 계속 받을 수 있음 — 폰 다시 시작", setup.cut().headline());
        assertEquals("Ubuntu: Can’t turn off the virtual machine · 6/7 (Downloading the desktop) · Ubuntu may still be downloading · restart the phone",
                Texts.inTerminal(() -> setup.debug("status")));
    }

    @Test void 모바일_데이터에서_끄지_못했으면_멈췄다고_하지_않고_다시_뜬_뒤에도_그렇다() {
        stuckOnMetered();
        saysStillOn();
        reborn();
        saysStillOn();
        assertTrue(setup.resume().contains("끌 수 없습니다"), "다시 뜨면 다시 끈다");
        saysStillOn();

        // 폰을 다시 시작했다
        reborn();
        stuck = null;
        did.clear();
        assertNull(setup.resume());
        assertEquals(List.of("붙잡기", "끄기"), did, "안 되어 끝난 것은 스스로 잇지 않는다");
        assertEquals(InstallCut.Why.METERED, setup.cut().why());
        assertEquals("설치 중단됨 6/7 — 누르면 이어서 설치", home());
        assertNull(setup.resume());
        assertEquals(2, did.size(), "끈 것을 봤으면 더 끄지 않는다");
    }

    @Test void 끄지_못한_까닭은_처음에_그만둔_까닭보다_먼저다() {
        stopsBy(new VmInstall.StillOn(failed("network")));
        assertEquals(InstallCut.Why.STILL_ON, setup.cut().why());
        net = Net.FREE;
        reborn();
        assertNull(setup.resume());
        assertEquals(InstallCut.Why.OTHER, setup.cut().why());
    }

    @Test void 끄지_못한_채_이어서_하려다_가상_머신에_닿기_전에_안_되면_끄지_못한_까닭이_남는다() {
        stuckOnMetered();
        free = 100 * MB;
        setup.begin(Job.DESKTOP, false);
        go();
        saysStillOn();

        free = 10_000 * MB;
        inside = w -> { throw new ShownFailure("답하지 않음"); };
        setup.begin(Job.DESKTOP, false);
        go();
        saysStillOn();

        inside = w -> {
            w.said(at(1, "clock"));   // 답했다: 그 뒤에 안 된 것은 끈 뒤에 돌아온다
            throw failed("network");
        };
        setup.begin(Job.DESKTOP, false);
        go();
        assertEquals(InstallCut.Why.NETWORK, setup.cut().why());
    }

    @Test void 사람이_멈췄는데_끄지_못한_것도_다시_뜨면_끄기만_한다() {
        inside = w -> {
            made();
            w.said(DOWNLOADING);
            setup.cancelReplace();
            throw new VmInstall.StillOn(w.stop(DOWNLOADING));
        };
        setup.begin(Job.BASE, true);
        go();
        saysStillOn();
        reborn();
        did.clear();
        assertNull(setup.resume());
        go();
        assertEquals(List.of("붙잡기", "끄기"), did);
        assertEquals("설치 중단됨 6/7 — 누르면 이어서 설치", home());
    }

    @Test void 앱이_뜨며_끄지_못한_것과_새로_깔기_전에_끄지_못한_것도_그렇게_말한다() throws Exception {
        have();
        disks.write(new Setup(false, 0, false, false, false));
        net = Net.METERED;
        stuck = new IOException("끄지 못함");
        assertNotNull(setup.resume());
        assertEquals("가상 머신을 끌 수 없음 — 폰 다시 시작", home());

        disks.write(new Setup(false, 0, true, false, false));
        disks.reached(null);
        setup.begin(Job.BASE, true);
        go();
        assertEquals("가상 머신을 끌 수 없음 — 폰 다시 시작", home());
    }

    @Test void 폰이_차서_쓰지_못한_것은_저장_공간을_말한다() {
        stopsBy(failed("disk-write"));
        assertEquals(InstallCut.Why.OTHER, setup.cut().why());
        reborn();
        inside = w -> {
            free = 500 * MB;
            throw failed("disk-write");
        };
        setup.begin(Job.DESKTOP, false);
        go();
        assertEquals(InstallCut.Why.SPACE, setup.cut().why());
    }

    @Test void 이어서_하려는데_자리가_없으면_그_까닭으로_바뀌고_간_데까지는_남는다() {
        stopsBy(failed("network"));
        free = 100 * MB;
        setup.begin(Job.DESKTOP, false);
        go();
        assertEquals("설치 중단됨 6/7 — 공간을 비운 뒤 이어서 설치", home());
        assertEquals(1, did.stream().filter(d -> d.startsWith("깔기")).count(), "켜지 않았다");
    }

    @Test void 이어서_하면_있던_디스크로_하고_앞_걸음을_다시_말해도_물러나지_않는다() {
        stopsBy(failed("network"));
        reborn();
        inside = w -> {
            assertNull(setup.cut(), "도는 동안은 멈춘 것이 아니다");
            w.said(at(1, "clock"));
            throw new IOException("죽음");
        };
        setup.begin(Job.DESKTOP, false);
        go();
        assertEquals(Fresh.MISSING, permitted, "받은 것이 든 디스크를 그대로 쓴다");
        assertEquals("설치 중단됨 6/7 — 누르면 이어서 설치", home(), "앞의 까닭은 지난 일이다");
    }

    @Test void 까는_도중에_앱이나_폰이_죽어도_간_데까지_안다() {
        inside = w -> {
            made();
            w.said(at(5, "system-setup"));
            throw new Killed();
        };
        setup.begin(Job.BASE, true);
        assertThrows(Killed.class, this::go);
        reborn();
        assertEquals("우분투 설치 중단됨 · 5/7(기본 패키지 설치 중) — 누르면 이어서 설치", setup.cut().headline());
    }

    @Test void 스스로_잇지_않은_것도_까닭을_말하고_화면이_다시_읽는다() throws Exception {
        have();
        disks.write(new Setup(false, 0, false, false, false));   // 간 데까지를 적기 전의 앱이 남긴 것
        net = Net.METERED;
        int[] read = {0};
        setup.addListener(setup.onGuestChanged(() -> read[0]++));
        assertNotNull(setup.resume());
        assertEquals("설치 중단됨 — 누르면 이어서 설치", home());
        assertEquals(InstallCut.Why.METERED, setup.cut().why());
        assertTrue(setup.plan(Job.DESKTOP, false).metered() > 0, "누르면 모바일 데이터를 먼저 묻는다");
        assertEquals(1, read[0]);
    }

    @Test void 사람이_멈춘_것은_까닭_없이_이어서_하라고만_한다() {
        inside = w -> {
            made();
            w.said(DOWNLOADING);
            setup.cancelReplace();
            throw w.stop(DOWNLOADING);
        };
        setup.begin(Job.BASE, true);
        go();
        assertEquals("우분투 설치 중단됨 · 6/7(데스크톱 받는 중) — 누르면 이어서 설치", setup.cut().headline());
    }

    @Test void 처음과_다_깐_뒤와_새로_깔_때는_멈춘_설치가_없다() {
        assertNull(setup.cut());
        free = 100 * MB;
        setup.begin(Job.BASE, true);
        go();
        assertNull(setup.cut(), "시작하지 못한 것은 우분투 없음 그대로다");
        free = 10_000 * MB;
        stopsBy(failed("network"));
        inside = w -> assertNull(disks.reached(), "새로 깔면 처음부터다");
        setup.begin(Job.BASE, true);
        go();
        assertTrue(setup.finishedOk());
        assertNull(setup.cut());
        assertEquals("Ubuntu: installed", Texts.inTerminal(() -> setup.debug("status")));
    }

    @Test void 도는_동안_걸음을_답하고_걸음이_바뀔_때만_알린다() {
        List<UbuntuSetup.Walk> told = new ArrayList<>();
        setup.addListener(setup.onWalkChanged(() -> told.add(setup.walk())));
        inside = w -> {
            made();
            w.said(new InstallStep("start", 0, 0, -1, 0, 0, 0, ""));
            for (int mb = 0; mb < 30; mb++) w.said(new InstallStep("desktop", 6, 7, -1, mb * MB, 40 * MB, 0, ""));
            for (int pct = 0; pct < 30; pct++) w.said(new InstallStep("desktop-setup", 7, 7, pct, 0, 0, 0, ""));
        };
        assertNull(setup.walk());
        setup.begin(Job.BASE, true);
        go();
        assertEquals(java.util.Arrays.asList(new UbuntuSetup.Walk(6, 7), new UbuntuSetup.Walk(7, 7), null), told);
    }
}
