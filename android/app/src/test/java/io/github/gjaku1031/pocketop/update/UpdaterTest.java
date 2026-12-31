package io.github.gjaku1031.pocketop.update;

import static org.junit.jupiter.api.Assertions.assertEquals;

import android.content.pm.PackageInstaller;

import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.guest.NoGuest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;

/**
 * Updater 의 진행 규칙 (#79): busy 잠금, 설치 시간 초과, 지난 세션 결과 무시, 취소하면 설치 대기.
 * 바깥 일(GitHub·PackageInstaller·스레드)은 가짜 seam 으로 바꾸고, 뒷 스레드·메인·시계는 테스트가 손으로 돌린다.
 */
class UpdaterTest {

    private FakeSource source;
    private FakeInstaller installer;
    private FakeRunner runner;
    private Updater updater;

    @BeforeEach
    void setUp() throws UpdateFailure {
        source = new FakeSource();
        installer = new FakeInstaller();
        runner = new FakeRunner();
        installer.installed = new Installed(41, false);
        source.latest = release(42);
        updater = start();
    }

    /** Pocketop 이 (다시) 켜진 것처럼 새 Updater. 저장된 것(받아 둔 APK)은 source 에 남는다 */
    private Updater start() {
        return new Updater(source, installer, runner);
    }

    // ---- 확인 ----

    @Test
    void 확인하고_받는다() {
        // 공개 Release 를 인증 없이 읽는다 (결정 132)
        updater.check();
        runner.settle();
        assertEquals(UpdateState.Phase.AVAILABLE, updater.state().phase);

        updater.download(() -> { });
        runner.settle();
        assertEquals(UpdateState.Phase.READY, updater.state().phase);
    }

    @Test
    void 확인이_실패해도_다음_확인은_돈다() {
        source.fail = new UpdateFailure(UpdateFailure.Reason.NETWORK, "UnknownHostException");
        updater.check();
        runner.settle();
        assertEquals(UpdateState.Phase.FAILED, updater.state().phase);

        source.fail = null;
        updater.check();
        runner.settle();

        assertEquals(UpdateState.Phase.AVAILABLE, updater.state().phase);
        assertEquals(2, source.latestCalls);
    }

    @Test
    void 확인_중에는_확인을_또_시작하지_않는다() {
        updater.check();
        updater.check();
        runner.settle();

        assertEquals(1, source.latestCalls);
    }

    @Test
    void 새_버전을_알던_중_확인이_실패해도_새_버전은_그대로() {
        updater.check();
        runner.settle();
        source.fail = new UpdateFailure(UpdateFailure.Reason.NETWORK, "UnknownHostException");

        updater.check();
        runner.settle();

        assertEquals(UpdateState.Phase.AVAILABLE, updater.state().phase);
        assertEquals(42, updater.state().release.versionCode);
        assertEquals(UpdateFailure.Reason.NETWORK, updater.state().checkFailure.reason);
    }

    @Test
    void 설치_대기_중_확인이_실패해도_설치_대기는_그대로() {
        toReady();
        source.fail = new UpdateFailure(UpdateFailure.Reason.NETWORK, "UnknownHostException");

        updater.check();
        runner.settle();

        assertEquals(UpdateState.Phase.READY, updater.state().phase);
        assertEquals(UpdateFailure.Reason.NETWORK, updater.state().checkFailure.reason);
    }

    /** 새 버전을 지닌 채의 확인은 단계가 바뀌지 않는다: 명령은 {@code checking} 이 내려간 뒤의 까닭을 읽는다 */
    @Test
    void 확인이_도는_동안과_이번_결과를_가른다() {
        updater.check();
        assertEquals(true, updater.checking());
        runner.settle();
        assertEquals(false, updater.checking());
        assertEquals(null, updater.state().why());

        source.fail = new UpdateFailure(UpdateFailure.Reason.NETWORK, "UnknownHostException");
        List<UpdateFailure> ended = new ArrayList<>();
        updater.addObserver(() -> { if (!updater.checking()) ended.add(updater.state().why()); });
        updater.check();
        assertEquals(UpdateState.Phase.AVAILABLE, updater.state().phase);
        assertEquals(true, updater.checking());
        assertEquals(List.of(), ended, "아직 끝나지 않았다");
        runner.settle();
        assertEquals(1, ended.size());
        assertEquals(UpdateFailure.Reason.NETWORK, ended.get(0).reason);

        source.fail = null;
        updater.check();
        runner.settle();
        assertEquals(null, ended.get(1), "앞의 실패가 남지 않는다");
        updater.download(() -> { });
        assertEquals(false, updater.checking(), "받는 중은 확인이 아니다");
    }

