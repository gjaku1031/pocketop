package io.github.gjaku1031.pocketop.screen.phone;

import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.camera.CameraList;
import io.github.gjaku1031.pocketop.favourite.FavouriteRuns;
import io.github.gjaku1031.pocketop.favourite.Favourites;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.media.MicChoice;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 폰 화면 상태 모으기 (용어집 '폰 화면 상태 묶음'): 원천마다 '지금 값 읽기 + 바뀜 구독' 을 쌍({@link Source})으로 쥐고,
 * 바깥에는 묶음({@link #state})과 '바뀌었다' 알림({@link #start} 의 changed)만 낸다. 새 낱값은 원천 하나와 여기 한 줄로 끝난다.
 * <ul>
 * <li>구독은 폰 화면이 보일 때만 ({@link #start}·{@link #stop}). 다시 보일 때 한 번 알린다 (안 보이는 동안 바뀐 것을 바로).</li>
 * <li>바뀜은 아무 스레드에서나 온다: 메인 스레드로 넘겨 알리고, 넘긴 알림이 아직 돌지 않았으면 더 넘기지 않는다 (몰려와도 한 번).</li>
 * <li>Activity 가 쥔 값 셋은 Activity 가 알린다: 모니터 상태 글({@link #monitorProblem}, 값은 여기 둔다), 소리 출력 고름
 *     ({@link #audioTargetChanged}), 화면 돌아옴({@link #resumed}).</li>
 * <li>우분투 상태({@code GuestState.read}, 파일 읽기)는 한 번 모을 때 한 번. 마이크·카메라 장치 목록은 그 페이지가 보일 때만 읽는다
 *     (카메라 목록은 Camera2 를 묻는다).</li>
 * <li>디버그 가짜 머리줄({@link #fakeHeadline})은 묶음의 머리줄만 바꿔 끼운다.</li>
 * </ul>
 * 지금 페이지는 {@link PhoneScreenTiles} 가 쥐고 여기는 읽기만 한다. 안드로이드 쪽 원천은 {@link AndroidPhoneScreenSources}.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class PhoneScreenGather {
    /**
     * 원천 하나: 지금 값 읽기와 바뀜 구독의 쌍. {@link #watch} 는 바뀌면 changed 를 부르게 붙이고(아무 스레드) 떼는 일을 돌려준다.
     * 바뀜을 알릴 길이 없는 원천(우분투 상태·장치 목록)은 붙이지 않는다: 다른 계기·다시 보일 때 같이 읽힌다
     */
    interface Source<T> {
        T read();
        Runnable watch(Runnable changed);
    }

    /** 바뀜을 알릴 길이 없는 원천 */
    static <T> Source<T> readOnly(Supplier<T> read) {
        return new Source<T>() {
            @Override public T read() { return read.get(); }
            @Override public Runnable watch(Runnable changed) { return () -> { }; }
        };
    }

    /** 읽을 값 없이 바뀜만 알리는 원천 (값은 그리는 쪽이 따로 읽는다: 머리줄 module 의 잠깐 알림). read 는 null */
    static Source<Void> watchOnly(Function<Runnable, Runnable> watch) {
        return new Source<Void>() {
            @Override public Void read() { return null; }
            @Override public Runnable watch(Runnable changed) { return watch.apply(changed); }
        };
    }

    /** Windows 프로그램 준비 (앞 판에서 켠 Wine 마저 깔기, {@code UbuntuSetup.Job#WINE_FINISH}): 데스크탑 타일의 부제 */
    enum Wine { NONE, PREPARING, FAILED }

    /** 우분투 상태: 머리줄 값과 데스크탑이 깔렸는지, Windows 프로그램 준비, 멈춰 있는 설치와 도는 설치의 걸음(없으면 null) */
    record Guest(PhoneHeadline.Guest headline, boolean desktopInstalled, Wine wine, io.github.gjaku1031.pocketop.guest.InstallCut cut,
                 io.github.gjaku1031.pocketop.guest.UbuntuSetup.Walk walk) {
        Guest(PhoneHeadline.Guest headline, boolean desktopInstalled) { this(headline, desktopInstalled, Wine.NONE); }
        Guest(PhoneHeadline.Guest headline, boolean desktopInstalled, Wine wine) { this(headline, desktopInstalled, wine, null, null); }
    }
    /** 기준 화면: 상태, 모니터를 놓치는지, 페어링이 풀렸는지 */
    record Pacer(PacesetterStatus status, boolean missesMonitor, boolean pairingLost) { }
    /** 마우스·키보드 잡기 */
    record Capture(boolean mouse, boolean keyboard) { }
    /** 문라이트: 홈 타일 부제, 와이파이 쉼, VPN 탓 손실 */
    record Moonlight(String label, boolean wifiNap, boolean napMobileData, boolean vpnLoss) { }
    /** 폰 화면이 읽는 설정: 고른 마이크·카메라·가로세로, 고른 주사율 (이 폰에서 안 되면 0), 홈과 데스크탑 페이지의 타일 자리, 오른쪽 칸 보이기 */
    record Settings(String mic, String camera, String orientation, int monitorHz, String homeTiles, String desktopTiles, boolean side) { }
    /** 소리 출력: 고른 것("auto" 또는 장치 열쇠), 지금 실제로 나가는 곳의 이름(null = 시스템 기본), 고를 장치 (같은 열쇠는 하나만) */
    record Audio(String target, String now, List<PhoneScreenState.Output> outputs) { }
    /**
     * 데스크탑 타일이 알릴 자식 프로세스 한도.
     *
     * @param gate      문턱 ({@code ChildProcessLimit.gate}: 셸 길은 '무선 디버깅이 켜져 있음')
     * @param developer 개발자 옵션에 "자식 프로세스 제한 사용 중지" 가 있는 안드로이드 (14 이상)
     */
    public record DesktopLimit(io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit.Gate gate, boolean developer) {
        static final DesktopLimit OPEN = new DesktopLimit(io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit.Gate.OPEN, false);
    }
    /** 모니터 (Display): 이름·해상도·걸 수 있는 주사율. 모니터가 없으면 원천이 null 을 낸다 */
    record Display(String name, int width, int height, List<Integer> rates) { }

    /** 즐겨찾기 타일: 목록, 누른 뒤의 일, 페어링한 PC, 폰 화면의 상태 글 (켜져 있으면 null) */
    record Mine(Favourites list, FavouriteRuns.State runs, java.util.Set<String> pcs, String phoneDark) {
        Mine(Favourites list, FavouriteRuns.State runs, java.util.Set<String> pcs) { this(list, runs, pcs, null); }

        static final Mine NONE = new Mine(Favourites.of(""), FavouriteRuns.State.NONE, java.util.Set.of());
    }

    /** 원천 전부 */
    record Sources(Source<Boolean> commandWaiting, Source<Guest> guest, Source<Pacer> pacer, Source<Capture> capture,
                   Source<Moonlight> moonlight, Source<MediaInUse.Snapshot> media,
                   /* 머리줄 module 의 잠깐 알림·진행 글: 값은 그리는 쪽이 머리줄 module 에서 읽는다, 바뀜만 */ Source<?> toasts,
                   Source<MonitorApp> app, /* 데스크탑이 뜨지 않는다 */ Source<Boolean> desktopFailed, Source<Settings> settings, Source<Audio> audio,
                   Source<List<MicChoice.Entry>> mics, Source<List<CameraList.Entry>> cams,
                   Source<Display> display, /* 도는 주사율 */ Source<Double> refreshHz, /* 꽂힌 것은 보이는데 모니터가 없다 */ Source<Boolean> cable, /* 물러난 목표 주사율, 없으면 0 */ Source<Integer> heldHz, Source<DesktopLimit> desktopLimit, /* Pocketop 알림 */ Source<NoticeBoard> notices, Source<Mine> mine,
                   /* 설정 페이지가 보일 때만 읽는다 */ Source<SettingsPage.Values> settingsPage) {
        List<Source<?>> all() {
            return List.of(commandWaiting, guest, pacer, capture, moonlight, media, toasts, app, desktopFailed, settings, audio, mics, cams, display, refreshHz, cable, heldHz, desktopLimit, notices, mine, settingsPage);
        }
    }

    private final Sources src;
    private final Supplier<PhoneScreenTiles.Page> page;
    private final Executor main;
    /** 보이는 동안의 '바뀌었다' 듣는 쪽 (null = 안 보임) */
    private Runnable changed;
    /** 붙인 구독을 떼는 일들 */
    private final java.util.ArrayList<Runnable> unwatch = new java.util.ArrayList<>();
    /** 메인 스레드로 넘긴 알림이 아직 돌지 않았다 */
    private final java.util.concurrent.atomic.AtomicBoolean pending = new java.util.concurrent.atomic.AtomicBoolean();
    /** 아무 원천이 바뀜: 메인 스레드로 한 번 */
    private final Runnable onChange = this::post;
    /** 모니터 상태 글 ('외부 모니터 없음' 등), 모니터에 띄웠으면 null. Activity 가 알린다 */
    private String monitorProblem;
    /** 디버그 가짜 머리줄 (null = 진짜) */
    private PhoneHeadline.State fake;

    /**
     * @param page 지금 페이지 ({@link PhoneScreenTiles#page})
     * @param main 메인 스레드에서 돌리기 (운영: 메인이면 바로, 아니면 Handler 로)
     */
    PhoneScreenGather(Sources sources, Supplier<PhoneScreenTiles.Page> page, Executor main) {
        this.src = sources;
        this.page = page;
        this.main = main;
    }

    // ================= 붙이기·떼기 =================
    /** 폰 화면이 보이기 시작: 원천마다 구독을 붙이고 한 번 알린다 (안 보이는 동안 바뀐 것). 메인 스레드 */
    void start(Runnable changed) {
        stop();
        this.changed = changed;
        for (Source<?> s : src.all()) unwatch.add(s.watch(onChange));
        changed.run();
    }

    /** 폰 화면이 안 보임: 구독을 모두 뗀다 (뒤에서 다시 그리지 않게, 옛 Activity 가 붙잡히지 않게). 메인 스레드 */
    void stop() {
        changed = null;
        for (Runnable u : unwatch) u.run();
        unwatch.clear();
    }

    private void post() {
        if (!pending.compareAndSet(false, true)) return;
        main.execute(() -> {
            pending.set(false);
            Runnable c = changed;
            if (c != null) c.run();
        });
    }

    // ================= Activity 가 알리는 원천 =================
    /**
     * 모니터 상태 글이 바뀌었을 수 있다 (모니터를 띄울 때마다). 문제가 없으면 null
     *
     * @param problem 모니터 상태 글, 또는 null
     */
    public void monitorProblem(String problem) {
        monitorProblem = problem;
        post();
    }

    /**
     * 마지막으로 들은 모니터 상태 글
     *
     * @return 글, 또는 null
     */
    public String monitorProblem() { return monitorProblem; }

    /** 소리 출력 고름이 바뀌었다 (값은 소리 출력 원천이 읽는다) */
    public void audioTargetChanged() { post(); }

    /** 화면이 다시 앞으로 왔다 (그새 우분투가 깔렸을 수 있다) */
    public void resumed() { post(); }

    /** 디버그 {@code debug headline …}: 머리줄을 이 가짜 값으로 (null = 진짜) */
    void fakeHeadline(PhoneHeadline.State f) {
        fake = f;
        post();
    }

    // ================= 묶음 =================
    /**
     * 지금 값으로 모은 폰 화면 상태 묶음
     *
     * @return 새 묶음
     */
    public PhoneScreenState state() {
        PhoneScreenTiles.Page p = page.get();
        Guest guest = src.guest.read();
        Capture capture = src.capture.read();
        Moonlight moon = src.moonlight.read();
        Settings settings = src.settings.read();
        Pacer pacer = src.pacer.read();
        Audio audio = src.audio.read();
        MonitorSummary monitor = monitor(settings);
        PhoneScreenState.Builder b = new PhoneScreenState.Builder()
                .page(p)
                .headline(headline(guest, capture, moon, pacer))
                .app(src.app.read(), moon.label())
                .capture(capture.mouse(), capture.keyboard())
                .desktopInstalled(guest.desktopInstalled())
                .wine(guest.wine())
                .walk(guest.walk())
                .desktopFailed(src.desktopFailed.read())
                .audio(audio.target(), audio.now())
                .mic(settings.mic(), p == PhoneScreenTiles.Page.MIC ? src.mics.read() : null)
                .camera(settings.camera(), settings.orientation(), p == PhoneScreenTiles.Page.CAMERA ? src.cams.read() : null)
                .monitor(monitor)
                .desktopLimit(src.desktopLimit.read())
                .side(settings.side())
                .homeTiles(settings.homeTiles())
                .desktopTiles(settings.desktopTiles())
                .notices(src.notices.read())
                .mine(src.mine.read())
                .settings(p == PhoneScreenTiles.Page.SETTINGS ? src.settingsPage.read().monitor(monitor) : null);
        for (PhoneScreenState.Output o : audio.outputs()) b.output(o.key, o.label);
        PhoneScreenState s = b.build();
        return fake != null ? s.withHeadline(fake) : s;
    }

    /** 머리줄 값만 (디버그 답: 장치 목록·모니터는 읽지 않는다) */
    PhoneHeadline.State headline() {
        if (fake != null) return fake;
        return headline(src.guest.read(), src.capture.read(), src.moonlight.read(), src.pacer.read());
    }

    /** 모니터 요약만 (주사율 목록 창) */
    MonitorSummary monitor() { return monitor(src.settings.read()); }

    private PhoneHeadline.State headline(Guest guest, Capture capture, Moonlight moon, Pacer pacer) {
        return new PhoneHeadline.State(src.commandWaiting.read(), guest.headline(), pacer.status(), pacer.missesMonitor())
                .pairingLost(pacer.pairingLost()).keyboardOff(!capture.keyboard()).wifiNap(moon.wifiNap(), moon.napMobileData()).vpnLoss(moon.vpnLoss()).media(src.media.read()).cut(guest.cut());
    }

    private MonitorSummary monitor(Settings settings) {
        Display d = src.display.read();
        if (d == null) return new MonitorSummary(null, 0, 0, 0, List.of(), settings.monitorHz(), monitorProblem, src.heldHz.read(), src.cable.read());
        return new MonitorSummary(d.name(), d.width(), d.height(), src.refreshHz.read(), d.rates(), settings.monitorHz(), monitorProblem).held(src.heldHz.read());
    }
}
