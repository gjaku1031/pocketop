package io.github.gjaku1031.pocketop;

import android.app.Application;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;

/** 앱 전체에서 쓰는 Context 를 우분투 런타임과 화면 틀 글꼴에 넘긴다. 프로세스에 하나인 모니터 module·기준 화면 일꾼·도는 주사율·백업 진행 module 을 쥔다 */
public class PocketopApp extends Application {
    /** 모니터 module (#353). 기준 화면 일꾼과 같이 만든다: 서로를 듣는다 */
    private io.github.gjaku1031.pocketop.pacesetter.MonitorFeed monitor;
    /** 기준 화면을 모니터로 (#242). 처음 부를 때 만든다 (:wayland 프로세스에서는 만들지 않는다) */
    private io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter pacesetter;
    /** 모니터의 도는 주사율 (#408). 기준 화면 옆에 둔다: 그 상태를 듣는다. 처음 부를 때 만든다 */
    private io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed actualRefresh;
    /** 설정 반영 표 (#459). 화면 없이 할 일은 여기 앱 Context 로, 화면 할 일은 PocketopActivity 가 붙인다. 처음 부를 때 만든다 */
    private io.github.gjaku1031.pocketop.settings.SettingEffects settingEffects;
    /** 백업 진행 module (#480): MCP·디버그 백업이 모두 여기서 잡는다. 처음 부를 때 만든다 */
    private io.github.gjaku1031.pocketop.guest.BackupRunner backups;
    /** 확장을 까는 일 (#34). 처음 부를 때 만든다 */
    private io.github.gjaku1031.pocketop.extension.Extensions extensions;
    private io.github.gjaku1031.pocketop.extension.Services services;

    @Override public void onCreate() {
        super.onCreate();
        io.github.gjaku1031.pocketop.report.AndroidCrash.watch(this);   // 무엇보다 먼저: 아래에서 죽은 것도 남게 (#23)
        // 이름을 바꾸기 전의 설정을 옮긴다 (#201): 설정을 읽는 무엇보다 먼저. 다른 프로세스는 메인이 띄운다
        if (getPackageName().equals(getProcessName())) io.github.gjaku1031.pocketop.settings.PrefsRename.move(this);
        io.github.gjaku1031.pocketop.text.Texts.init(this, io.github.gjaku1031.pocketop.settings.PocketopSettings.language(this));   // 글을 꺼내는 다른 것보다 먼저
        new io.github.gjaku1031.pocketop.settings.PocketopSettings(this);   // 쓰던 사람인지를 정한다: 이 앱이 파일을 남기기 전에 (firstValues)
        LinuxRuntime.init(this);
        io.github.gjaku1031.pocketop.ui.Fonts.init(getAssets());   // Theme 글꼴보다 먼저
        if (getPackageName().equals(getProcessName())) io.github.gjaku1031.pocketop.report.AndroidCrash.of(this).start();
    }

    /** 메인 스레드에서 ({@code MonitorFeed.of}) */
    public io.github.gjaku1031.pocketop.pacesetter.MonitorFeed monitor() {
        monitorAndPacesetter();
        return monitor;
    }

    /** 메인 스레드에서 */
    public io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter pacesetter() {
        monitorAndPacesetter();
        return pacesetter;
    }

    /** 모니터 module 은 기준 화면 상태를 듣고, 기준 화면 일꾼은 모니터가 꽂혔는지를 듣는다: 둘을 한 번에 만들어 잇는다 */
    private void monitorAndPacesetter() {
        if (monitor != null) return;
        monitor = new io.github.gjaku1031.pocketop.pacesetter.MonitorFeed(this);
        pacesetter = new io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter(this, monitor);
        monitor.follow(pacesetter);
    }