    // ---- 개발 빌드 (#109) ----

    @Test
    void Pocketop_이_깐_빌드면_새_버전을_배지로_알린다() {
        updater.check();
        runner.settle();

        assertEquals(1, updater.tile().badge);
        assertEquals("새 버전 42", updater.tile().label);
    }

    @Test
    void adb_로_깐_빌드면_새_버전이_있어도_배지_없이_개발_빌드로_보인다() {
        installer.installed = new Installed(41, true);
        updater.check();
        runner.settle();

        assertEquals(0, updater.tile().badge);
        assertEquals("개발 빌드", updater.tile().label);
        assertEquals("최신 42", updater.tile().sub);
    }

    @Test
    void adb_로_깐_빌드도_눌러서_받으면_덮어쓸_수_있다() {
        installer.installed = new Installed(41, true);
        toReady();
        updater.install();
        runner.settle();

        assertEquals(1, installer.sessions.size());
    }

    @Test
    void 주기_확인이_돌아도_개발_빌드엔_배지가_붙지_않는다() {
        installer.installed = new Installed(41, true);
        updater.startPeriodic();
        runner.settle();
        runner.advance(Updater.PERIOD_MS);

        assertEquals(2, source.latestCalls);
        assertEquals(0, updater.tile().badge);
    }

    // ---- 설치 ----

    @Test
    void 설치_결과가_10분_동안_안_오면_세션을_버리고_설치_대기로_돌아가_확인이_다시_돈다() {
        toReady();
        updater.install();
        runner.settle();
        int session = installer.last();

        runner.advance(Updater.INSTALL_TIMEOUT_MS - 1);
        assertEquals(UpdateState.Phase.INSTALLING, updater.state().phase);
        runner.advance(1);

        assertEquals(UpdateState.Phase.READY, updater.state().phase);
        assertEquals(List.of(session), installer.abandoned);
        int calls = source.latestCalls;
        updater.check();
        runner.settle();
        assertEquals(calls + 1, source.latestCalls);
    }

    @Test
    void 설치하기_전에_우분투를_끄고_안_꺼져도_설치한다() {
        List<Integer> sessionsWhenOff = new ArrayList<>();
        Guest was = Guest.get();
        Guest.use(new NoGuest() {
            @Override public String powerOff() throws IOException {
                sessionsWhenOff.add(installer.sessions.size());
                throw new IOException("꺼지지 않음");
            }
        });
        try {
            toReady();
            updater.install();
            runner.settle();
        } finally { Guest.use(was); }

        assertEquals(List.of(0), sessionsWhenOff, "세션보다 먼저");
        assertEquals(1, installer.sessions.size());
        assertEquals(UpdateState.Phase.INSTALLING, updater.state().phase);
    }

    /** 붙잡고 끄고 놓는 차례를 적는다 */
    private List<String> traced(Runnable body) {
        List<String> did = new ArrayList<>();
        Guest was = Guest.get();
        Guest.use(new NoGuest() {
            @Override public String powerOff() {
                did.add("끔");
                throw new SecurityException("예상 밖");
            }
        });
        Updater.hold(new Updater.Hold() {
            @Override public void on() { did.add("붙잡음"); }
            @Override public void off() { did.add("놓음, 세션 버림 " + installer.abandoned.size()); }
        });
        try {
            toReady();
            updater.install();
            runner.settle();
            body.run();
        } finally {
            Guest.use(was);
            Updater.hold(new Updater.Hold() {
                @Override public void on() { }
                @Override public void off() { }
            });
        }
        return did;
    }

    @Test
    void 우분투를_끄기_전에_붙잡고_예상_밖_예외여도_설치한다() {
        assertEquals(List.of("붙잡음", "끔"), traced(() -> assertEquals(1, installer.sessions.size())));
    }

    @Test
    void 설치를_취소하면_우분투를_놓는다() {
        assertEquals(List.of("붙잡음", "끔", "놓음, 세션 버림 1"),
                traced(() -> updater.onInstallResult(null, new InstallResult(installer.last(), PackageInstaller.STATUS_FAILURE_ABORTED, null, null))));
    }

