package io.github.gjaku1031.pocketop.screen.phone;

import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.view.Display;

import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.BuildConfig;
import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.screen.phone.PhoneScreenGather.Source;
import io.github.gjaku1031.pocketop.favourite.Favourites;
import io.github.gjaku1031.pocketop.gui.AudioOut;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed;
import io.github.gjaku1031.pocketop.pacesetter.MonitorFeed;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter;
import io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging;
import io.github.gjaku1031.pocketop.screen.monitor.MonitorShow;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage;
import io.github.gjaku1031.pocketop.screen.settings.UbuntuInfo;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.HomeSlots;
import io.github.gjaku1031.pocketop.settings.SettingEffects;
import io.github.gjaku1031.pocketop.settings.TermTheme;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 폰 화면 상태 모으기({@link PhoneScreenGather})의 안드로이드 쪽 원천: 원천마다 지금 값 읽기와 바뀜 구독을 짝으로 둔다.
 * 예전엔 읽기는 PhoneScreen 한 메서드, 다시 그리는 계기는 PhoneScreen 의 시작과 PocketopActivity 열 곳에 갈라져 있어, 낱값 하나에 세 곳을 알아야 했다.
 */
final class AndroidPhoneScreenSources {
    private AndroidPhoneScreenSources() { }

    private static <T> Source<T> source(Supplier<T> read, Function<Runnable, Runnable> watch) {
        return new Source<T>() {
            @Override public T read() { return read.get(); }
            @Override public Runnable watch(Runnable changed) { return watch.apply(changed); }
        };
    }

