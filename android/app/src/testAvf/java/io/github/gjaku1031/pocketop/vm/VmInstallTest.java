package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.vm.VmClient.State;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 우분투가 알리는 것을 흉내 내어 까는 한 번을 끝까지 본다. 사건의 꼴은 vm/system/README.md 의 "앱에 알리는 것" */
class VmInstallTest {
    private Remote remote = new Remote();
    private final List<String> said = new CopyOnWriteArrayList<>();
    private final VmInstall.Times times = new VmInstall.Times();
    private volatile IOException enough;
    private int joined;

    /** 켜라고 하면 정해 둔 말들을 차례로 하는 가상 머신 */
    private static final class Remote implements VmDesk.Remote {
        VmClient.StatusListener to;
        VmStatus now = status(State.OFF, null, 5);
        final List<Runnable> script = new ArrayList<>();
        int stops;
        boolean early, stuck;

        static VmStatus status(State s, VmWhy why, long run) { return new VmStatus(s, why, 0, 0, true, true, 2048, run, VmClient.Ubuntu.ABSENT, null, 0, VmStatus.Disk.FINE, VmStatus.Swap.NONE, VmStatus.Ended.NONE); }

        void say(State s, VmWhy why, long run) { to.status(now = status(s, why, run)); }

        void event(String name, String json) { to.event(now.run(), name, json.replace('\'', '"')); }

        @Override public void watch(VmClient.StatusListener l) {
            to = l;
            if (early) event("install", "{'state':'running','what':'desktop'}");
            l.status(now);
        }

        VmDisks.Permit permit;
        @Override public void start(int memMb) { throw new AssertionError("설치는 보통의 켜기를 쓰지 않는다"); }

        @Override public void install(VmDisks.Permit p) {
            permit = p;
            for (Runnable r : script) r.run();
        }

        @Override public void stop(boolean force) {
            stops++;
            if (now.live() && !stuck) say(State.OFF, null, now.run());
        }

        @Override public void swap(SwapPlan.Choice choice) { }
        @Override public void hold() { }

        @Override public void close() { }
    }

    @BeforeEach void quick() {
        times.tick = 5;
        times.accept = 100;
        times.quiet = 60;
        times.off = 500;
        remote.script.add(() -> remote.say(State.STARTING, null, 6));
        remote.script.add(() -> remote.say(State.UP, null, 6));
    }

    private void install() throws IOException {
        new VmInstall(remote, VmDisks.Fresh.ALL, new VmInstall.Watch() {
            @Override public void said(InstallStep s) { said.add(s.text()); }

            @Override public IOException stop(InstallStep s) { return enough; }

            @Override public void joined() { joined++; }
        }, times).run();
    }

    private String fails() { return assertThrows(ShownFailure.class, this::install).text(); }

    private void hear(String name, String json) { remote.script.add(() -> remote.event(name, json)); }

    @Test void 걸음마다_말하고_다_되면_켜_둔다() throws Exception {
        hear("boot", "{'state':'checking','disk':'home'}");
        hear("install", "{'state':'running','step':2,'of':7,'what':'ubuntu','bytes':10485760,'total':31457280}");
        hear("install", "{'state':'retrying','step':6,'of':7,'what':'desktop','percent':40,'error':'network','retry_s':30}");
        remote.script.add(() -> remote.to.status(new VmStatus(State.UP, null, 0, 0, true, false, 2048, 6, VmClient.Ubuntu.ABSENT, null, 0, VmStatus.Disk.FINE, VmStatus.Swap.NONE, VmStatus.Ended.NONE)));   // 우분투의 relay 로 바뀌는 사이
        hear("install", "{'state':'running','step':8,'of':9,'what':'polishing'}");
        hear("install", "{'state':'done'}");
        install();
        assertEquals(List.of("가상 머신 켜는 중", "갑자기 꺼진 디스크 확인 중", "2/7 · 우분투 받는 중 · 10 MB / 30 MB",
                "6/7 · 데스크톱 받는 중 · 네트워크 연결 안 됨 · 30초 뒤 다시 시도", "8/9 · polishing"), said);
        assertEquals(0, remote.stops);
    }

