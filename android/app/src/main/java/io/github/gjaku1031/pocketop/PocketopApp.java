package io.github.gjaku1031.pocketop;

import android.app.Application;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.backup.AndroidBackupPort;
import io.github.gjaku1031.pocketop.report.DebugFiles;
import io.github.gjaku1031.pocketop.screen.phone.PhoneHeadline;
import io.github.gjaku1031.pocketop.session.Session;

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
    /** 백업 진행 module (#480): 명령·디버그 백업이 모두 여기서 잡는다. 처음 부를 때 만든다 */
    private io.github.gjaku1031.pocketop.backup.BackupRunner backups;

    @Override public void onCreate() {
        super.onCreate();
        io.github.gjaku1031.pocketop.report.AndroidCrash.watch(this);   // 무엇보다 먼저: 아래에서 죽은 것도 남게 (#23)
        io.github.gjaku1031.pocketop.text.Texts.init(this, io.github.gjaku1031.pocketop.settings.PocketopSettings.language(this));   // 글을 꺼내는 다른 것보다 먼저
        new io.github.gjaku1031.pocketop.settings.PocketopSettings(this);   // 쓰던 사람인지를 정한다: 이 앱이 파일을 남기기 전에 (firstValues)
        LinuxRuntime.init(this);
        io.github.gjaku1031.pocketop.ui.Fonts.init(getAssets());   // Theme 글꼴보다 먼저
        if (getPackageName().equals(getProcessName())) {
            // 없앤 확장·마켓이 files 에 남긴 장부와 캐시 (ADR-0069), 없앤 크래시 자동 보고의 파일. 화면을 막지 않게 뒷 스레드에서
            new Thread(() -> {
                java.util.List<String> gone = io.github.gjaku1031.pocketop.settings.RetiredAppFiles.sweep(getFilesDir());
                if (!gone.isEmpty()) android.util.Log.i("Pocketop", "없앤 기능의 앱 파일 치움: " + gone);
                io.github.gjaku1031.pocketop.report.AndroidCrash.sweep(this);
            }, "pocketop-retired-app-files").start();
        }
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
            }
            // 개발자 옵션을 끄면 그 안의 '생체 확인 건너뛰기' 도 끄고, 진단 도구에 내준 로그도 지운다
            @Override public void developer() {
                if (settings().developer()) return;
                io.github.gjaku1031.pocketop.notice.AndroidNotices.of(PocketopApp.this).skip.set(false);
                DebugFiles.clear(PocketopApp.this);
            }
            @Override public void updateChannel() { io.github.gjaku1031.pocketop.update.Updater.get(PocketopApp.this).channelChanged(); }
            @Override public void shellInput() { io.github.gjaku1031.pocketop.shellinput.ShellInput.of(PocketopApp.this).switched(); }
            // 무선 디버깅 (#18): 폰의 무선 디버깅도 같이 켜고 끈 뒤, 붙은 것을 치우거나 다시 붙는다. 되풀이로 붙는 다른 일(메모리 정리 등)은
            // 붙을 때마다 값을 읽는다. 켜지 못하면(권한 없음 등) 켜 달라고 알린다
            @Override public void wirelessUse() {
                boolean use = io.github.gjaku1031.pocketop.settings.PocketopSettings.wirelessUse(PocketopApp.this);
                io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.Failure why = io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.set(PocketopApp.this, use);
                android.util.Log.i("Pocketop", "무선 디버깅 스위치 → " + (use ? "켬" : "끔") + (why == null ? "" : " (폰의 스위치는 바꾸지 못함: " + why + ")"));
                if (use && why != null) PocketopApp.this.pacesetter().remindWireless();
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
    public synchronized io.github.gjaku1031.pocketop.backup.BackupRunner backups() {
        if (backups == null) backups = new io.github.gjaku1031.pocketop.backup.BackupRunner(new AndroidBackupPort(this), io.github.gjaku1031.pocketop.guest.GuestWork.PROCESS);
        return backups;
    }

    private io.github.gjaku1031.pocketop.favourite.AndroidFavouritePort favouritePort;
    private io.github.gjaku1031.pocketop.favourite.FavouriteRuns favourites;

    /** 즐겨찾기 타일이 우분투에서 하는 일 (#157). 메인 스레드에서 */
    public io.github.gjaku1031.pocketop.favourite.AndroidFavouritePort favouritePort() {
        if (favouritePort == null) favouritePort = new io.github.gjaku1031.pocketop.favourite.AndroidFavouritePort(text -> toast(PhoneHeadline.Toast.WARN, text));
        return favouritePort;
    }

    /** 즐겨찾기 타일을 누른 뒤 (#157). 메인 스레드에서 */
    public io.github.gjaku1031.pocketop.favourite.FavouriteRuns favourites() {
        if (favourites == null) favourites = new io.github.gjaku1031.pocketop.favourite.FavouriteRuns(favouritePort());
        return favourites;
    }

    /** 폰 머리줄의 잠깐 알림. 아무 스레드에서. 화면이 뜬 적이 없으면 보일 곳이 없다 */
    private void toast(PhoneHeadline.Toast kind, String text) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> { Session s = Session.ifMade(); if (s != null) s.headline().toast(kind, text); });
    }

    private io.github.gjaku1031.pocketop.notify.SideAlerts sideAlerts;

    /**
     * 오른쪽 칸의 알림 목록 (#195). 아무 스레드에서.
     *
     * @return 프로세스에 하나인 목록
     */
    public synchronized io.github.gjaku1031.pocketop.notify.SideAlerts sideAlerts() {
        if (sideAlerts == null) sideAlerts = new io.github.gjaku1031.pocketop.notify.SideAlerts();
        return sideAlerts;
    }

    /** 메인 스레드에서 ({@code ActualRefreshFeed.of}) */
    public io.github.gjaku1031.pocketop.pacesetter.ActualRefresh actualRefresh() {
        if (actualRefresh == null) actualRefresh = new io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed(this, pacesetter(), monitor());
        return actualRefresh.rate();
    }
}
