package io.github.gjaku1031.pocketop;

import android.app.Application;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.report.DebugFiles;
import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 앱 전체에서 쓰는 Context 를 우분투 런타임과 화면 틀 글꼴에 넘긴다. 프로세스에 하나인 설정 반영 표를 쥔다.
 * 기능·명령이 위 층의 일(서비스 띄우기, 다시 띄우기)을 부탁하는 인터페이스를 구현한다: 기능은 이 클래스를 모르고 제 패키지의 {@code Host} 만 안다 (docs/layers.md 꼴 2·3)
 */
public class PocketopApp extends Application implements io.github.gjaku1031.pocketop.settings.SettingEffects.Host,
        io.github.gjaku1031.pocketop.media.MediaHost, io.github.gjaku1031.pocketop.guest.GuestInstall.Host,
        io.github.gjaku1031.pocketop.session.Session.Host, io.github.gjaku1031.pocketop.command.PocketopCommands.Host,
        io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.Host, io.github.gjaku1031.pocketop.pacesetter.AndroidWirelessReturn.Host,
        io.github.gjaku1031.pocketop.pacesetter.SlowPlug.Host, io.github.gjaku1031.pocketop.favourite.AndroidFavouritePort.Host,
        io.github.gjaku1031.pocketop.phonescreen.PhoneDarkFeed.Host {
    /** 설정 반영 표. 화면 없이 할 일은 여기 앱 Context 로, 화면 할 일은 PocketopActivity 가 붙인다. 처음 부를 때 만든다 */
    private io.github.gjaku1031.pocketop.settings.SettingEffects settingEffects;

    @Override public void onCreate() {
        super.onCreate();
        io.github.gjaku1031.pocketop.report.AndroidCrash.watch(this);   // 무엇보다 먼저: 아래에서 죽은 것도 남게
        io.github.gjaku1031.pocketop.text.Texts.init(this, io.github.gjaku1031.pocketop.settings.PocketopSettings.language(this));   // 글을 꺼내는 다른 것보다 먼저
        new io.github.gjaku1031.pocketop.settings.PocketopSettings(this);   // 쓰던 사람인지를 정한다: 이 앱이 파일을 남기기 전에 (firstValues)
        LinuxRuntime.init(this);
        io.github.gjaku1031.pocketop.ui.Fonts.init(getAssets());   // Theme 글꼴보다 먼저
        if (getPackageName().equals(getProcessName())) {
            // Windows 프로그램 준비 동안 데스크톱을 붙잡는 곳: 앱이 뜰 때의 마무리 확인보다 먼저
            io.github.gjaku1031.pocketop.guest.GuestInstall.desktopGate(DesktopGateOnScreen.get(this));
            // 안드로이드 설정에서 저장소 권한을 거뒀으면 스위치도 끈다: 거두면 앱 프로세스가 죽으므로 뜰 때 보면 된다. 껐는데 권한이 남아 있으면 또 내려놓는다
            if (io.github.gjaku1031.pocketop.phonefiles.PhoneFiles.tidy(this)) android.util.Log.i("Pocketop", "저장소 권한이 없어 폰 파일 쓰기를 끔");
            // 없앤 확장·마켓이 files 에 남긴 장부와 캐시와 알림 채널 (ADR-0069), 없앤 크래시 자동 보고의 파일, 없앤 업데이트 토큰. 화면을 막지 않게 뒷 스레드에서
            new Thread(() -> {
                java.util.List<String> gone = io.github.gjaku1031.pocketop.settings.RetiredAppFiles.sweep(getFilesDir());
                if (!gone.isEmpty()) android.util.Log.i("Pocketop", "없앤 기능의 앱 파일 치움: " + gone);
                io.github.gjaku1031.pocketop.report.AndroidCrash.sweep(this);
                io.github.gjaku1031.pocketop.update.RetiredUpdateToken.sweep(this);   // 앞 판의 업데이트 토큰 (결정 132)
                android.app.NotificationManager nm = getSystemService(android.app.NotificationManager.class);
                for (String ch : io.github.gjaku1031.pocketop.settings.RetiredAppFiles.CHANNELS) nm.deleteNotificationChannel(ch);   // 없앤 확장의 알림 채널
                io.github.gjaku1031.pocketop.door.DumpableCheck.log(this);   // 문 좁히기가 기대는 것 (ADR-0074)
            }, "pocketop-retired-app-files").start();
        }
    }

    /** 카메라·마이크가 장치를 열기 전 ({@link io.github.gjaku1031.pocketop.media.MediaHost}) */
    @Override public void mediaOpening() { PocketopService.mediaOpening(this); }

    /** 우분투의 긴 일을 시작할 때 ({@link io.github.gjaku1031.pocketop.guest.GuestInstall.Host}) */
    @Override public void keepAlive() { PocketopService.keepAlive(this); }

    /** 우분투가 다 꺼졌다 ({@link io.github.gjaku1031.pocketop.guest.GuestInstall.Host}): 기준 화면의 폰 연결에 알린다 */
    @Override public void ubuntuOff() { io.github.gjaku1031.pocketop.pacesetter.PhoneLinkFeed.of(this).ubuntuOff(); }

    /** 무선 디버깅 스스로 끄기가 끄기 전에 상주 셋을 본다 ({@link io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.Host}, 뒷 스레드) */
    @NotShown("로그")
    @Override public String residentMissing() {
        if (!io.github.gjaku1031.pocketop.shellworker.ShellWorker.of(this).answers()) return "일꾼 상주";
        if (!io.github.gjaku1031.pocketop.connectrace.ConnectRace.of(this).residentAnswers()) return "경주 상주";
        return io.github.gjaku1031.pocketop.shellinput.ShellInput.of(this).residentAnswers() ? null : "입력 상주";
    }

    /** Wi-Fi 가 붙었는데 상주가 없다 ({@link io.github.gjaku1031.pocketop.pacesetter.AndroidWirelessReturn.Host}, 메인 스레드) */
    @Override public void shellBack(@NotShown("로그") String why) {
        io.github.gjaku1031.pocketop.connectrace.ConnectRace.of(this).shellBack(why);
        io.github.gjaku1031.pocketop.shellinput.ShellInput.of(this).shellBack(why);
    }

    /** 무선 디버깅 스스로 끄기의 알림을 머리줄에 ({@link io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.Host}) */
    @Override public void wirelessAutoOffSaid(boolean warn, String text) {
        headline(warn ? io.github.gjaku1031.pocketop.headline.PhoneHeadline.Toast.WARN : io.github.gjaku1031.pocketop.headline.PhoneHeadline.Toast.INFO, text);
    }

    /** 즐겨찾기 타일의 일이 안 됐다 ({@link io.github.gjaku1031.pocketop.favourite.AndroidFavouritePort.Host}) */
    @Override public void favouriteWarned(String text) { headline(io.github.gjaku1031.pocketop.headline.PhoneHeadline.Toast.WARN, text); }

    /** 폰 머리줄의 잠깐 알림. 화면이 뜬 적이 없으면(세션이 없으면) 보일 곳이 없어 버린다 */
    private static void headline(io.github.gjaku1031.pocketop.headline.PhoneHeadline.Toast kind, String text) {
        io.github.gjaku1031.pocketop.session.Session s = io.github.gjaku1031.pocketop.session.Session.ifMade();
        if (s != null) s.headline().toast(kind, text);
    }

    /**
     * 연결 순간 경주의 목표 주사율 ({@link io.github.gjaku1031.pocketop.pacesetter.SlowPlug.Host}). 물러난 모니터(ADR-0075)면 대신 쓰는 주사율이다:
     * 케이블을 다시 꽂아도 목표로 붙지 않는다
     */
    @Override public int slowPlugTargetHz() {
        io.github.gjaku1031.pocketop.connectrace.HeldBack h = io.github.gjaku1031.pocketop.connectrace.ConnectRace.of(this).readHeldBack();
        return h.now() ? h.usedHz() : new io.github.gjaku1031.pocketop.settings.PocketopSettings(this).monitorHz();
    }

    /** 지금 붙은 모니터가 걸 수 있는 주사율 ({@link io.github.gjaku1031.pocketop.pacesetter.SlowPlug.Host}) */
    @Override public java.util.List<Integer> slowPlugRates() {
        return io.github.gjaku1031.pocketop.pacesetter.MonitorFeed.rates(io.github.gjaku1031.pocketop.pacesetter.MonitorFeed.of(this).display());
    }

    /**
     * 60Hz 로 붙었다고 머리줄에 경고로 알린다: 모니터 구석에도 같은 글이 뜨고 몇 초 뒤 사라진다 ({@link io.github.gjaku1031.pocketop.pacesetter.SlowPlug.Host}).
     * 폰 화면이 세션에 붙어 있을 때만: 모니터 구석 알림은 그 화면의 모니터 창이 띄운다
     */
    @Override public boolean slowPlugSaid(int nowHz, int targetHz) {
        io.github.gjaku1031.pocketop.session.Session s = io.github.gjaku1031.pocketop.session.Session.ifMade();
        if (s == null || !s.hasUi()) return false;
        s.headline().toast(io.github.gjaku1031.pocketop.headline.PhoneHeadline.Toast.WARN,
                io.github.gjaku1031.pocketop.text.Texts.get(R.string.monitor_slow_plug, nowHz + "Hz", targetHz + "Hz"));
        return true;
    }

    /** 폰 화면이 켜졌다는 답이 없다 ({@link io.github.gjaku1031.pocketop.phonescreen.PhoneDarkFeed.Host}): 폰이 어두워도 보이게 모니터 구석에도 뜨는 머리줄로 */
    @Override public void phoneDarkStuck() {
        headline(io.github.gjaku1031.pocketop.headline.PhoneHeadline.Toast.WARN, io.github.gjaku1031.pocketop.text.Texts.get(R.string.phone_dark_stuck));
    }

    /** 게스트의 주소 열기가 명령과 같은 되풀이 한도를 탄다 ({@link io.github.gjaku1031.pocketop.session.Session.Host}) */
    @Override public String guestTakesScreen() {
        return io.github.gjaku1031.pocketop.command.PocketopCommands.get(this).gate().takeScreen(io.github.gjaku1031.pocketop.command.Entrance.GUEST);
    }

    /** 가져오기·복원 뒤에 다시 띄운다. 종료 타일이 '나중에' 일로 한 복원이면 다시 띄우지 않는다 ({@link io.github.gjaku1031.pocketop.command.PocketopCommands.Host}) */
    @Override public void restartPocketop() {
        if (io.github.gjaku1031.pocketop.screen.settings.QuitLater.of(this).instead()) return;
        RestartActivity.restart(this);
    }

    /** 명령이 닿는 폰 화면: 화면 층의 구현을 넘긴다 ({@link io.github.gjaku1031.pocketop.command.PocketopCommands.Host}) */
    @Override public io.github.gjaku1031.pocketop.command.CommandScreen commandScreen() {
        return io.github.gjaku1031.pocketop.screen.ScreenFeatures.get(this);
    }

    /** 메인 스레드에서 ({@code SettingEffects.of}) */
    @Override public io.github.gjaku1031.pocketop.settings.SettingEffects settingEffects() {
        if (settingEffects == null) settingEffects = new io.github.gjaku1031.pocketop.settings.SettingEffects(new io.github.gjaku1031.pocketop.settings.SettingEffects.Apps() {
            private io.github.gjaku1031.pocketop.settings.PocketopSettings settings() { return new io.github.gjaku1031.pocketop.settings.PocketopSettings(PocketopApp.this); }
            @Override public void keepAwake() { PocketopService.start(PocketopApp.this); }
            // 기준 화면: 켜면 바로 걸고, 끄면 걸어 둔 것을 푼다
            @Override public void pacesetter() { io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.of(PocketopApp.this).setOn("on".equals(settings().getString(io.github.gjaku1031.pocketop.settings.PocketopSettings.PACESETTER))); }
            // 모니터 주사율: 120 이면 연결 순간 경주의 상주를 띄우고 60 이면 내린다 (다음에 꽂을 때부터)
            @Override public void monitorHz() { io.github.gjaku1031.pocketop.connectrace.ConnectRace.of(PocketopApp.this).settingChanged(); }
            // 게스트 마이크 (사용자 12-06 '마이크 고르기'): 쓰는 중이면 바로 바꾼다
            @Override public void mic() { io.github.gjaku1031.pocketop.media.Mic.of(PocketopApp.this).choiceChanged(); }
            // 웹캠 카메라·가로·세로 (사용자 12-06): 찍는 중이면 바로 바꾼다. 가로·세로는 장치 크기를 그대로 두고 그 프레임 가운데에 넣는다
            @Override public void camera() { io.github.gjaku1031.pocketop.camera.CameraFeed.get(PocketopApp.this).choiceChanged(); }
            // 우분투에는 다음에 켤 때 넘어간다 (text/GuestLanguage)
            // 무선 디버깅 스스로 끄기 (door-narrow 3): 켜면 이 폰의 "끄니 죽음" 표시를 지운다 (리뷰 R4)
            @Override public void wirelessAutoOff() { io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.of(PocketopApp.this).settingChanged(); }
            @Override public void phoneScreenOff() { io.github.gjaku1031.pocketop.phonescreen.PhoneDarkFeed.of(PocketopApp.this).dark().autoChanged(); }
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
            // 폰 파일 쓰기: 설정 명령·되돌리기로 값만 꺼도 권한을 내려놓는다
            @Override public void phoneFiles() { io.github.gjaku1031.pocketop.phonefiles.PhoneFiles.tidy(PocketopApp.this); }
            @Override public void videoDecode() { io.github.gjaku1031.pocketop.guest.GuestInstall.get(PocketopApp.this).videoDecodeChanged(); }
            @Override public void shellInput() { io.github.gjaku1031.pocketop.shellinput.ShellInput.of(PocketopApp.this).switched(); }
            // 무선 디버깅: 폰의 무선 디버깅도 같이 켜고 끈 뒤, 붙은 것을 치우거나 다시 붙는다. 되풀이로 붙는 다른 일(메모리 정리 등)은
            // 붙을 때마다 값을 읽는다. 켜지 못하면(권한 없음 등) 켜 달라고 알린다
            @Override public void wirelessUse() {
                boolean use = io.github.gjaku1031.pocketop.settings.PocketopSettings.wirelessUse(PocketopApp.this);
                io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.Failure why = io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.set(PocketopApp.this, use);
                android.util.Log.i("Pocketop", "무선 디버깅 스위치 → " + (use ? "켬" : "끔") + (why == null ? "" : " (폰의 스위치는 바꾸지 못함: " + why + ")"));
                if (use && why != null) io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.of(PocketopApp.this).remindWireless();
                io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.of(PocketopApp.this).useChanged();   // 상주를 내리기 전에: 내린 것을 죽음으로 보지 않게
                io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.of(PocketopApp.this).useChanged();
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

}