    @Test void 다른_설치를_기다리는_것을_이름이_아니라_말로_보인다() {
        hear("install", "{'state':'retrying','step':7,'of':7,'what':'desktop-setup','error':'busy','retry_s':10}");
        hear("install", "{'state':'failed','step':7,'of':7,'what':'desktop-setup','error':'busy'}");
        assertEquals("다른 설치나 업데이트가 10분 안에 끝나지 않아 우분투를 껐습니다. 이어서 설치를 누르십시오", fails());
        assertEquals("7/7 · 데스크톱 설치 중 · 우분투에서 다른 설치나 업데이트가 끝나기를 기다리는 중 · 10초 뒤 다시 시도", said.get(1));
    }

    @Test void 길이_막힌_것과_네트워크가_안_되는_것을_가려_보인다() throws Exception {
        hear("install", "{'state':'retrying','step':6,'of':7,'what':'desktop','error':'held','retry_s':10}");
        hear("install", "{'state':'retrying','step':6,'of':7,'what':'desktop','error':'blocked','retry_s':10}");
        hear("install", "{'state':'done'}");
        install();
        assertEquals("6/7 · 데스크톱 받는 중 · 폰 앱이 아직 우분투의 네트워크를 열지 않음. 폰의 인터넷 연결 확인 필요 · 10초 뒤 다시 시도", said.get(1));
        assertEquals("6/7 · 데스크톱 받는 중 · 안드로이드가 Pocketop의 네트워크를 막고 있음. 폰의 VPN과 데이터 절약 설정 확인 필요 · 10초 뒤 다시 시도", said.get(2));
    }

    @Test void 우분투가_안_된다고_하면_끄고_할_일을_말한다() {
        hear("install", "{'state':'failed','error':'packages','detail':'E: x'}");
        assertTrue(fails().startsWith("우분투 패키지를 설치할 수 없습니다"));
        assertEquals(1, remote.stops);
        assertFalse(remote.now.live());
    }

    @Test void 모르는_디스크는_다시_설치로_보낸다() {
        hear("boot", "{'state':'failed','disk':'system','error':'disk-unknown'}");
        assertEquals("우분투 디스크를 쓸 수 없습니다(disk-unknown). 설정 › 우분투에서 다시 설치하십시오", fails());
    }

    @Test void 모르는_까닭도_이름을_보인다() {
        hear("install", "{'state':'failed','error':'moon'}");
        assertTrue(fails().contains("moon"));
    }

    @Test void 가상_머신이_꺼지면_그_까닭을_말한다() {
        remote.script.add(() -> remote.say(State.DIED, VmWhy.of(VmWhy.Kind.LOW_MEMORY, 900), 6));
        assertTrue(fails().contains("900"));
        assertEquals(0, remote.stops);
    }

    @Test void 켜지_않는다고_하면_앞에_꺼진_까닭과_헷갈리지_않는다() {
        remote.now = Remote.status(State.DIED, VmWhy.of(VmWhy.Kind.PANIC), 5);
        remote.script.clear();
        remote.script.add(() -> remote.say(State.OFF, VmWhy.of(VmWhy.Kind.MEMORY, 3000, 1096), 6));
        assertTrue(fails().contains("1096"));
    }

    @Test void 앱만_죽었다_뜨면_돌던_설치를_이어_듣는다() throws Exception {
        remote.now = Remote.status(State.UP, null, 6);
        remote.script.clear();
        hear("install", "{'state':'running','step':7,'of':7,'what':'desktop-setup','percent':90}");
        hear("install", "{'state':'done'}");
        install();
        assertEquals("7/7 · 데스크톱 설치 중", said.get(1));
    }

    @Test void 앞에_켠_것의_사건은_듣지_않는다() {
        remote.script.add(() -> remote.to.event(5, "install", "{\"state\":\"done\"}"));
        assertEquals("우분투가 켜졌지만 응답이 없습니다. 이어서 설치를 눌러 다시 시도하십시오", fails());
        assertEquals(1, remote.stops);
    }

    @Test void 그만두라고_하면_끈다() {
        hear("install", "{'state':'running','what':'desktop'}");
        enough = new ShownFailure("그만");
        assertEquals("그만", fails());
        assertEquals(1, remote.stops);
    }