    @Test
    void 설치_창에_답이_없으면_세션을_버리고_놓는다() {
        assertEquals(List.of("붙잡음", "끔", "놓음, 세션 버림 1"), traced(() -> runner.advance(Updater.INSTALL_TIMEOUT_MS)));
    }

    @Test
    void 설치_세션을_만들지_못해도_놓는다() {
        installer.fail = new java.io.IOException("디스크 가득");
        assertEquals(List.of("붙잡음", "끔", "놓음, 세션 버림 0"), traced(() -> assertEquals(UpdateState.Phase.FAILED, updater.state().phase)));
    }

    @Test
    void 설치_중에_다시_눌러도_세션은_하나() {
        toReady();
        updater.install();
        updater.install();
        runner.settle();
        updater.install();
        runner.settle();

        assertEquals(1, installer.sessions.size());
    }

    @Test
    void 지난_세션의_결과는_무시한다() {
        toReady();
        updater.install();
        runner.settle();
        int old = installer.last();
        runner.advance(Updater.INSTALL_TIMEOUT_MS); // 첫 세션은 버려지고 설치 대기로
        updater.install();
        runner.settle();

        updater.onInstallResult(null, new InstallResult(old, PackageInstaller.STATUS_FAILURE, "늦게 온 결과", null));

        assertEquals(UpdateState.Phase.INSTALLING, updater.state().phase);
    }

    @Test
    void 설치를_취소하면_설치_대기로_돌아가_다시_누르면_새_세션() {
        toReady();
        updater.install();
        runner.settle();

        updater.onInstallResult(null, new InstallResult(installer.last(), PackageInstaller.STATUS_FAILURE_ABORTED, null, null));

        assertEquals(UpdateState.Phase.READY, updater.state().phase);
        updater.install();
        runner.settle();
        assertEquals(2, installer.sessions.size());
    }

    @Test
    void 취소하고_다시_설치하면_그_세션은_새로_10분을_기다린다() {
        toReady();
        updater.install();
        runner.settle();
        runner.advance(Updater.INSTALL_TIMEOUT_MS / 2);
        updater.onInstallResult(null, new InstallResult(installer.last(), PackageInstaller.STATUS_FAILURE_ABORTED, null, null));
        updater.install();
        runner.settle();

        runner.advance(Updater.INSTALL_TIMEOUT_MS / 2); // 첫 세션의 시간 초과가 남아 있었다면 지금 터진다

        assertEquals(UpdateState.Phase.INSTALLING, updater.state().phase);
        assertEquals(List.of(100), installer.abandoned);
    }

    @Test
    void 설치가_실패하면_실패로_두고_시간_초과는_거둔다() {
        toReady();
        updater.install();
        runner.settle();

        updater.onInstallResult(null, new InstallResult(installer.last(), PackageInstaller.STATUS_FAILURE_CONFLICT, null, null));
        runner.advance(Updater.INSTALL_TIMEOUT_MS);

        assertEquals(UpdateState.Phase.FAILED, updater.state().phase);
        assertEquals(UpdateFailure.Reason.SIGNATURE_MISMATCH, updater.state().failure.reason);
    }

    @Test
    void 설치_세션을_못_열면_실패로_두고_다시_확인할_수_있다() {
        toReady();
        installer.fail = new java.io.IOException("디스크 가득");
        updater.install();
        runner.settle();

        assertEquals(UpdateState.Phase.FAILED, updater.state().phase);
        int calls = source.latestCalls;
        updater.check();
        runner.settle();
        assertEquals(calls + 1, source.latestCalls);
    }

    @Test
    void 확인_창이_가려져_다시_누르면_새_세션_대신_같은_창() {
        toReady();
        updater.install();
        runner.settle();
        int[] shown = {0};

        updater.onInstallResult(null, new InstallResult(installer.last(), PackageInstaller.STATUS_PENDING_USER_ACTION, null, c -> shown[0]++));
        updater.reopenInstall(null);

        assertEquals(2, shown[0]);
        assertEquals(1, installer.sessions.size());
        assertEquals(UpdateState.Phase.INSTALLING, updater.state().phase);
    }

    // ---- 채널 (#28) ----

    @Test
    void 채널을_바꾸면_받아_둔_것을_버리고_새_채널을_확인한다() throws UpdateFailure {
        toReady();
        source.latest = release(40);   // 깔린 41 보다 낮은 안정판: 내려가지 않는다

        updater.channelChanged();
        runner.settle();

        assertEquals(UpdateState.Phase.LATEST, updater.state().phase);
        assertEquals(Set.of(), source.apks);
    }