    /** 이 Activity 의 원천. h = 메인 스레드 Handler (오디오 장치·설정 관찰자가 거기로 받는다) */
    static PhoneScreenGather.Sources of(PocketopActivity act, Session session, Handler h, Supplier<PhoneScreenTiles.Page> page) {
        MonitorPacesetter pacer = MonitorPacesetter.of(act);
        io.github.gjaku1031.pocketop.favourite.FavouriteRuns favourites = io.github.gjaku1031.pocketop.favourite.AndroidFavouritePort.runs(act);
        AudioManager am = (AudioManager) act.getSystemService(android.content.Context.AUDIO_SERVICE);
        return new PhoneScreenGather.Sources(
                // 명령이 사람 답을 기다리는지: 폰 모달의 허용·입력
                source(() -> io.github.gjaku1031.pocketop.command.CommandStatus.waiting() != null, c -> {
                    io.github.gjaku1031.pocketop.command.CommandStatus.addObserver(c);
                    return () -> io.github.gjaku1031.pocketop.command.CommandStatus.removeObserver(c);
                }),
                // 우분투 상태는 파일을 읽는다. 설치 일이 시작되고 끝날 때, rootfs 가 들어갈 때 알린다
                source(() -> {
                    io.github.gjaku1031.pocketop.guest.GuestState g = io.github.gjaku1031.pocketop.guest.GuestState.read();
                    io.github.gjaku1031.pocketop.guest.UbuntuSetup gi = io.github.gjaku1031.pocketop.guest.UbuntuSetup.get(act);
                    PhoneScreenGather.Wine wine = gi.wineFinishing() ? PhoneScreenGather.Wine.PREPARING
                            : gi.wineFinishNeeded() ? PhoneScreenGather.Wine.FAILED : PhoneScreenGather.Wine.NONE;
                    return new PhoneScreenGather.Guest(PhoneHeadline.Guest.of(g, gi.running(), gi.impossible()), g.desktopUsable(), wine, gi.cut(), gi.walk());
                }, c -> {
                    io.github.gjaku1031.pocketop.guest.UbuntuSetup install = io.github.gjaku1031.pocketop.guest.UbuntuSetup.get(act);
                    io.github.gjaku1031.pocketop.guest.UbuntuSetup.Listener l = install.onGuestChanged(c);
                    io.github.gjaku1031.pocketop.guest.UbuntuSetup.Listener step = install.onWalkChanged(c);
                    install.addListener(l);
                    install.addListener(step);
                    return () -> { install.removeListener(l); install.removeListener(step); };
                }),
                // 기준 화면. '모니터를 놓침' 은 모니터를 꽂고 빼는 것으로도 바뀐다: 그 바뀜은 모니터 원천이 알린다 (같은 바뀜을 두 번 알리지 않게)
                source(() -> new PhoneScreenGather.Pacer(pacer.status(), pacer.missesMonitor(), pacer.pairingLost()), c -> {
                    pacer.addObserver(c);
                    return () -> pacer.removeObserver(c);
                }),
                source(() -> new PhoneScreenGather.Capture(act.capture.mouse(), act.capture.keyboard()), c -> {
                    act.capture.addObserver(c);
                    return () -> act.capture.removeObserver(c);
                }),
                source(() -> new PhoneScreenGather.Moonlight(session.moonlight().label(), session.moonlight().wifiNapping(),
                        session.moonlight().napMobileData(), session.moonlight().vpnLosing()), c -> {
                    io.github.gjaku1031.pocketop.moonlight.MoonlightStream m = session.moonlight();
                    m.addListener(c);
                    return () -> m.removeListener(c);
                }),
                // 카메라·마이크 사용 중
                source(MediaInUse::now, c -> {
                    MediaInUse.addObserver(c);
                    return () -> MediaInUse.removeObserver(c);
                }),
                // 머리줄 module 의 잠깐 알림·진행 글: 값은 그릴 때 머리줄 module 에서 읽는다
                PhoneScreenGather.watchOnly(c -> {
                    session.headline().addObserver(c);
                    return () -> session.headline().removeObserver(c);
                }),
                source(session::monitorApp, c -> {
                    session.apps().addObserver(c);
                    return () -> session.apps().removeObserver(c);
                }),
                // 바뀜은 위의 모니터 앱 원천이 같이 알린다 (MonitorApps.noticeChanged)
                PhoneScreenGather.readOnly(() -> session.apps().desktopFailed()),
                // 설정 반영 표를 거친 바뀜 (명령·폰 타일·디버그·폰 터미널의 Ctrl +/− 글자 크기). 키와 상관없이 다시 그린다
                source(() -> {
                    boolean side = act.settings.sideColumn();
                    return new PhoneScreenGather.Settings(act.settings.micDevice(), act.settings.camera(),
                            act.settings.getString(PocketopSettings.CAMERA_ORIENTATION),
                            io.github.gjaku1031.pocketop.capability.Capabilities.of(act).unsupported(PocketopSettings.needs(PocketopSettings.MONITOR_HZ)) == null ? act.settings.monitorHz() : 0,
                            act.settings.tiles(HomeSlots.Area.HOME.when(side)), act.settings.tiles(HomeSlots.Area.DESKTOP.when(side)), side);
                }, c -> {
                    Consumer<String> o = key -> c.run();
                    SettingEffects.of(act).addObserver(o);
                    return () -> SettingEffects.of(act).removeObserver(o);
                }),
                // 소리 출력: 장치가 붙거나 빠지면 (블루투스 이어폰 등). 붙일 때 안드로이드가 지금 장치로 한 번 부르는 것도 바뀜이다.
                // 고른 출력(act.audioTarget)이 바뀌는 것은 Activity 가 알린다 (PhoneScreenGather.audioTargetChanged)
                source(() -> audio(am, act.audioTarget), c -> {
                    android.media.AudioDeviceCallback cb = new android.media.AudioDeviceCallback() {
                        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) { c.run(); }
                        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { c.run(); }
                    };
                    am.registerAudioDeviceCallback(cb, h);
                    return () -> am.unregisterAudioDeviceCallback(cb);
                }),
                PhoneScreenGather.readOnly(() -> io.github.gjaku1031.pocketop.media.Mic.entries(act)),
                PhoneScreenGather.readOnly(() -> io.github.gjaku1031.pocketop.camera.CameraChoice.entries(act)),
                // 모니터: 꽂고 빼기·깨어남. 머리줄의 '기준 화면이 모니터가 아님' 도 이것으로 바뀐다
                source(() -> display(MonitorFeed.of(act).display()), c -> {
                    io.github.gjaku1031.pocketop.pacesetter.Monitor m = MonitorFeed.of(act).monitor();
                    m.listen(c);
                    return () -> m.unlisten(c);
                }),
                // 도는 주사율. 아무 스레드에서나 온다. 곧 잴 것이면 모른다고 한다: 꽂은 직후의 값은 잰 것이 아니라 Display 의
                // 모드(60, F-39)라, 144Hz 로 붙은 모니터에 '다시 꽂으면 144Hz' 가 스친다
                source(() -> {
                    io.github.gjaku1031.pocketop.pacesetter.ActualRefresh r = ActualRefreshFeed.of(act);
                    return r.coming() ? 0.0 : r.hz();
                }, c -> {
                    io.github.gjaku1031.pocketop.pacesetter.ActualRefresh r = ActualRefreshFeed.of(act);
                    r.listen(c);
                    return () -> r.unlisten(c);
                }),
                new Cable(act, h),
                // 모니터가 목표 주사율을 버티지 못해 상주가 물러난 것 (ADR-0075). 아무 스레드에서나 온다
                source(() -> io.github.gjaku1031.pocketop.connectrace.ConnectRace.of(act).heldBack().goalHz(), c -> {
                    io.github.gjaku1031.pocketop.connectrace.ConnectRace race = io.github.gjaku1031.pocketop.connectrace.ConnectRace.of(act);
                    race.addHeldObserver(c);
                    return () -> race.removeHeldObserver(c);
                }),
                // 자식 프로세스 한도 (데스크탑 타일): 무선 디버깅이 켜져 있으면 꽂을 때 풀리므로 열린 것으로 본다 (모르면 막지 않는다, ADR-0076). 무선 디버깅은 타일·개발자 옵션·
                // 시스템 어느 쪽이 바꿔도, 한도 설정은 앱·셸이 써도 알린다. 개발자 옵션 스위치(시스템 속성)는 들을 길이 없어 다른 바뀜 때 다시 읽는다.
                // 쓰기 설정의 바뀜은 위 설정 원천이 알린다
                source(() -> new PhoneScreenGather.DesktopLimit(io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit.gate(
                        io.github.gjaku1031.pocketop.childlimit.ChildProcessLimitKeeper.of(act).status(), PocketopSettings.wirelessUse(act) && WirelessDebugging.known(act) != io.github.gjaku1031.pocketop.pacesetter.Known.OFF),
                        io.github.gjaku1031.pocketop.capability.Api.android14()), c -> {
                    android.database.ContentObserver o = new android.database.ContentObserver(h) {
                        @Override public void onChange(boolean self) { c.run(); }
                    };
                    Runnable un = watchFlags(act, c);
                    act.getContentResolver().registerContentObserver(android.provider.Settings.Global.getUriFor(io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit.SETTING), false, o);
                    return () -> { un.run(); act.getContentResolver().unregisterContentObserver(o); };
                }),
                source(() -> NoticeBoard.of(AndroidNotices.of(act).notices), c -> {
                    AndroidNotices.of(act).notices.addObserver(c);
                    return () -> AndroidNotices.of(act).notices.removeObserver(c);
                }),
                // 즐겨찾기 타일. 목록의 바뀜은 위 설정 원천이, PC 의 바뀜은 위 문라이트 원천이, 폰 화면의 상태는 폰 화면 끄기가 알린다
                source(() -> new PhoneScreenGather.Mine(Favourites.of(act.settings.favourites()), favourites.state(), FavouriteDesk.pcs(session), PhoneDarkWords.tile(act)), c -> {
                    favourites.addObserver(c);
                    io.github.gjaku1031.pocketop.phonescreen.PhoneDarkFeed.of(act).addObserver(c);
                    return () -> {
                        favourites.removeObserver(c);
                        io.github.gjaku1031.pocketop.phonescreen.PhoneDarkFeed.of(act).removeObserver(c);
                    };
                }),
                // 설정 페이지. 저장된 값의 바뀜은 위 설정 원천이, 기준 화면은 위 기준 화면 원천이 알린다: 여기는 저장하지 않는 건너뛰기와 우분투 일, 업데이트 상태와 토큰
                source(() -> settingsPage(act), c -> {
                    io.github.gjaku1031.pocketop.update.Updater updates = io.github.gjaku1031.pocketop.update.Updater.get(act);
                    AndroidNotices.of(act).skip.addObserver(c);
                    updates.addObserver(c);
                    UbuntuInfo.of(act).addObserver(c);
                    io.github.gjaku1031.pocketop.appstop.DesktopOnly only = io.github.gjaku1031.pocketop.appstop.DesktopOnly.get();
                    if (only != null) only.addObserver(c);
                    io.github.gjaku1031.pocketop.cpulimit.CpuChoice cpu = io.github.gjaku1031.pocketop.cpulimit.CpuChoice.get();
                    if (cpu != null) cpu.addObserver(c);
                    io.github.gjaku1031.pocketop.guest.UbuntuSetup install = io.github.gjaku1031.pocketop.guest.UbuntuSetup.get(act);
                    io.github.gjaku1031.pocketop.guest.UbuntuSetup.Listener l = slow(h, () -> {
                        // 가상 머신 판의 진행은 설정 페이지에만 글로 보인다. 홈의 걸음은 위의 우분투 원천이 알린다: 받는 동안 내내 폰 화면을 다시 그리지 않게
                        if (!install.inVm() || !install.running() || page.get() == PhoneScreenTiles.Page.SETTINGS) c.run();
                    });
                    install.addListener(l);
                    io.github.gjaku1031.pocketop.shellinput.ShellInput input = io.github.gjaku1031.pocketop.shellinput.ShellInput.of(act);
                    input.watchNotice(c);
                    // 무선 디버깅 줄: 폰 설정·빠른 타일에서 바꾼 무선 디버깅과 USB 디버깅을 바로 비춘다 (USB 디버깅이 꺼져 있으면 스스로 끄기가 쉰다)
                    Runnable adb = watchFlags(act, c);
                    return () -> {
                        adb.run();
                        input.unwatchNotice(c);
                        AndroidNotices.of(act).skip.removeObserver(c);
                        updates.removeObserver(c);
                        UbuntuInfo.of(act).removeObserver(c);
                        if (only != null) only.removeObserver(c);
                        if (cpu != null) cpu.removeObserver(c);
                        install.removeListener(l);
                    };
                }));
    }

    /** 무선·USB 디버깅이 바뀌거나, 가려진 값을 앱이 새로 알게 될 때 c. 돌려준 것을 부르면 그만 듣는다 */
    private static Runnable watchFlags(PocketopActivity act, Runnable c) {
        io.github.gjaku1031.pocketop.pacesetter.DebugFlags flags = io.github.gjaku1031.pocketop.pacesetter.DebugFlags.of(act);
        flags.watch(io.github.gjaku1031.pocketop.pacesetter.DebugFlag.WIRELESS, c);
        flags.watch(io.github.gjaku1031.pocketop.pacesetter.DebugFlag.USB, c);
        flags.onTold(c);
        return () -> {
            flags.unwatch(io.github.gjaku1031.pocketop.pacesetter.DebugFlag.WIRELESS, c);
            flags.unwatch(io.github.gjaku1031.pocketop.pacesetter.DebugFlag.USB, c);
            flags.offTold(c);
        };
    }

    /** 꽂힌 것은 보이는데 모니터가 없는지. 폰 화면이 보이는 동안만 센다 */
    private static final class Cable implements Source<Boolean> {
        private final PocketopActivity act;
        private final MonitorShow.Timer timer;
        /** 안 보이는 동안에는 null */
        private CableHelp help;

        Cable(PocketopActivity act, Handler h) {
            this.act = act;
            timer = new MonitorShow.Timer() {
                @Override public void post(Runnable r, long ms) { h.postDelayed(r, ms); }
                @Override public void remove(Runnable r) { h.removeCallbacks(r); }
            };
        }

        @Override public Boolean read() { return help != null && help.late(); }

        @Override public Runnable watch(Runnable changed) {
            io.github.gjaku1031.pocketop.pacesetter.Monitor m = MonitorFeed.of(act).monitor();
            CableHelp now = help = new CableHelp(timer, changed);
            boolean[] plugged = {false};
            Runnable look = () -> now.seen(m.connected(), plugged[0]);
            Runnable unplug = UsbPlug.watch(act, p -> { plugged[0] = p; look.run(); });
            m.listen(look);
            return () -> {
                unplug.run();
                m.unlisten(look);
                now.stop();
                help = null;
            };
        }
    }

    /** 설치의 진행은 받는 바이트와 로그 줄마다 온다: 반 초에 한 번만 */
    private static io.github.gjaku1031.pocketop.guest.UbuntuSetup.Listener slow(Handler h, Runnable c) {
        java.util.concurrent.atomic.AtomicBoolean waiting = new java.util.concurrent.atomic.AtomicBoolean();
        return () -> {
            if (waiting.compareAndSet(false, true)) h.postDelayed(() -> { waiting.set(false); c.run(); }, 500);
        };
    }

    /** 설정 페이지가 읽는 값. 아무 스레드에서나 */
    static SettingsPage.Values settingsPage(PocketopActivity act) {
        List<TermTheme> themes = TermTheme.BUILT_IN;
        io.github.gjaku1031.pocketop.notice.UnlockSkip skip = AndroidNotices.of(act).skip;
        return new SettingsPage.Values(act.getSharedPreferences("pocketop", android.content.Context.MODE_PRIVATE).getAll(), themes,
                skip.devBuild(), skip.on(), BuildConfig.VERSION_NAME, io.github.gjaku1031.pocketop.update.Updater.get(act).line(),
                new SettingsPage.Connection(WirelessDebugging.known(act), io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.of(act).pairing(),
                        io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.of(act).status(),
                        io.github.gjaku1031.pocketop.shellinput.ShellInput.of(act).failure(),
                        act.clips == null ? null : act.clips.awayState().why(new PocketopSettings(act).monitorHz()),
                        io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.of(act).keepsOff(),
                        io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.of(act).usbBlocks(),
                        io.github.gjaku1031.pocketop.pacesetter.DebugFlags.of(act).known(io.github.gjaku1031.pocketop.pacesetter.DebugFlag.USB),
                        io.github.gjaku1031.pocketop.phonefiles.PhoneFiles.state(act)),
                UbuntuInfo.of(act).read());
    }

    /** 소리 출력: 고른 것, 지금 실제로 나가는 곳 ({@link AudioOut#resolve}), 고를 출력 장치 (같은 열쇠는 하나만) */
    private static PhoneScreenGather.Audio audio(AudioManager am, String target) {
        AudioDeviceInfo cur = AudioOut.resolve(am, target);
        List<PhoneScreenState.Output> outputs = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (!AudioOut.usable(d)) continue;
            String k = AudioOut.key(d);
            if (seen.add(k)) outputs.add(new PhoneScreenState.Output(k, AudioOut.label(d)));
        }
        return new PhoneScreenGather.Audio(target, cur == null ? null : AudioOut.label(cur), outputs);
    }

    /** 모니터 Display → 이름·해상도·걸 수 있는 주사율. 모니터가 없으면 null */
    private static PhoneScreenGather.Display display(Display d) {
        if (d == null) return null;
        Display.Mode cur = d.getMode();
        // 주사율 칸은 도는 주사율 (도는 주사율 원천): Display 모드 값은 경주로 120Hz 에 붙은 모니터를 60Hz 로 알린다 (F-39)
        return new PhoneScreenGather.Display(d.getName(), cur.getPhysicalWidth(), cur.getPhysicalHeight(), MonitorFeed.rates(d));
    }
}