    @Test void 켜지기도_전에_그만두면_켜진_것을_보고_끈다() {
        remote.script.clear();
        remote.script.add(() -> new Thread(() -> {
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) { throw new AssertionError(e); }
            remote.say(State.STARTING, null, 6);
        }).start());
        enough = new ShownFailure("그만");
        assertEquals("그만", fails());
        assertEquals(1, remote.stops);
        assertFalse(remote.now.live());
    }

    @Test void 일꾼_상주가_주는_권한이_켤_때_보는_권한과_같다() {
        assertEquals(VmFacts.PERMISSIONS, io.github.gjaku1031.pocketop.shellworker.WorkerOutputs.grantVm("io.example.app").stream().map(a -> a.get(3)).toList());
    }

    @Test void 받는_걸음을_안다() throws Exception {
        assertTrue(InstallStep.of(new JSONObject("{\"what\":\"desktop\",\"percent\":3}")).downloads());
        assertFalse(InstallStep.of(new JSONObject("{\"what\":\"desktop-setup\",\"percent\":3}")).downloads());
        assertEquals(700L << 20, VmFacts.size("{\"ubuntu\": \"x\", \"download_mb\": 700, \"disk_mb\": 3000}").download());
    }

    @Test void 듣기_시작할_때_사건이_상태보다_먼저_와도_이어_듣는다() throws Exception {
        remote.now = Remote.status(State.UP, null, 6);
        remote.script.clear();
        remote.early = true;
        hear("install", "{'state':'done'}");
        install();
        assertEquals(1, joined);
    }

    @Test void 시계를_기다리는_것은_끄지_않는다() throws Exception {
        hear("install", "{'state':'failed','step':1,'of':7,'what':'clock','error':'clock'}");
        hear("install", "{'state':'running','step':2,'of':7,'what':'ubuntu'}");
        hear("install", "{'state':'done'}");
        install();
        assertEquals("1/7 · 시계 맞추는 중 · 시각을 기다리는 중", said.get(1));
        assertEquals(0, remote.stops + joined);
    }

    @Test void 끄지_못했으면_멈췄다고_하지_않는다() {
        times.off = 30;
        remote.stuck = true;
        enough = new ShownFailure("그만");
        assertTrue(assertThrows(VmInstall.StillOn.class, this::install).text().contains("끌 수 없습니다"));
    }

    @Test void 허락은_한_번만_주고_그만두면_없다() throws Exception {
        List<VmDisks.Fresh> taken = new ArrayList<>();
        for (int i = 0; i < 2; i++) remote.script.add(() -> taken.add(remote.permit.take()));
        hear("install", "{'state':'done'}");
        install();
        assertEquals(Arrays.asList(VmDisks.Fresh.ALL, null), taken);

        // 돌던 것에 붙어 아무도 가져가지 않았어도 끝나면 없다
        remote = new Remote();
        quick();
        hear("install", "{'state':'done'}");
        install();
        assertEquals(null, remote.permit.take());

        remote = new Remote();
        remote.script.add(() -> remote.say(State.STARTING, null, 6));
        enough = new ShownFailure("그만");
        fails();
        assertEquals(null, remote.permit.take(), "뒤늦게 켜져도 디스크를 바꾸지 못한다");
    }

    @Test void 먼저_켜려다_거절된_것을_제_것으로_알지_않는다() throws Exception {
        remote.script.clear();
        remote.script.add(() -> remote.say(State.OFF, VmWhy.of(VmWhy.Kind.UNFINISHED), 6));
        remote.script.add(() -> remote.say(State.STARTING, null, 7));
        remote.script.add(() -> remote.say(State.UP, null, 7));
        hear("install", "{'state':'done'}");
        install();
        assertEquals(0, remote.stops);
    }

    /** @return 그만둔 까닭 */
    private String waits(String... events) {
        times.waiting = 50;
        for (String e : events) hear("install", e);
        return fails();
    }

    @Test void 시계나_네트워크가_끝내_없으면_끄고_할_일을_말한다() {
        assertTrue(waits("{'state':'failed','step':1,'of':7,'what':'clock','error':'clock'}").contains("시계를 맞출 수 없습니다"));
        assertEquals(1, remote.stops);
        remote = new Remote();
        quick();
        assertTrue(waits("{'state':'retrying','step':2,'of':7,'what':'ubuntu','error':'network','retry_s':60}",
                "{'state':'running','step':2,'of':7,'what':'ubuntu'}").contains("네트워크에 연결할 수 없습니다"), "다시 해 보기만 하고 나아가지 못했다");
        assertEquals(1, remote.stops);
    }

    /** 폰이 오프라인이면 앱이 길을 정하지 못해 held 로 끝난다 */
    @Test void 길이_끝내_막혀_있으면_이름이_아니라_할_일을_말한다() {
        assertEquals("네트워크에 연결할 수 없습니다. 연결을 확인한 뒤 이어서 설치를 누르십시오",
                waits("{'state':'retrying','step':6,'of':7,'what':'desktop','error':'held','retry_s':10}"));
        remote = new Remote();
        quick();
        assertEquals("안드로이드가 Pocketop의 네트워크를 막고 있습니다. 폰의 VPN과 데이터 절약 설정을 확인한 뒤 이어서 설치를 누르십시오",
                waits("{'state':'retrying','step':6,'of':7,'what':'desktop','error':'blocked','retry_s':10}"));
    }

    @Test void 조금이라도_나아가면_기다린_시간을_새로_잰다() throws Exception {
        times.waiting = 300;
        remote.script.add(() -> new Thread(() -> {
            try {
                for (int i = 1; i <= 8; i++) {
                    remote.event("install", "{'state':'running','step':2,'of':7,'what':'ubuntu','bytes':" + i + ",'total':10}");
                    remote.event("install", "{'state':'retrying','step':2,'of':7,'what':'ubuntu','bytes':" + i + ",'total':10,'error':'network','retry_s':1}");
                    Thread.sleep(60);
                }
            } catch (InterruptedException e) { throw new AssertionError(e); }
            remote.event("install", "{'state':'done'}");
        }).start());
        install();
        assertEquals(0, remote.stops);
    }

    /** 다시 받을 때 우분투가 정말 내는 꼴: 이미 받은 꾸러미는 total 에서 빠지고 bytes 는 0 부터다 */
    @Test void 끊긴_뒤_남은_것을_받는_동안에는_끊지_않는다() throws Exception {
        times.waiting = 300;
        remote.script.add(() -> new Thread(() -> {
            try {
                remote.event("install", "{'state':'running','step':6,'of':7,'what':'desktop','bytes':400,'total':600}");
                remote.event("install", "{'state':'retrying','step':6,'of':7,'what':'desktop','error':'network','retry_s':5}");
                remote.event("install", "{'state':'running','step':6,'of':7,'what':'desktop'}");
                for (int i = 1; i <= 10; i++) {
                    Thread.sleep(60);
                    remote.event("install", "{'state':'running','step':6,'of':7,'what':'desktop','bytes':" + i * 20 + ",'total':200}");
                }
            } catch (InterruptedException e) { throw new AssertionError(e); }
            remote.event("install", "{'state':'done'}");
        }).start());
        install();
        assertEquals(0, remote.stops);
    }

    /** 다 받아 풀다가 상한 꾸러미가 나와 앞 걸음으로 돌아가고, 거기서 한도보다 오래 쉬지 않고 받는다 */
    private void goesBack(int step, String what, boolean cut) throws IOException {
        times.waiting = 300;
        remote.script.add(() -> new Thread(() -> {
            String back = "'step':" + step + ",'of':7,'what':'" + what + "'", ahead = "'step':" + (step + 1) + ",'of':7,'what':'" + what;
            try {
                remote.event("install", "{'state':'running'," + ahead + "-setup','percent':100}");
                remote.event("install", "{'state':'running'," + ahead + "-check'}");
                remote.event("install", "{'state':'running'," + back + "}");
                if (cut) remote.event("install", "{'state':'retrying'," + back + ",'error':'network','retry_s':5}");
                for (int i = 1; i <= 20 && remote.stops == 0; i++) {
                    Thread.sleep(50);
                    remote.event("install", "{'state':'running'," + back + ",'percent':" + i * 5 + ",'bytes':" + i * 1_000_000 + ",'total':20000000}");
                }
            } catch (InterruptedException e) { throw new AssertionError(e); }
            if (remote.stops == 0) remote.event("install", "{'state':'done'}");
        }).start());
        install();
        assertEquals(0, remote.stops);
    }

    @Test void 상한_꾸러미를_다시_받으러_돌아가도_끊지_않는다() throws Exception { goesBack(6, "desktop", false); }

    @Test void 데스크탑을_다시_받다_한_번_끊겼다_이어지면_끊지_않는다() throws Exception { goesBack(6, "desktop", true); }

    @Test void 뼈대를_다시_받다_한_번_끊겼다_이어지면_끊지_않는다() throws Exception { goesBack(4, "system", true); }

    @Test void 돌아가_받지_못하고_되풀이하면_그만둔다() {
        times.waiting = 300;
        remote.script.add(() -> new Thread(() -> {
            String back = "'step':6,'of':7,'what':'desktop'", ahead = "'step':7,'of':7,'what':'desktop";
            try {
                for (int i = 0; i < 60 && remote.stops == 0; i++) {
                    Thread.sleep(10);
                    remote.event("install", "{'state':'running'," + back + "}");
                    remote.event("install", "{'state':'running'," + ahead + "-setup'}");
                    remote.event("install", "{'state':'running'," + ahead + "-check'}");
                    remote.event("install", "{'state':'running'," + back + "}");
                    remote.event("install", "{'state':'running'," + back + ",'percent':0,'bytes':0,'total':300792}");
                    remote.event("install", "{'state':'running'," + back + ",'percent':50,'bytes':150000,'total':300792}");
                    remote.event("install", "{'state':'retrying'," + back + ",'error':'network','retry_s':5}");
                }
            } catch (InterruptedException e) { throw new AssertionError(e); }
            if (remote.stops == 0) remote.event("install", "{'state':'done'}");
        }).start());
        assertTrue(fails().contains("네트워크에 연결할 수 없습니다"));
    }

    @Test void 전체가_되풀이해_바뀌기만_하면_나아간_것이_아니다() {
        times.waiting = 300;
        remote.script.add(() -> new Thread(() -> {
            try {
                for (int i = 0; i < 40 && remote.stops == 0; i++) {
                    int bytes = i % 3 * 50, total = 600 - i;   // 받은 양이 큰 채로 와도 전체와 함께 바뀐 것이면 세지 않는다
                    remote.event("install", "{'state':'running','step':6,'of':7,'what':'desktop','bytes':" + bytes + ",'total':" + total + "}");
                    remote.event("install", "{'state':'retrying','step':6,'of':7,'what':'desktop','error':'network','retry_s':1}");
                    Thread.sleep(50);
                }
                if (remote.stops == 0) remote.event("install", "{'state':'done'}");
            } catch (InterruptedException e) { throw new AssertionError(e); }
        }).start());
        assertTrue(fails().contains("네트워크에 연결할 수 없습니다"));
        assertEquals(1, remote.stops);
    }

    /** @return 그만둔 까닭의 이름 */
    private String error() { return VmInstall.error(assertThrows(ShownFailure.class, this::install)); }

    @Test void 그만둔_까닭의_이름을_화면이_안다() {
        hear("install", "{'state':'failed','error':'space'}");
        assertEquals("space", error());
        remote = new Remote();
        quick();
        times.waiting = 50;
        hear("install", "{'state':'retrying','step':6,'of':7,'what':'desktop','error':'held','retry_s':10}");
        assertEquals("held", error());
        remote = new Remote();
        remote.script.add(() -> remote.say(State.DIED, VmWhy.of(VmWhy.Kind.STORAGE, 300, 1024), 6));
        assertEquals("space", error());
        remote = new Remote();
        remote.script.add(() -> remote.say(State.DIED, VmWhy.of(VmWhy.Kind.METERED), 6));
        assertEquals("metered", error());
        remote = new Remote();
        remote.script.add(() -> remote.say(State.DIED, VmWhy.of(VmWhy.Kind.PANIC), 6));
        assertEquals("", error());
    }
}
