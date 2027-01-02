package io.github.gjaku1031.pocketop.screen.phone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 폰 화면 상태 모으기 (#485): 원천마다 읽기 + 바뀜 구독, 바깥엔 묶음과 '바뀌었다' 알림 */
class PhoneScreenGatherTest {
    /** 가짜 원천: 읽은 횟수와 붙은 듣는 쪽을 센다. set 하면 붙은 쪽에 알린다 */
    static final class Fake<T> implements PhoneScreenGather.Source<T> {
        T value;
        int reads;
        final List<Runnable> watchers = new ArrayList<>();

        Fake(T value) { this.value = value; }

        @Override public T read() { reads++; return value; }

        @Override public Runnable watch(Runnable changed) {
            watchers.add(changed);
            return () -> watchers.remove(changed);
        }

        void set(T v) {
            value = v;
            for (Runnable r : new ArrayList<>(watchers)) r.run();
        }
    }

    private final Fake<Boolean> commandWaiting = new Fake<>(false);
    private final Fake<PhoneScreenGather.Guest> guest = new Fake<>(new PhoneScreenGather.Guest(PhoneHeadline.Guest.OK, true));
    private final Fake<PhoneScreenGather.Pacer> pacer = new Fake<>(new PhoneScreenGather.Pacer(PacesetterStatus.APPLIED, false, false));
    private final Fake<PhoneScreenGather.Capture> capture = new Fake<>(new PhoneScreenGather.Capture(true, true));
    private final Fake<PhoneScreenGather.Moonlight> moonlight = new Fake<>(new PhoneScreenGather.Moonlight("PC 없음", false, false, false));
    private final Fake<io.github.gjaku1031.pocketop.media.MediaInUse.Snapshot> media = new Fake<>(io.github.gjaku1031.pocketop.media.MediaInUse.Snapshot.NONE);
    private final Fake<Object> toasts = new Fake<>(null);
    private final Fake<MonitorApp> app = new Fake<>(MonitorApp.DESKTOP);
    private final Fake<String> desktopTrouble = new Fake<>(null);
    private final Fake<PhoneScreenGather.Settings> settings = new Fake<>(new PhoneScreenGather.Settings("builtin", "front", "landscape", 120, "", "", true));
    private final Fake<PhoneScreenGather.Audio> audio = new Fake<>(new PhoneScreenGather.Audio("auto", null, List.of()));
    private final Fake<List<io.github.gjaku1031.pocketop.media.MicChoice.Entry>> mics = new Fake<>(List.of());
    private final Fake<List<io.github.gjaku1031.pocketop.camera.CameraList.Entry>> cams = new Fake<>(List.of());
    private final Fake<PhoneScreenGather.Display> display = new Fake<>(null);
    private final Fake<Double> hz = new Fake<>(0.0);
    private final Fake<Boolean> cable = new Fake<>(false);
    private final Fake<Integer> heldHz = new Fake<>(0);
    private final Fake<PhoneScreenGather.DesktopLimit> limit = new Fake<>(PhoneScreenGather.DesktopLimit.OPEN);
    private final Fake<NoticeBoard> notices = new Fake<>(NoticeBoard.NONE);
    private final Fake<PhoneScreenGather.Mine> mine = new Fake<>(PhoneScreenGather.Mine.NONE);
    private final Fake<SettingsPage.Values> settingsPage = new Fake<>(SettingsPage.Values.NONE);
    private final List<Fake<?>> all = List.of(commandWaiting, guest, pacer, capture, moonlight, media, toasts, app, desktopTrouble, settings, audio, mics, cams, display, hz, cable, heldHz, limit, notices, mine, settingsPage);

    private PhoneScreenTiles.Page page = PhoneScreenTiles.Page.HOME;
    /** 메인 스레드로 넘긴 일 (시험이 돌린다) */
    private final List<Runnable> posted = new ArrayList<>();
    private int changes;

    private PhoneScreenGather gather() {
        PhoneScreenGather.Sources s = new PhoneScreenGather.Sources(commandWaiting, guest, pacer, capture, moonlight, media, toasts, app, desktopTrouble, settings,
                audio, mics, cams, display, hz, cable, heldHz, limit, notices, mine, settingsPage);
        return new PhoneScreenGather(s, () -> page, posted::add);
    }

    /** 메인 스레드에 쌓인 일을 돌린다 */
    private void runMain() {
        while (!posted.isEmpty()) posted.remove(0).run();
    }

    @Test void 설정_값은_설정_페이지가_보일_때만_읽는다() {
        assertNull(gather().state().settings);
        page = PhoneScreenTiles.Page.SETTINGS;
        PhoneScreenState s = gather().state();
        assertEquals(SettingsPage.Values.NONE.monitor(s.monitor), s.settings, "모니터 요약은 묶음의 것");
    }

    @Test void 설정_화면을_연_채_모니터를_뺐다_꽂으면_값이_따라_바뀐다() {
        page = PhoneScreenTiles.Page.SETTINGS;
        PhoneScreenGather g = gather();
        List<Double> drawn = new ArrayList<>();
        g.start(() -> drawn.add(g.state().settings.monitor().connected() ? g.state().settings.monitor().hz() : -1));
        display.set(new PhoneScreenGather.Display("DELL", 2560, 1440, List.of(60, 120)));
        runMain();
        hz.set(120.0);
        runMain();
        display.set(null);
        runMain();
        assertEquals(List.of(-1.0, 0.0, 120.0, -1.0), drawn);
    }

    @Test void 읽을_값이_없는_원천은_바뀜만_알린다() {
        // 머리줄 module 의 잠깐 알림: 값은 그리는 쪽이 머리줄 module 에서 읽고, 모으기는 바뀜만 듣는다
        List<Runnable> watchers = new ArrayList<>();
        PhoneScreenGather.Source<Void> s = PhoneScreenGather.watchOnly(c -> { watchers.add(c); return () -> watchers.remove(c); });
        assertNull(s.read());
        Runnable off = s.watch(() -> changes++);
        watchers.get(0).run();
        assertEquals(1, changes);
        off.run();
        assertTrue(watchers.isEmpty(), "떼면 듣는 쪽에서 빠진다");
    }

    @Test void 원천이_바뀌면_바뀜_알림_한_번() {
        PhoneScreenGather g = gather();
        g.start(() -> changes++);
        changes = 0;
        capture.set(new PhoneScreenGather.Capture(false, true));
        runMain();
        assertEquals(1, changes);
        assertEquals(false, g.state().mouse, "다시 모은 묶음은 새 값");
    }

    @Test void 구독은_보일_때만_다시_보이면_한_번_알린다() {
        PhoneScreenGather g = gather();
        for (Fake<?> f : all) assertEquals(0, f.watchers.size(), "보이기 전엔 붙지 않는다");
        g.start(() -> changes++);
        assertEquals(1, changes, "다시 보일 때 한 번 (안 보이는 동안 바뀐 것을 바로)");
        for (Fake<?> f : all) assertEquals(1, f.watchers.size());
        g.stop();
        for (Fake<?> f : all) assertEquals(0, f.watchers.size(), "안 보이면 모두 뗀다");
        commandWaiting.set(true);
        g.monitorProblem("외부 모니터 없음");
        runMain();
        assertEquals(1, changes, "안 보이는 동안은 알리지 않는다");
        assertEquals("외부 모니터 없음", g.state().monitor.problem(), "Activity 가 알린 값은 남는다");
        g.start(() -> changes++);
        assertEquals(2, changes);
    }

    @Test void 몰려와도_메인_스레드에서_한_번() {
        PhoneScreenGather g = gather();
        g.start(() -> changes++);
        changes = 0;
        commandWaiting.set(true);
        media.set(io.github.gjaku1031.pocketop.media.MediaInUse.Snapshot.NONE);
        toasts.set(null);
        assertEquals(0, changes, "메인 스레드로 넘긴 뒤에 알린다 (바뀜은 아무 스레드에서나 온다)");
        assertEquals(1, posted.size(), "넘긴 알림이 돌기 전에는 더 넘기지 않는다");
        runMain();
        assertEquals(1, changes);
        limit.set(new PhoneScreenGather.DesktopLimit(io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit.Gate.UNCONFIRMED, false));
        runMain();
        assertEquals(2, changes, "돈 뒤에 다시 바뀌면 또 알린다");
    }

    @Test void 우분투_상태는_한_번_모을_때_한_번_장치_목록은_그_페이지에서만() {
        PhoneScreenGather g = gather();
        g.state();
        assertEquals(1, guest.reads, "GuestState.read 는 파일을 읽는다: 머리줄과 데스크탑 타일이 같이 쓴다");
        assertEquals(0, mics.reads);
        assertEquals(0, cams.reads, "카메라 목록은 Camera2 를 묻는다");
        assertNull(g.state().cams);
        page = PhoneScreenTiles.Page.CAMERA;
        assertEquals(List.of(), g.state().cams);
        assertEquals(1, cams.reads);
        assertEquals(0, mics.reads);
        page = PhoneScreenTiles.Page.MIC;
        g.state();
        assertEquals(1, mics.reads);
    }

    @Test void 머리줄만_읽을_때는_장치_목록과_모니터를_읽지_않는다() {
        // 디버그 gui headline 의 답이 마이크·카메라 페이지에서 Camera2 까지 묻던 것 (구조 점검 12-09 의심)
        page = PhoneScreenTiles.Page.CAMERA;
        pacer.set(new PhoneScreenGather.Pacer(PacesetterStatus.APPLIED, true, true));
        capture.set(new PhoneScreenGather.Capture(true, false));
        PhoneHeadline.State h = gather().headline();
        assertEquals(0, cams.reads);
        assertEquals(0, display.reads);
        assertTrue(h.keyboardOff);
        assertTrue(h.pacerMisses);
        assertTrue(h.pairingLost);
    }

    @Test void 모니터_요약은_모니터_도는_주사율_고른_값_상태_글로() {
        PhoneScreenGather g = gather();
        g.monitorProblem("모니터 깨어나는 중");
        assertEquals(new MonitorSummary(null, 0, 0, 0, List.of(), 120, "모니터 깨어나는 중"), g.state().monitor);
        display.set(new PhoneScreenGather.Display("DELL S2725DC", 2560, 1440, List.of(60, 120)));
        hz.set(119.998);
        settings.set(new PhoneScreenGather.Settings("builtin", "front", "landscape", 60, "", "", true));
        g.monitorProblem(null);
        assertEquals(new MonitorSummary("DELL S2725DC", 2560, 1440, 119.998, List.of(60, 120), 60, null), g.monitor());
        assertEquals(g.monitor(), g.state().monitor, "묶음과 같은 요약 (주사율 창도 묶음을 거친다)");
    }

    @Test void 꽂힌_것이_보인다는_값은_모니터가_없을_때만_담는다() {
        PhoneScreenGather g = gather();
        g.start(() -> changes++);
        changes = 0;
        cable.set(true);
        runMain();
        assertEquals(1, changes);
        assertTrue(g.state().monitor.plugged());
        display.set(new PhoneScreenGather.Display("DELL", 2560, 1440, List.of(60)));
        assertEquals(false, g.state().monitor.plugged());
    }

    @Test void 소리_출력은_원천의_고른_것_지금_나가는_곳_장치() {
        audio.set(new PhoneScreenGather.Audio("9:HDMI", "외장 모니터 (HDMI)",
                List.of(new PhoneScreenState.Output("9:HDMI", "외장 모니터 (HDMI)"), new PhoneScreenState.Output("2:", "폰 스피커"))));
        PhoneScreenState s = gather().state();
        assertEquals("9:HDMI", s.audioTarget);
        assertEquals("외장 모니터 (HDMI)", s.audioNow);
        assertEquals(3, s.audioRows().size(), "자동 + 장치 둘");
    }

    @Test void Activity_가_알리면_한_번() {
        PhoneScreenGather g = gather();
        g.start(() -> changes++);
        changes = 0;
        g.audioTargetChanged();
        runMain();
        g.resumed();
        runMain();
        g.monitorProblem("모니터 분리됨 (세션 유지)");
        runMain();
        assertEquals(3, changes);
    }

    @Test void 가짜_머리줄은_묶음의_머리줄만_바꿔_끼운다() {
        PhoneScreenGather g = gather();
        g.start(() -> changes++);
        changes = 0;
        guest.set(new PhoneScreenGather.Guest(PhoneHeadline.Guest.OK, false));
        runMain();
        changes = 0;
        PhoneHeadline.State f = PhoneHeadline.State.fake("ubuntu");
        g.fakeHeadline(f);
        runMain();
        assertEquals(1, changes);
        assertEquals(f, g.headline());
        assertEquals(f, g.state().headline);
        assertTrue(g.state().desktopInstalled, "가짜 세상에서는 데스크탑이 깔려 있다고 본다 (우분투 없음 여부는 가짜 머리줄이)");
        g.fakeHeadline(null);
        assertEquals(PhoneHeadline.Guest.OK, g.headline().guest, "진짜로 돌아간다");
    }
}