    /** 메인 스레드에서 ({@code SettingEffects.of}) */
    public io.github.gjaku1031.pocketop.settings.SettingEffects settingEffects() {
        if (settingEffects == null) settingEffects = new io.github.gjaku1031.pocketop.settings.SettingEffects(new io.github.gjaku1031.pocketop.settings.SettingEffects.Apps() {
            private io.github.gjaku1031.pocketop.settings.PocketopSettings settings() { return new io.github.gjaku1031.pocketop.settings.PocketopSettings(PocketopApp.this); }
            @Override public void keepAwake() { PocketopService.start(PocketopApp.this); }
            // 기준 화면 (#242): 켜면 바로 걸고, 끄면 걸어 둔 것을 푼다
            @Override public void pacesetter() { PocketopApp.this.pacesetter().setOn("on".equals(settings().getString(io.github.gjaku1031.pocketop.settings.PocketopSettings.PACESETTER))); }
            // 모니터 주사율 (#270): 120 이면 연결 순간 경주의 상주를 띄우고 60 이면 내린다 (다음에 꽂을 때부터)
            @Override public void monitorHz() { io.github.gjaku1031.pocketop.connectrace.ConnectRace.of(PocketopApp.this).settingChanged(); }
            // 게스트 마이크 (#420, 사용자 12-06 '마이크 고르기'): 쓰는 중이면 바로 바꾼다
            @Override public void mic() { io.github.gjaku1031.pocketop.media.Mic.of(PocketopApp.this).choiceChanged(); }
            // 웹캠 카메라·가로·세로 (#420, 사용자 12-06): 찍는 중이면 바로 바꾼다. 가로·세로는 장치 크기를 그대로 두고 그 프레임 가운데에 넣는다
            @Override public void camera() { io.github.gjaku1031.pocketop.camera.CameraFeed.get(PocketopApp.this).choiceChanged(); }
            // 우분투에는 다음에 켤 때 넘어간다 (text/GuestLanguage)
            @Override public void language() {
                io.github.gjaku1031.pocketop.text.Texts.init(PocketopApp.this, io.github.gjaku1031.pocketop.settings.PocketopSettings.language(PocketopApp.this));
                io.github.gjaku1031.pocketop.extension.MarketDesk m;
                synchronized (PocketopApp.this) { m = market; }
                if (m != null) m.languageChanged();   // 마켓 목록의 이름도 새 언어로. 아직 만들지 않았으면 처음 열 때 새 언어로 적는다
            }
            // 개발자 옵션을 끄면 그 안의 '생체 확인 건너뛰기' 도 끄고, 진단 도구에 내준 로그도 지운다
            @Override public void developer() {
                if (settings().developer()) return;
                io.github.gjaku1031.pocketop.notice.AndroidNotices.of(PocketopApp.this).skip.set(false);
                DebugFiles.clear(PocketopApp.this);
                io.github.gjaku1031.pocketop.extension.MarketDesk m;
                synchronized (PocketopApp.this) { m = market; }
                if (m != null) m.forgetAdded();   // 아직 만들지 않았으면 더한 것도 없다
            }
            @Override public void serverAgents() { PocketopMcp.get(PocketopApp.this).serverAgentsChanged(); }
            @Override public void gameStreaming() { Session s = Session.ifMade(); if (s != null) s.gameStreamingChanged(); }
            @Override public void clipHistory() { turnClipHistory(); }
            @Override public void crashReports() { io.github.gjaku1031.pocketop.report.AndroidCrash.of(PocketopApp.this).changed(); }
            @Override public void updateChannel() { io.github.gjaku1031.pocketop.update.Updater.get(PocketopApp.this).channelChanged(); }
            @Override public void shellInput() { io.github.gjaku1031.pocketop.shellinput.ShellInput.of(PocketopApp.this).switched(); }
            // 무선 디버깅 쓰기 (#18): 붙은 것을 치우거나 다시 붙는다. 되풀이로 붙는 다른 일(메모리 정리 등)은 붙을 때마다 값을 읽는다
            @Override public void wirelessUse() {
                PocketopApp.this.pacesetter().useChanged();
                io.github.gjaku1031.pocketop.connectrace.ConnectRace.of(PocketopApp.this).useChanged();
                io.github.gjaku1031.pocketop.shellinput.ShellInput.of(PocketopApp.this).useChanged();
                io.github.gjaku1031.pocketop.pacesetter.PhoneShell.useChanged();
                io.github.gjaku1031.pocketop.pacesetter.PhoneLinkFeed.of(PocketopApp.this).useChanged();
                io.github.gjaku1031.pocketop.pacesetter.AndroidKeyExpiry.of(PocketopApp.this).useChanged();
                io.github.gjaku1031.pocketop.pacesetter.AndroidWirelessReturn.of(PocketopApp.this).useChanged();
            }
        });
        return settingEffects;
    }