    @Test
    void 확인하는_도중에_채널을_바꾸면_앞의_결과는_버린다() throws UpdateFailure {
        updater.check();
        updater.channelChanged();
        runner.background.remove(0).run();   // 옛 채널의 확인이 새 버전을 찾았다
        source.latest = release(40);
        runner.settle();

        assertEquals(2, source.latestCalls);
        assertEquals(UpdateState.Phase.LATEST, updater.state().phase);
    }

    @Test
    void 받는_도중에_채널을_바꾸면_설치_대기로_가지_않는다() throws UpdateFailure {
        updater.check();
        runner.settle();
        int[] ready = {0};
        updater.download(() -> ready[0]++);
        source.latest = release(40);
        updater.channelChanged();
        runner.settle();

        assertEquals(0, ready[0]);
        assertEquals(UpdateState.Phase.LATEST, updater.state().phase);
    }

    // ---- 도우미 ----

    /** 새 버전을 확인하고 받아서 설치 대기까지 */
    private void toReady() {
        updater.check();
        runner.settle();
        updater.download(() -> { });
        runner.settle();
        assertEquals(UpdateState.Phase.READY, updater.state().phase);
    }

    static Release release(int code) throws UpdateFailure {
        return Release.parse("{\"tag_name\":\"build-" + code + "\",\"body\":\"versionCode: " + code + "\","
                + "\"assets\":[{\"name\":\"pocketop-" + code + ".apk\",\"size\":1,"
                + "\"browser_download_url\":\"https://github.com/someone/pocketop/releases/download/build-" + code + "/pocketop-" + code + ".apk\"}]}", Channel.DEV);
    }

    static final class FakeSource implements ReleaseSource {
        Release latest;
        Exception fail;
        int latestCalls;
        final Set<Integer> apks = new HashSet<>();

        @Override public Release latest() throws Exception {
            latestCalls++;
            if (fail != null) throw fail;
            return latest;
        }
        @Override public void fetchApk(Release r, GitHubReleases.Progress progress) { progress.percent(100); apks.add(r.versionCode); }
        @Override public boolean hasApk(Release r) { return apks.contains(r.versionCode); }
        @Override public void clearApks() { apks.clear(); }
    }

    static final class FakeInstaller implements ApkInstaller {
        Installed installed;
        Exception fail;
        final List<Integer> sessions = new ArrayList<>();
        final List<Integer> abandoned = new ArrayList<>();

        int last() { return sessions.get(sessions.size() - 1); }

        @Override public Installed installed() { return installed; }
        @Override public void install(Release r, IntConsumer committing) throws Exception {
            if (fail != null) throw fail;
            int id = 100 + sessions.size();
            sessions.add(id);
            committing.accept(id);
        }
        @Override public void abandon(int session) { abandoned.add(session); }
    }

    /** 뒷 스레드·메인·타이머를 줄에 쌓아 두고 테스트가 돌린다. 시계는 advance 로만 간다 */
    static final class FakeRunner implements Runner {
        private final List<Runnable> background = new ArrayList<>();
        private final List<Runnable> main = new ArrayList<>();
        private final List<Timer> timers = new ArrayList<>();
        private long now;

        private static final class Timer {
            final Runnable r; final long at;
            Timer(Runnable r, long at) { this.r = r; this.at = at; }
        }

        @Override public void background(String name, Runnable work) { background.add(work); }
        @Override public void post(Runnable r) { main.add(r); }
        @Override public void postDelayed(Runnable r, long ms) { timers.add(new Timer(r, now + ms)); }
        @Override public void cancel(Runnable r) {
            main.removeIf(x -> x == r);
            timers.removeIf(t -> t.r == r);
        }

        /** 쌓인 뒷 스레드 일과 메인 일을 다 돌린다 (타이머는 그대로) */
        void settle() {
            while (!background.isEmpty() || !main.isEmpty()) {
                if (!background.isEmpty()) background.remove(0).run();
                else main.remove(0).run();
            }
        }

        /** 시계를 ms 만큼 돌려 때가 된 타이머를 돌린다 */
        void advance(long ms) {
            now += ms;
            for (Timer t; (t = due()) != null; ) { timers.remove(t); t.r.run(); settle(); }
        }

        private Timer due() {
            for (Timer t : timers) if (t.at <= now) return t;
            return null;
        }
    }
}
