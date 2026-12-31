package io.github.gjaku1031.pocketop.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.pm.PackageInstaller;

import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.Outcome;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** 새 버전을 묻는 규칙 (#28, 결정 71). 진짜 Updater 에 가짜 GitHub·설치기를 붙인다 */
class UpdateOfferTest {
    private final UpdaterTest.FakeSource source = new UpdaterTest.FakeSource();
    private final UpdaterTest.FakeInstaller installer = new UpdaterTest.FakeInstaller();
    private final UpdaterTest.FakeRunner runner = new UpdaterTest.FakeRunner();
    private final FakePort port = new FakePort();
    private Updater updater;
    private UpdateOffer offer;

    private static final class FakePort implements UpdateOffer.Port {
        boolean open;
        final List<PocketopRequest> asked = new ArrayList<>();
        final List<String> failed = new ArrayList<>(), waits = new ArrayList<>();
        /** 도는 긴 일 (없으면 null) */
        String work;
        Consumer<Outcome> answer;

        @Override public boolean monitorOpen() { return open; }
        @Override public void ask(PocketopRequest r, Consumer<Outcome> a) { asked.add(r); answer = a; }
        @Override public void withdraw(String key) { answer = null; }
        @Override public void failed(String text) { failed.add(text); }
        @Override public String longWork() { return work; }
        @Override public void waits(String text) { waits.add(text); }
    }

    @BeforeEach
    void setUp() throws UpdateFailure {
        start(false);
    }

    private void start(boolean devBuild) throws UpdateFailure {
        installer.installed = new Installed(41, devBuild);
        source.latest = UpdaterTest.release(42);
        updater = new Updater(source, installer, runner);
        offer = new UpdateOffer(updater, port);
    }

    private void check() { updater.check(); runner.settle(); }

    private void answer(Outcome o) {
        Consumer<Outcome> a = port.answer;
        port.answer = null;
        a.accept(o);
        runner.settle();
    }

    @Test
    void 새_버전은_한_번_묻고_설치를_누르면_받아서_설치까지_간다() {
        check();
        check();
        assertEquals(1, port.asked.size());
        assertNull(port.asked.get(0).no());
        assertTrue(port.asked.get(0).quiet(), "저절로 찾은 판은 창으로 띄우지 않는다");

        answer(Outcome.ALLOWED);

        assertEquals(UpdateState.Phase.INSTALLING, updater.state().phase);
        assertEquals(1, installer.sessions.size());
    }

    @Test
    void 확인이_도는_사이에_설치를_눌러도_흘리지_않는다() {
        check();
        updater.check();   // 주기 확인이 막 시작됐다
        answer(Outcome.ALLOWED);

        assertEquals(1, installer.sessions.size());
    }

    @Test
    void 나중에를_누른_판은_확인을_시킬_때까지_다시_묻지_않는다() throws UpdateFailure {
        check();
        answer(Outcome.DENIED);
        check();
        assertEquals(1, port.asked.size());
        assertFalse(offer.readyAtQuit());

        offer.wanted();
        check();
        assertEquals(2, port.asked.size());
        assertFalse(port.asked.get(1).quiet(), "사람이 확인을 눌렀으면 창으로 묻는다");

        answer(Outcome.DENIED);
        source.latest = UpdaterTest.release(43);
        check();
        assertEquals(3, port.asked.size(), "더 새 판은 다시 묻는다");
    }

    @Test
    void 데스크탑이_떠_있으면_닫힌다고_알리고_나중에는_종료_때다() {
        port.open = true;
        check();
        assertTrue(port.asked.get(0).body().contains("모니터에서 연 프로그램이 닫힙니다"));
        assertEquals("나중에(종료 때)", port.asked.get(0).no());

        answer(Outcome.DENIED);

        assertTrue(offer.readyAtQuit(), "종료 때 깔 수 있게 받아 둔다");
        assertEquals(0, installer.sessions.size());
        check();
        assertEquals(1, port.asked.size());
    }

    @Test
    void 묻는_사이에_데스크탑이_뜨면_닫힌다고_알리고_다시_묻는다() {
        check();
        port.open = true;
        answer(Outcome.ALLOWED);

        assertEquals(2, port.asked.size());
        assertFalse(port.asked.get(1).quiet(), "설치를 누른 손이 기다린다");
        assertEquals(0, installer.sessions.size());
        answer(Outcome.ALLOWED);
        assertEquals(1, installer.sessions.size());
    }

    @Test
    void 시스템_설치_창에서_취소하면_나중에와_같다() {
        check();
        answer(Outcome.ALLOWED);
        updater.onInstallResult(null, new InstallResult(installer.last(), PackageInstaller.STATUS_FAILURE_ABORTED, null, null));
        check();

        assertEquals(1, installer.sessions.size());
        assertEquals(1, port.asked.size());
    }

    @Test
    void 설치가_실패하면_알리고_다음_확인에_다시_묻는다() {
        check();
        answer(Outcome.ALLOWED);
        updater.onInstallResult(null, new InstallResult(installer.last(), PackageInstaller.STATUS_FAILURE_STORAGE, null, null));
        assertEquals(List.of("저장 공간 부족"), port.failed);

        check();
        assertEquals(2, port.asked.size());
    }

    @Test
    void 시험용_종류에는_확인을_시켰을_때만_묻는다() throws UpdateFailure {
        start(true);
        check();
        assertEquals(0, port.asked.size());

        offer.wanted();
        check();
        assertEquals(1, port.asked.size());
    }

    @Test
    void 채널을_바꿔_받을_것이_없으면_묻던_것을_거둔다() throws UpdateFailure {
        check();
        source.latest = UpdaterTest.release(40);
        updater.channelChanged();
        runner.settle();

        assertNull(port.answer);
    }

    @Test
    void 명령이_설치를_시작하면_묻던_것을_거둔다() {
        check();
        updater.download(() -> { });
        runner.settle();
        updater.install();
        runner.settle();

        assertNull(port.answer);
        assertEquals(1, installer.sessions.size());
    }

    @Test
    void 긴_일이_도는_동안_설치를_누르면_받아만_두고_끝난_뒤에_다시_묻는다() {
        check();
        port.work = "Pocketop 백업 내보내기";
        answer(Outcome.ALLOWED);

        assertEquals(UpdateState.Phase.READY, updater.state().phase, "받아 둔다");
        assertEquals(0, installer.sessions.size());
        assertEquals(List.of("Pocketop 백업 내보내기 후 업데이트 설치 가능"), port.waits);
        check();   // 주기 확인
        offer.workChanged();   // 다른 까닭으로 알려도 아직 돈다
        assertEquals(1, port.waits.size(), "한 번만 알린다");
        assertEquals(1, port.asked.size());
        assertEquals(0, installer.sessions.size());

        port.work = null;
        port.open = true;   // 백업이 끝나며 데스크탑이 다시 떴다
        offer.workChanged();
        runner.settle();
        assertEquals(0, installer.sessions.size(), "저절로 깔지 않는다");
        assertEquals(2, port.asked.size());
        assertFalse(port.asked.get(1).quiet());
        assertTrue(port.asked.get(1).body().contains("모니터에서 연 프로그램이 닫힙니다"));

        answer(Outcome.ALLOWED);
        assertEquals(1, installer.sessions.size());
    }

    @Test
    void 기다리던_일이_확인이_도는_사이에_끝나도_다시_묻는다() {
        check();
        port.work = "우분투 설치";
        answer(Outcome.ALLOWED);
        updater.check();
        port.work = null;
        offer.workChanged();
        runner.settle();

        assertEquals(2, port.asked.size());
        assertEquals(0, installer.sessions.size());
    }

    @Test
    void 기다리는_설치가_없으면_긴_일이_끝나도_묻지_않는다() {
        check();
        answer(Outcome.DENIED);
        offer.workChanged();
        runner.settle();
        assertEquals(1, port.asked.size());
    }

    private static String listed(String tag, int code) {
        return "{\"tag_name\":\"" + tag + "\",\"prerelease\":" + tag.startsWith("build-") + ",\"body\":\"versionCode: " + code + "\",\"assets\":[{\"name\":\"pocketop-" + code
                + ".apk\",\"size\":1,\"browser_download_url\":\"https://github.com/someone/pocketop/releases/download/" + tag + "/pocketop-" + code + ".apk\"}]}";
    }

    /** 폰의 조건 그대로 (#28): 개발판이 깔린 폰에 새 build-N 이 나온다 → 알림 → 설치 → 판이 오른 뒤에는 묻지 않는다 */
    @Test
    void 개발판_채널은_새_build_N_을_묻고_깐_뒤에는_조용하다() throws UpdateFailure {
        String before = listed("v0.2.0", 48) + "," + listed("build-41", 41);
        source.latest = Release.pick("[" + before + "]", Channel.DEV);
        check();
        assertEquals(0, port.asked.size(), "깔린 것이 가장 새 개발판이다. 번호가 더 큰 안정판은 다른 채널의 것이다");

        source.latest = Release.pick("[" + listed("build-52", 52) + "," + before + "]", Channel.DEV);
        check();   // 다음 주기 확인
        assertEquals(1, port.asked.size());
        answer(Outcome.ALLOWED);
        assertEquals(1, installer.sessions.size());
        assertTrue(source.apks.contains(52));

        // 덮어 깔려 앱이 새로 떴다
        installer.installed = new Installed(52, false);
        updater = new Updater(source, installer, runner);
        offer = new UpdateOffer(updater, port);
        check();
        assertEquals(1, port.asked.size());
        assertEquals(UpdateState.Phase.LATEST, updater.state().phase);
    }

    // ---- 깔면 지금 우분투를 쓰지 못하는 판 ----

    /** 디스크의 꼴이 3 인 우분투를 쓰는 avf 판 */
    private void oldDisk(int oldestOfNew) throws UpdateFailure {
        Updater.only(Channel.AVF, oldest -> 3 < oldest);
        source.latest = Release.parse(listed("avf-7", 42).replace("versionCode: 42", "versionCode: 42\\noldestDisk: " + oldestOfNew).replace("pocketop-42", "pocketop-avf-7"), Channel.AVF);
    }

    @AfterEach
    void back() { Updater.only(null, oldest -> false); }

    @Test
    void 우분투를_쓰지_못하게_되는_판은_백업부터_말하고_종료_때_깔지_않는다() throws UpdateFailure {
        oldDisk(4);
        port.open = true;
        check();

        assertTrue(port.asked.get(0).body().startsWith("이 버전은 지금 우분투를 사용할 수 없습니다"), port.asked.get(0).body());
        assertTrue(port.asked.get(0).body().contains("백업"));
        assertNull(port.asked.get(0).no(), "'나중에(종료 때)' 가 아니다");
        answer(Outcome.DENIED);
        assertFalse(offer.readyAtQuit());
        assertEquals(Set.of(), source.apks, "사람이 고르기 전에는 받지도 않는다");
        assertEquals(UpdateState.Phase.AVAILABLE, updater.state().phase);
    }

    @Test
    void 알고_고르면_깔린다() throws UpdateFailure {
        oldDisk(4);
        check();
        answer(Outcome.ALLOWED);

        assertEquals(1, installer.sessions.size());
    }

    @Test
    void 디스크를_이어_쓰는_판은_여느_업데이트와_같다() throws UpdateFailure {
        oldDisk(3);
        port.open = true;
        check();

        assertFalse(port.asked.get(0).body().contains("백업"));
        answer(Outcome.DENIED);
        assertTrue(offer.readyAtQuit());
    }
}