    /** 아무 스레드에서 */
    public synchronized io.github.gjaku1031.pocketop.guest.BackupRunner backups() {
        if (backups == null) backups = new io.github.gjaku1031.pocketop.guest.BackupRunner(new AndroidBackupPort(this), io.github.gjaku1031.pocketop.guest.GuestWork.PROCESS);
        return backups;
    }

    /** 확장의 저절로 도는 프로그램 (#36). 아무 스레드에서 */
    public synchronized io.github.gjaku1031.pocketop.extension.Services services() {
        if (services == null) services = new io.github.gjaku1031.pocketop.extension.Services(new io.github.gjaku1031.pocketop.extension.AndroidServicesPort(this), () -> {
            declared().refresh();
            extensionSettings().settled();
        });
        return services;
    }

    private io.github.gjaku1031.pocketop.extension.AndroidThemePhone pocketopPhone;

    /** 테마와 확장의 설정이 함께 바꾸는 폰 화면의 것 (#43, #40) */
    private synchronized io.github.gjaku1031.pocketop.extension.AndroidThemePhone pocketopPhone() {
        if (pocketopPhone == null) pocketopPhone = new io.github.gjaku1031.pocketop.extension.AndroidThemePhone(this);
        return pocketopPhone;
    }

    /** 확장을 까는 일 (#34). 아무 스레드에서 */
    public synchronized io.github.gjaku1031.pocketop.extension.Extensions extensions() {
        if (extensions == null) extensions = new io.github.gjaku1031.pocketop.extension.Extensions(
                new io.github.gjaku1031.pocketop.extension.AndroidExtensionPort(this, this::guestWork, services(), pocketopPhone()),
                io.github.gjaku1031.pocketop.notice.AndroidNotices.of(this).notices);
        return extensions;
    }

    private io.github.gjaku1031.pocketop.extension.ThemeWork themeWork;

    /** 화면에서 고른 테마를 입히고 벗기는 일 (#43). 메인 스레드에서 */
    public io.github.gjaku1031.pocketop.extension.ThemeWork themeWork() {
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        if (themeWork == null) themeWork = new io.github.gjaku1031.pocketop.extension.ThemeWork(extensions(), r -> new Thread(r, "pocketop-theme").start(), main::post, r -> {
            // 안 된 까닭과 알릴 줄은 몇 분 뒤에 올 수 있다: 다른 화면을 보고 있어도 남게 알림으로
            if (!r.done() || !r.lines().isEmpty())
                io.github.gjaku1031.pocketop.notice.AndroidNotices.of(this).notices.post(io.github.gjaku1031.pocketop.notice.PocketopRequest.act("theme", r.title(), String.join("\n", r.lines()),
                        io.github.gjaku1031.pocketop.text.Texts.get(R.string.page_ok)), a -> { });
            else { Session s = Session.ifMade(); if (s != null) s.headline().toast(PhoneHeadline.Toast.INFO, r.title()); }
        });
        return themeWork;
    }

    private io.github.gjaku1031.pocketop.extension.Declared declared;

    /** 깔린 확장이 선언한 것 (#120). 아무 스레드에서 */
    public synchronized io.github.gjaku1031.pocketop.extension.Declared declared() {
        if (declared == null) {
            declared = io.github.gjaku1031.pocketop.extension.AndroidDeclaredPort.declared(this);
            declared.addObserver(() -> new android.os.Handler(android.os.Looper.getMainLooper()).post(this::extensionsChanged));
        }
        return declared;
    }

    private io.github.gjaku1031.pocketop.extension.MarketDesk market;

    /** 마켓에서 시킨 일 (#38). 아무 스레드에서 */
    synchronized io.github.gjaku1031.pocketop.extension.MarketDesk market() {
        if (market == null) market = new io.github.gjaku1031.pocketop.extension.MarketDesk(() -> io.github.gjaku1031.pocketop.catalog.Catalogs.catalog(this), extensions(), features,
                java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-market-list")),
                java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-market")), new android.os.Handler(android.os.Looper.getMainLooper())::post, System::currentTimeMillis);
        return market;
    }

    /** 앱에 든 기능의 스위치 (#41). 값은 설정에 있어 쥘 것이 없다 */
    private final io.github.gjaku1031.pocketop.extension.AppFeatures features = new io.github.gjaku1031.pocketop.extension.AppFeatures(new io.github.gjaku1031.pocketop.extension.AppFeatures.Port() {
        // 깔림을 앱의 설정이 쥐는 기능은 게임 스트리밍 하나다 (Feature.carried)
        private io.github.gjaku1031.pocketop.settings.PocketopSettings settings;
        private synchronized io.github.gjaku1031.pocketop.settings.PocketopSettings settings() {
            if (settings == null) settings = new io.github.gjaku1031.pocketop.settings.PocketopSettings(PocketopApp.this);
            return settings;
        }
        @Override public boolean switched(io.github.gjaku1031.pocketop.extension.AppFeatures.Feature f) { return f == io.github.gjaku1031.pocketop.extension.AppFeatures.Feature.GAME_STREAMING && settings().gameStreaming(); }
        @Override public void turn(io.github.gjaku1031.pocketop.extension.AppFeatures.Feature f, boolean on) {
            if (!f.carried()) return;
            settings().setGameStreaming(on);
            settingEffects().changed(io.github.gjaku1031.pocketop.settings.PocketopSettings.GAME_STREAMING);
        }
        @Override public java.util.List<String> users(io.github.gjaku1031.pocketop.extension.AppFeatures.Feature f) { return io.github.gjaku1031.pocketop.extension.AppFeatures.users(declared(), f, BuildConfig.DEBUG); }
        @Override public void erase(io.github.gjaku1031.pocketop.extension.AppFeatures.Feature f) {
            if (f == io.github.gjaku1031.pocketop.extension.AppFeatures.Feature.GAME_STREAMING) { Session.get(PocketopApp.this).moonlight().erase(); return; }
            settings().eraseSearch();
            settingEffects().changed(io.github.gjaku1031.pocketop.settings.PocketopSettings.SEARCH_BOX);
        }
    });

    /** 아무 스레드에서 */
    public io.github.gjaku1031.pocketop.extension.AppFeatures features() { return features; }

    /** 깔린 확장이 달라졌다: 앱 기능이 켜지거나 꺼졌을 수 있고 (#41), 새로 붙은 타일의 홈 자리를 저장한다 (#40) */
    private void extensionsChanged() {
        io.github.gjaku1031.pocketop.settings.PocketopSettings settings = new io.github.gjaku1031.pocketop.settings.PocketopSettings(this);
        if (features.on(io.github.gjaku1031.pocketop.extension.AppFeatures.Feature.GAME_STREAMING)) settings.placeStreamingTile();
        ExtensionHome.placed(settings::tiles, io.github.gjaku1031.pocketop.extension.ExtensionTile.all(declared())).forEach(settings::setTiles);
        settingEffects().changed(io.github.gjaku1031.pocketop.settings.PocketopSettings.GAME_STREAMING);
        settingEffects().changed(io.github.gjaku1031.pocketop.settings.PocketopSettings.HOME_TILES);
        settingEffects().changed(io.github.gjaku1031.pocketop.settings.PocketopSettings.SEARCH_BOX);
    }

    /** 모니터의 검색창을 쓴다 (#160): 그것을 켜는 확장(런처)이 깔려 있고 사람이 끄지 않았다 */
    boolean searchBox() { return features.on(io.github.gjaku1031.pocketop.extension.AppFeatures.Feature.SEARCH_BOX) && new io.github.gjaku1031.pocketop.settings.PocketopSettings(this).searchBox(); }

    private io.github.gjaku1031.pocketop.search.ClipHistory clipHistory;

    /** 검색창의 클립보드 기록 (#160). 메모리에만 있다: 앱이 꺼지면 없다. 메인 스레드에서 */
    io.github.gjaku1031.pocketop.search.ClipHistory clipHistory() {
        if (clipHistory == null) {
            android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
            clipHistory = new io.github.gjaku1031.pocketop.search.ClipHistory(android.os.SystemClock::elapsedRealtime, new io.github.gjaku1031.pocketop.search.ClipHistory.Alarm() {
                @Override public void in(long ms, Runnable r) { cancel(); main.postDelayed(r, ms); }
                @Override public void cancel() { main.removeCallbacksAndMessages(null); }
            });
            turnClipHistory();
        }
        return clipHistory;
    }

    private void turnClipHistory() { clipHistory().turn(searchBox() && new io.github.gjaku1031.pocketop.settings.PocketopSettings(this).clipHistory()); }

    private io.github.gjaku1031.pocketop.extension.Actions actions;

    /** 누르거나 값을 바꾸면 도는 확장의 프로그램 (#40). 아무 스레드에서 */
    public synchronized io.github.gjaku1031.pocketop.extension.Actions actions() {
        if (actions == null) actions = io.github.gjaku1031.pocketop.extension.AndroidActionsPort.actions(this, services());
        return actions;
    }

    private io.github.gjaku1031.pocketop.favourite.AndroidFavouritePort favouritePort;
    private io.github.gjaku1031.pocketop.favourite.FavouriteRuns favourites;

    /** 즐겨찾기 타일이 우분투에서 하는 일 (#157). 메인 스레드에서 */
    io.github.gjaku1031.pocketop.favourite.AndroidFavouritePort favouritePort() {
        if (favouritePort == null) favouritePort = new io.github.gjaku1031.pocketop.favourite.AndroidFavouritePort(text -> toast(PhoneHeadline.Toast.WARN, text));
        return favouritePort;
    }

    /** 즐겨찾기 타일을 누른 뒤 (#157). 메인 스레드에서 */
    io.github.gjaku1031.pocketop.favourite.FavouriteRuns favourites() {
        if (favourites == null) favourites = new io.github.gjaku1031.pocketop.favourite.FavouriteRuns(favouritePort());
        return favourites;
    }

    private io.github.gjaku1031.pocketop.extension.ExtensionSettings extensionSettings;

    /** 앱의 배경 사진과, 확장이 설정 화면에 더한 항목과 값 (#40). 아무 스레드에서 */
    public synchronized io.github.gjaku1031.pocketop.extension.ExtensionSettings extensionSettings() {
        if (extensionSettings == null) extensionSettings = io.github.gjaku1031.pocketop.extension.AndroidSettingsPort.settings(this, declared(), services(), actions(), pocketopPhone(),
                s -> toast(PhoneHeadline.Toast.WARN, s.app() ? io.github.gjaku1031.pocketop.text.Texts.get(R.string.settings_wallpaper_failed)
                        : io.github.gjaku1031.pocketop.text.Texts.get(R.string.settings_extension_failed, s.from(), s.label())));
        return extensionSettings;
    }

    /** 폰 머리줄의 잠깐 알림. 아무 스레드에서. 화면이 뜬 적이 없으면 보일 곳이 없다 */
    private void toast(PhoneHeadline.Toast kind, String text) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> { Session s = Session.ifMade(); if (s != null) s.headline().toast(kind, text); });
    }

    private io.github.gjaku1031.pocketop.extension.AskSocket askSocket;
    private io.github.gjaku1031.pocketop.extension.Asks asks;

    /** 확장의 부탁 (#70, ADR-0048). 아무 스레드에서 */
    public synchronized io.github.gjaku1031.pocketop.extension.Asks asks() {
        if (asks == null) asks = new io.github.gjaku1031.pocketop.extension.Asks(
                new io.github.gjaku1031.pocketop.extension.AndroidAskPort(this, extensionSettings(),
                        text -> toast(PhoneHeadline.Toast.INFO, text),   // 로그에 적지 않는다: 확장이 쓴 글이다
                        id -> putExtension(io.github.gjaku1031.pocketop.settings.PocketopSettings.EXTENSIONS_BLOCKED, id)),
                io.github.gjaku1031.pocketop.notice.AndroidNotices.of(this).notices, android.os.SystemClock::elapsedRealtime);
        return asks;
    }

    private io.github.gjaku1031.pocketop.extension.SideAlerts sideAlerts;

    /** 오른쪽 칸의 알림 목록 (#195). 아무 스레드에서 */
    public synchronized io.github.gjaku1031.pocketop.extension.SideAlerts sideAlerts() {
        if (sideAlerts == null) sideAlerts = io.github.gjaku1031.pocketop.extension.ExtensionAlerts.list(this);
        return sideAlerts;
    }

    /** 그것을 받는 소켓. 여러 번 불러도 하나다 */
    synchronized void listenExtensions() {
        if (askSocket != null) return;
        askSocket = new io.github.gjaku1031.pocketop.extension.AskSocket(asks(), io.github.gjaku1031.pocketop.guest.LinuxRuntime.guestRun("ext.sock"));
        askSocket.start();
    }

    private void putExtension(String key, String id) {
        io.github.gjaku1031.pocketop.settings.PocketopSettings.putExtension(this, key, id);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> settingEffects().changed(key));
    }

    /** 이 확장의 알림을 끈다 (알림의 단추). 켜는 것은 설정 화면에서 */
    public void muteExtension(String id) {
        putExtension(io.github.gjaku1031.pocketop.settings.PocketopSettings.EXTENSIONS_MUTED, id);
        toast(PhoneHeadline.Toast.INFO, io.github.gjaku1031.pocketop.text.Texts.get(R.string.extension_alert_muted, id));
    }

    /** 확장의 이 대상만 알림을 끄거나 켠다 (ADR-0063). 아무 스레드에서 */
    public void muteTarget(String ext, String target, boolean off) {
        String key = io.github.gjaku1031.pocketop.settings.PocketopSettings.EXTENSION_TARGETS_MUTED;
        io.github.gjaku1031.pocketop.settings.PocketopSettings.muteTarget(this, ext, target, off);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> settingEffects().changed(key));
    }

    private final java.util.concurrent.ExecutorService asksAgain = java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-extension-again"));
    private final java.util.concurrent.atomic.AtomicBoolean askQueued = new java.util.concurrent.atomic.AtomicBoolean();

    /** 우분투가 바뀌었으면 깔려 있던 확장을 다시 깔지 묻는다 (#35). 물을 것이 없으면 파일만 보고 끝난다. 여러 번 불러도 줄에는 하나만 선다 */
    void extensionsAgain() {
        if (!askQueued.compareAndSet(false, true)) return;
        asksAgain.execute(() -> {
            askQueued.set(false);
            extensions().againAndTell();
        });
    }

    private io.github.gjaku1031.pocketop.extension.ChromeMove chromeMove;

    /** 앱이 깔던 Chrome 을 쓰던 사람에게 확장 chrome 을 권할 때인지 본다 (#187). 0.6 에서 뺀다 */
    synchronized void lookChromeMove() {
        if (chromeMove == null) chromeMove = new io.github.gjaku1031.pocketop.extension.ChromeMove(new io.github.gjaku1031.pocketop.extension.ChromeMove.Port() {
            @Override public boolean chromeThere() { return new java.io.File(io.github.gjaku1031.pocketop.guest.LinuxRuntime.root(), "opt/google/chrome/google-chrome").exists(); }
            @Override public boolean answered() { return io.github.gjaku1031.pocketop.settings.PocketopSettings.chromeMoveAnswered(PocketopApp.this); }
            @Override public void keepAnswered() { io.github.gjaku1031.pocketop.settings.PocketopSettings.keepChromeMoveAnswered(PocketopApp.this); }
            @Override public io.github.gjaku1031.pocketop.extension.CatalogOffers offer() {
                io.github.gjaku1031.pocketop.catalog.Catalog c = io.github.gjaku1031.pocketop.catalog.Catalogs.catalog(PocketopApp.this);
                io.github.gjaku1031.pocketop.catalog.Catalog.View v = c.view();
                for (io.github.gjaku1031.pocketop.catalog.ExtensionEntry e : v.official()) if (e.id.equals(io.github.gjaku1031.pocketop.extension.ChromeMove.ID)) return new io.github.gjaku1031.pocketop.extension.CatalogOffers(v, e, c::archive);
                return null;
            }
        }, extensions(), io.github.gjaku1031.pocketop.notice.AndroidNotices.of(this).notices, java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-chrome-move")));
        chromeMove.look();
    }

    /** 우분투를 통째로 다루는 일(우분투 설치, 백업)이 돌고 있으면 그 이름. 그동안 확장을 깔지 않는다: 우분투를 갈아 끼우거나 홈을 옮긴다 */
    String guestWork() {
        if (io.github.gjaku1031.pocketop.guest.GuestInstall.get(this).running()) return io.github.gjaku1031.pocketop.text.Texts.get(R.string.pocketop_quit_ubuntu);
        return backups().busy() ? io.github.gjaku1031.pocketop.text.Texts.get(R.string.pocketop_quit_backup) : null;
    }

    /** 메인 스레드에서 ({@code ActualRefreshFeed.of}) */
    public io.github.gjaku1031.pocketop.pacesetter.ActualRefresh actualRefresh() {
        if (actualRefresh == null) actualRefresh = new io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed(this, pacesetter(), monitor());
        return actualRefresh.rate();
    }
}
