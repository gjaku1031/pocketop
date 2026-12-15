package io.github.gjaku1031.pocketop;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.capability.Capabilities;
import io.github.gjaku1031.pocketop.capability.Capability;
import io.github.gjaku1031.pocketop.capability.DexWatch;
import io.github.gjaku1031.pocketop.childlimit.ChildProcessLimitKeeper;
import io.github.gjaku1031.pocketop.extension.Extensions;
import io.github.gjaku1031.pocketop.extension.Market;
import io.github.gjaku1031.pocketop.extension.MarketDesk;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.guest.GuestInstall;
import io.github.gjaku1031.pocketop.guest.GuestManifest;
import io.github.gjaku1031.pocketop.guest.GuestState;
import io.github.gjaku1031.pocketop.guest.GuestWork;
import io.github.gjaku1031.pocketop.media.MediaPermission;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.notice.PhoneModal;
import io.github.gjaku1031.pocketop.pacesetter.Monitor;
import io.github.gjaku1031.pocketop.pacesetter.MonitorFeed;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.pacesetter.SecureSettingsGrant;
import io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.SettingEffects;
import io.github.gjaku1031.pocketop.setup.DesktopStep;
import io.github.gjaku1031.pocketop.setup.ExtensionPicks;
import io.github.gjaku1031.pocketop.setup.Guide;
import io.github.gjaku1031.pocketop.setup.GuideViews;
import io.github.gjaku1031.pocketop.setup.PermissionRows;
import io.github.gjaku1031.pocketop.setup.UbuntuStep;
import io.github.gjaku1031.pocketop.setup.WirelessStep;
import io.github.gjaku1031.pocketop.text.GuestLanguage;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Theme;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 설치 가이드의 화면 (#24·#26, ADR-0043·0044). 차례는 {@link Guide} 가 정하고, 단계마다의 일은 있던 것을 부른다: 권한은 {@link PermissionRows},
 * 우분투와 데스크탑은 {@link GuestInstall}, 페어링은 {@link MonitorPacesetter}, 추천 확장은 {@link MarketDesk}, 복원은 폰 화면. 나가도 설치는 이어지고, 앱을 다시 열면 하던 단계에서 뜬다.
 */
public class GuideActivity extends Activity {
    /** '백업에서 가져오기' 를 골랐다: 파일 창과 비밀번호 창이 있는 {@link PocketopActivity} 가 이어서 한다 */
    static final int RESULT_RESTORE = RESULT_FIRST_USER;
    /** 진행은 받는 바이트마다 온다 (ms) */
    private static final long REDRAW_MS = 500;
    /** 무선 디버깅 단계를 다시 읽는 사이 (ms). 보이는 것이 여섯 군데서 오고 그중 권한과 개발자 옵션은 바뀌어도 알려 주지 않는다 */
    private static final long LOOK_MS = 1000;

    private Guide guide;
    private GuestInstall installer;
    private GuideViews views;
    private GuideViews.Page page;
    private Guide.Step now;
    /** 설정에서 다시 연 것: 적어 둔 자리를 건드리지 않는다 */
    private boolean again;
    /** 모바일 데이터로 받을지 묻고 있다 */
    private boolean askingMetered;
    /** 우분투·데스크탑 단계의 진행 줄 (도는 동안만) */
    private TextView doing;
    private ProgressBar bar;
    /** 지금 화면에 멈추기 단추가 있다 */
    private boolean stoppableDrawn;
    /** 무선 디버깅 단계에 그려 둔 것 */
    private Wireless wirelessDrawn;
    /** 추천 확장 단계 (#38) */
    private final ExtensionPicks picks = new ExtensionPicks();
    private MarketDesk desk;
    /** 그 단계에 그려 둔 것, 그리고 그때 돌던 우분투 일 (없으면 null) */
    private MarketDesk.State marketDrawn;
    private String otherDrawn;
    private Runnable unwatch;
    private PhoneModal modal;
    /** 데스크탑 단계의 케이블 글 (#143). 다른 단계면 null */
    private TextView cable;
    private Monitor monitor;
    /** 모니터를 꽂으면 그 자리에서 사라진다. 줄 하나만 바꾼다: 통째로 다시 그리면 누르던 단추가 사라진다 */
    private final Runnable monitorLook = () -> { if (cable != null) cable.setVisibility(monitor.connected() ? View.GONE : View.VISIBLE); };

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable redraw = this::progressed;
    private final GuestInstall.Listener installing = () -> {
        if (!main.hasCallbacks(redraw)) main.postDelayed(redraw, REDRAW_MS);
    };
    /** 달라졌을 때만 그린다: 통째로 다시 그리면 누르던 단추가 사라진다 */
    private final Runnable lookAgain = () -> { if (wirelessLook().equals(wirelessDrawn)) watchWireless(); else draw(); };
    private final Runnable marketLook = () -> { if (now == Guide.Step.EXTENSIONS && !desk.state().equals(marketDrawn)) draw(); };
    private final Consumer<String> settings = key -> { if (key.equals(PocketopSettings.LANGUAGE)) draw(); };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        guide = Guide.of(this);
        installer = GuestInstall.get(this);
        views = new GuideViews(this);
        page = GuideViews.page(this);
        again = !guide.pending();
        now = again ? guide.steps().get(0) : guide.step();
        desk = ((PocketopApp) getApplication()).market();
        monitor = MonitorFeed.of(this).monitor();
        modal = new PhoneModal(this, AndroidNotices.of(this));
        if (now == Guide.Step.EXTENSIONS) desk.opened();
        Log.i(PocketopActivity.TAG, "설치 가이드: " + now + (again ? " (다시 보기)" : ""));
    }

    @Override protected void onStart() {
        super.onStart();
        installer.addListener(installing);
        SettingEffects.of(this).addObserver(settings);
        monitor.listen(monitorLook);
        unwatch = desk.watch(() -> { main.removeCallbacks(marketLook); main.post(marketLook); });
        askHere();
    }

    @Override protected void onStop() {
        installer.removeListener(installing);
        main.removeCallbacks(redraw);
        main.removeCallbacks(lookAgain);
        unwatch.run();
        main.removeCallbacks(marketLook);
        modal.stop();
        SettingEffects.of(this).removeObserver(settings);
        monitor.unlisten(monitorLook);
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        // 앱이 죽었다 이 화면부터 살아나면 끊긴 설치를 이어 줄 서비스가 아직 없다. 안드로이드 설정에 다녀왔으면 권한과 빈자리도 다시 읽는다
        PocketopService.refreshForeground(this);
        draw();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == MediaPermission.REQUEST) MediaPermission.answered(this);
    }

    // ================= 차례 =================
    private void go(Guide.Step to) {
        now = to;
        askingMetered = false;
        if (!again) guide.at(to);
        Log.i(PocketopActivity.TAG, "설치 가이드: " + to);
        if (to == Guide.Step.EXTENSIONS) desk.opened();   // 앞 단계에서 우분투와 데스크탑이 생겼을 수 있다
        askHere();
        draw();
    }

    /** 확장 설치의 허용을 이 화면에서 묻는다: 폰 화면은 뒤에 가려 있다. 설치를 시켜 두고 다음 단계로 넘어가도 묻는다 */
    private void askHere() { if (now.compareTo(Guide.Step.EXTENSIONS) >= 0) modal.start(); else modal.stop(); }

    private void next() {
        if (now == Guide.Step.PERMISSIONS) askNotices();   // 단추를 누르지 않고 넘어가도 여기서 채널을 만든다: 뒤의 설치 진행이 알림에 뜬다
        Guide.Step to = guide.after(now);
        if (to != null) { go(to); return; }
        if (!again) guide.finish();
        finish();
    }

    /** 나가면 홈이고, 마치지 않았으면 앱을 다시 열 때 이 단계에서 뜬다 */
    @Override public void onBackPressed() {
        Guide.Step to = guide.before(now);
        if (to != null) go(to); else leave();
    }

    private void leave() {
        guide.releaseNotices();   // 홈은 서비스가 있어야 제대로 돈다
        finish();
    }

    /** 첫 알림 채널을 만든다 (서비스가 뜨면서): 안드로이드 13+ 는 이때 알림을 물어본다 */
    private void askNotices() {
        if (!guide.holdsNotices()) return;
        guide.releaseNotices();
        PocketopService.refreshForeground(this);
    }

    // ================= 그리기 =================
    private void draw() {
        LinearLayout body = page.body();
        body.removeAllViews();
        page.buttons().removeAllViews();
        doing = null;
        bar = null;
        cable = null;
        main.removeCallbacks(lookAgain);
        List<Guide.Step> steps = guide.steps();
        page.title().setText(Texts.get(R.string.guide_title, steps.indexOf(now) + 1, steps.size(), title(now)));
        if (guide.before(now) != null) button(Texts.get(R.string.guide_back), Theme.SURFACE0, Theme.TEXT, this::onBackPressed);
        switch (now) {
            case DEVICE: device(body); break;
            case PERMISSIONS:
                para(Texts.get(R.string.guide_permissions_intro));
                new PermissionRows(this).addTo(body, guide.holdsNotices() ? () -> { askNotices(); draw(); } : null);
                nextButton(R.string.guide_next);
                break;
            case CRASH_REPORT:
                para(Texts.get(R.string.guide_crash_text));
                para(Texts.get(R.string.crash_notice));
                button(Texts.get(R.string.guide_crash_no), Theme.SURFACE0, Theme.TEXT, () -> answerCrash(false));
                button(Texts.get(R.string.guide_crash_yes), Theme.BLUE, Theme.CRUST, () -> answerCrash(true));
                break;
            case UBUNTU: ubuntu(); break;
            case DEX: dex(); break;
            case WIRELESS: wireless(); break;
            case DESKTOP: desktop(); break;
            case EXTENSIONS: extensions(); break;
            case EXTRAS: extras(); break;
        }
    }

    private static String title(Guide.Step s) {
        switch (s) {
            case DEVICE: return Texts.get(R.string.guide_device);
            case PERMISSIONS: return Texts.get(R.string.setup_title);
            case CRASH_REPORT: return Texts.get(R.string.guide_crash);
            case DEX: return Texts.get(R.string.guide_dex);
            case WIRELESS: return Texts.get(R.string.home_wireless);
            case DESKTOP: return Texts.get(R.string.home_desktop);
            case EXTENSIONS: return Texts.get(R.string.guide_extensions);
            case EXTRAS: return Texts.get(R.string.guide_extras);
            default: return Texts.get(R.string.settings_group_ubuntu);
        }
    }

    private void answerCrash(boolean send) {
        PocketopSettings.setCrashReports(this, send);
        SettingEffects.of(this).changed(PocketopSettings.CRASH_REPORTS);
        next();
    }

    private void device(LinearLayout body) {
        para(Texts.get(R.string.guide_intro));
        body.addView(views.heading(Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE));
        para(Texts.get(Capabilities.confirmed() ? R.string.capability_confirmed : R.string.capability_unconfirmed_line));
        Capabilities.of(this).tellUnconfirmed();   // 여기서 알렸으니 홈의 머리줄은 되풀이하지 않는다
        Capabilities.of(this).table().rows().forEach((c, v) -> { if (v.no()) para(Texts.get(R.string.guide_unsupported, Texts.get(c.label), v.why())); });

        PocketopSettings.Choice language = (PocketopSettings.Choice) PocketopSettings.item(PocketopSettings.LANGUAGE);
        body.addView(views.heading(language.label()));
        LinearLayout row = new LinearLayout(this);
        for (int i = 0; i < language.values.length; i++) {
            String value = language.values[i];
            boolean on = value.equals(PocketopSettings.language(this));
            // 설정 화면과 같은 명령 (ADR-0035). 바뀌면 settings 가 다시 그린다
            row.addView(views.pill(language.label(i), on ? Theme.BLUE : Theme.SURFACE0, on ? Theme.CRUST : Theme.TEXT,
                    () -> PocketopMcp.get(this).screen.run(SettingsPage.SET, () -> SettingsPage.set(PocketopSettings.LANGUAGE, value), reply -> {
                        if (reply.error) Log.w(PocketopActivity.TAG, "설치 가이드: 언어를 바꾸지 못함");
                    })), GuideViews.wrap());
        }
        body.addView(row);
        nextButton(R.string.guide_start);
    }

    // ================= 우분투 =================
    private UbuntuStep look() {
        GuestState g = GuestState.read();
        // 데스크탑은 다음 단계의 일이다: 까는 동안 돌아와도 우분투는 다 된 것으로 보인다
        boolean desktop = installer.running() && installer.job() == GuestInstall.Job.DESKTOP;
        return UbuntuStep.of(GuestWork.PROCESS.now() != null && !desktop, installer.replaces(), g.stage1Done(), g.stage1Interrupted(), installer.freeBytes(), GuestManifest.STAGE1_FREE);
    }

    private void ubuntu() {
        UbuntuStep look = look();
        if (look == UbuntuStep.READY) {
            para(Texts.get(R.string.guide_ubuntu_ready));
            nextButton(R.string.guide_next);
            return;
        }
        para(Texts.get(R.string.guide_ubuntu_intro));
        if (look == UbuntuStep.WORKING) { working(); return; }
        if (look == UbuntuStep.BROKEN) {
            para(Texts.get(R.string.guide_ubuntu_broken));
            button(Texts.get(R.string.guide_home), Theme.BLUE, Theme.CRUST, this::leave);
            return;
        }
        String failed = installer.error() != null ? installer.error() : ((PocketopApp) getApplication()).backups().failed();
        if (failed != null) warn(Texts.get(R.string.guide_ubuntu_failed, failed));
        GuestInstall.Job job = look == UbuntuStep.CONTINUE ? GuestInstall.Job.REFRESH : GuestInstall.Job.BASE;
        if (askingMetered && look != UbuntuStep.SHORT) { askMetered(GuestManifest.STAGE1_DOWNLOAD, job); return; }
        if (look == UbuntuStep.CONTINUE) {
            para(Texts.get(R.string.guide_ubuntu_cut));
            pill(R.string.guide_ubuntu_continue, true, () -> start(job));
            return;
        }
        para(Texts.get(R.string.guide_ubuntu_space, size(GuestManifest.STAGE1_FREE), size(installer.freeBytes()), size(GuestManifest.STAGE1_DOWNLOAD)));
        if (look == UbuntuStep.SHORT)
            warn(Texts.get(R.string.guide_ubuntu_short, size(UbuntuStep.more(GuestManifest.STAGE1_FREE, installer.freeBytes()))));
        pill(R.string.job_name_base, true, look == UbuntuStep.SHORT ? null : () -> start(job));
        para(Texts.get(R.string.guide_restore_text));
        pill(R.string.guide_restore, false, this::restore);
    }

    private void askMetered(long download, GuestInstall.Job job) {
        para(Texts.get(R.string.guide_metered, size(download)));
        pill(R.string.guide_metered_yes, true, () -> { guide.agreeMetered(now); start(job); });
        pill(R.string.guide_metered_no, false, () -> { askingMetered = false; draw(); });
    }

    private void start(GuestInstall.Job job) {
        // 끊긴 마무리도 패키지를 받는다
        if (!guide.meteredAgreed(now) && getSystemService(ConnectivityManager.class).isActiveNetworkMetered()) {
            askingMetered = true;
            draw();
            return;
        }
        askingMetered = false;
        if (job == GuestInstall.Job.BASE) guide.installing();
        // 이 화면은 우분투가 없을 때만 까니 남길 홈도 없지만, 있다면 남기는 쪽으로
        if (!installer.start(job, true)) Log.w(PocketopActivity.TAG, "설치 가이드: 다른 우분투 일이 돌고 있어 시작하지 못함");
        draw();
    }

    private void restore() {
        guide.restoring();
        setResult(RESULT_RESTORE);
        finish();
    }

    private void working() {
        doing = views.heading("");
        page.body().addView(doing);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        page.body().addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        para(Texts.get(R.string.guide_ubuntu_leave));
        stoppableDrawn = installer.replaceStoppable();
        if (stoppableDrawn) pill(R.string.settings_ubuntu_stop, false, () -> { installer.cancelReplace(); draw(); });
        // 데스크탑 뒤의 단계는 설치를 기다리지 않는다
        if (now == Guide.Step.DESKTOP) nextButton(R.string.guide_next);
        else button(Texts.get(R.string.guide_home), Theme.BLUE, Theme.CRUST, this::leave);
        fill();
    }

    private void fill() {
        long total = installer.total();
        boolean install = installer.running();
        String other = GuestWork.PROCESS.now();
        doing.setText(install ? installer.progress() : other == null ? "" : other);
        bar.setIndeterminate(!install || total <= 0);
        if (install && total > 0) bar.setProgress((int) Math.min(100, installer.done() * 100 / total));
    }

    /** 멈출 수 있는지까지 그대로면 줄만 고친다: 통째로 다시 그리면 누르던 단추가 사라진다 */
    private void progressed() {
        if (now == Guide.Step.EXTENSIONS) {   // 기다리던 데스크탑이 다 깔렸거나, 막 돌기 시작했다
            if (Objects.equals(otherWork(), otherDrawn)) return;
            if (otherWork() == null) desk.opened();
            draw();
            return;
        }
        if (now != Guide.Step.UBUNTU && now != Guide.Step.DESKTOP) return;
        boolean working = now == Guide.Step.UBUNTU ? look() == UbuntuStep.WORKING : desktopLook() == DesktopStep.WORKING;
        if (doing == null && !working) return;
        if (doing == null || !working || installer.replaceStoppable() != stoppableDrawn) draw();
        else fill();
    }

    // ================= DeX · 무선 디버깅 · 데스크탑 (#26) =================
    private void dex() {
        boolean renewed = DexWatch.renewed(this);
        para(Texts.get(renewed ? R.string.guide_dex_intro_renewed : R.string.guide_dex_intro));
        if (DexWatch.on(this)) warn(Texts.get(R.string.guide_dex_on));
        page.body().addView(views.picture(line(R.string.guide_dex_devices, R.string.guide_tap), line(R.string.guide_dex_row, R.string.guide_tap),
                renewed ? line(R.string.guide_dex_display, R.string.guide_dex_mirror) : line(R.string.guide_dex_auto, R.string.guide_tap_off)));
        pill(R.string.guide_open_settings, true, () -> open(DexWatch.settings()));
        para(Texts.get(R.string.guide_dex_done));
        nextButton(R.string.guide_next);
    }

    /**
     * 무선 디버깅 단계가 읽는 것 모두.
     * @param detail  페어링 일꾼의 마지막 설명 (실패한 까닭)
     * @param on      폰의 무선 디버깅이 켜져 있다
     * @param limited 자식 프로세스 한도가 아직 있다
     * @param granted 재부팅 뒤 무선 디버깅을 다시 켤 권한을 받았다
     */
    private record Wireless(WirelessStep step, PacesetterStatus pacer, String detail, boolean on, boolean limited, boolean granted) { }

    private Wireless wirelessLook() {
        MonitorPacesetter p = MonitorPacesetter.of(this);
        WirelessStep step = WirelessStep.of(new WirelessStep.Phone(!Capabilities.of(this).table().get(Capability.WIRELESS_DEBUGGING).no(), PocketopSettings.wirelessUse(this),
                p.pairing() == MonitorPacesetter.Pairing.PAIRED, GuestState.read().stage1Done(), PermissionRows.notificationsOn(this),
                Settings.Global.getInt(getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1, p.status()));
        return new Wireless(step, p.status(), p.detail(), WirelessDebugging.on(this), ChildProcessLimitKeeper.of(this).status().limited(),
                checkSelfPermission(SecureSettingsGrant.PERMISSION) == PackageManager.PERMISSION_GRANTED);
    }

    private void watchWireless() {
        main.removeCallbacks(lookAgain);
        main.postDelayed(lookAgain, LOOK_MS);
    }

    private void wireless() {
        Wireless look = wirelessLook();
        wirelessDrawn = look;
        watchWireless();
        para(Texts.get(R.string.guide_wireless_intro));
        switch (look.step) {
            case IMPOSSIBLE: warn(Capabilities.of(this).table().get(Capability.WIRELESS_DEBUGGING).why()); break;
            case NOT_USED:
                warn(PacesetterStatus.NOT_USED.message());
                pill(R.string.setting_wireless_use, true, this::useWireless);
                break;
            case DONE: wirelessDone(look); return;
            case NO_UBUNTU: warn(PacesetterStatus.NO_GUEST.message()); break;
            case PREPARING: para(PacesetterStatus.INSTALLING.message()); break;
            case NO_NOTICES:
                warn(Texts.get(R.string.guide_wireless_notices));
                pill(R.string.guide_wireless_notices_open, true, () -> open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
                break;
            case DEVELOPER: developer(); break;
            case CODE:
                pairing(look);
                if (look.detail.isEmpty()) pill(R.string.guide_pair_again, false, this::pair);   // 코드를 받아 페어링하는 동안은 다시 시작할 수 없다
                break;
            case PAIR:
                pairing(look);
                pill(R.string.settings_pair, true, this::pair);
                break;
        }
        para(Texts.get(R.string.guide_wireless_skip_text));
        button(Texts.get(R.string.guide_skip), Theme.SURFACE0, Theme.TEXT, this::next);
    }

    private void wirelessDone(Wireless look) {
        body(views.heading(Texts.get(R.string.settings_pair_done)));
        if (look.limited) {
            if (look.on) para(Texts.get(R.string.guide_wireless_limit_wait));
            else warn(PacesetterStatus.WIRELESS_OFF.message());
        } else para(Texts.get(R.string.guide_wireless_limit_ok));
        para(Texts.get(look.granted ? R.string.guide_wireless_return_ok : R.string.guide_wireless_return_wait));
        if (!look.on) pill(R.string.guide_open_developer, false, () -> MonitorPacesetter.of(this).openWirelessDebugging());
        nextButton(R.string.guide_next);
    }

    private void developer() {
        para(Texts.get(R.string.guide_developer_text));
        GuideViews.Line build = line(R.string.guide_developer_build, R.string.guide_developer_tap);
        // 삼성만 한 칸 더 들어간다
        page.body().addView(Build.MANUFACTURER.equalsIgnoreCase("samsung") ? views.picture(line(R.string.guide_developer_software, R.string.guide_tap), build) : views.picture(build));
        pill(R.string.guide_developer_open, true, () -> open(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)));
    }

    private void pairing(Wireless look) {
        // 실패한 까닭은 일꾼이 쥔다. 알림에도 같은 글이 있다
        boolean failed = look.pacer == PacesetterStatus.NOT_PAIRED || look.pacer == PacesetterStatus.FAILED;
        if (failed && !look.detail.isEmpty()) warn(look.detail);
        else if (look.step == WirelessStep.CODE) body(views.heading(look.detail.isEmpty() ? PacesetterStatus.PAIRING.sub() : look.detail));
        para(look.step == WirelessStep.CODE ? PacesetterStatus.PAIRING.message() : Texts.get(R.string.guide_pair_text));
        page.body().addView(views.picture(line(R.string.home_wireless, R.string.guide_pair_tap_on), line(R.string.guide_pair_row, R.string.guide_tap),
                line(R.string.guide_pair_notice, R.string.guide_pair_tap_code)));
    }

    private void pair() {
        MonitorPacesetter.of(this).startPairing();
        draw();
    }

    /** 설정 화면의 스위치와 같은 명령 (ADR-0035) */
    private void useWireless() {
        PocketopMcp.get(this).screen.run(SettingsPage.SET, () -> SettingsPage.set(PocketopSettings.WIRELESS_USE, "on"), reply -> {
            if (reply.error) Log.w(PocketopActivity.TAG, "설치 가이드: 무선 디버깅 쓰기를 켜지 못함");
        });
    }

    private DesktopStep desktopLook() {
        GuestState g = GuestState.read();
        boolean paired = PocketopSettings.wirelessUse(this) && MonitorPacesetter.of(this).pairing() == MonitorPacesetter.Pairing.PAIRED;
        return DesktopStep.of(GuestWork.PROCESS.now() != null, g.desktopUsable(), g.stage1Done(), paired, g.desktopInterrupted(), installer.freeBytes(), installer.desktopFree());
    }

    private void desktop() {
        DesktopStep look = desktopLook();
        para(Texts.get(R.string.guide_desktop_intro));
        cable = views.para(Texts.get(R.string.guide_cable));
        body(cable);
        monitorLook.run();
        switch (look) {
            case WORKING: working(); return;
            case READY:
                body(views.heading(Texts.get(R.string.guide_desktop_ready)));
                nextButton(R.string.guide_next);
                return;
            case NO_UBUNTU: warn(Texts.get(R.string.install_need_ubuntu)); break;
            case NO_WIRELESS:
                warn(Texts.get(R.string.home_desktop_wireless));
                para(Texts.get(R.string.guide_desktop_blocked));
                pill(R.string.ubuntu_desktop_title, true, null);
                pill(R.string.guide_desktop_to_wireless, false, () -> go(Guide.Step.WIRELESS));
                break;
            default: installDesktop(look); break;
        }
        para(Texts.get(R.string.guide_desktop_later));
        button(Texts.get(R.string.guide_skip), Theme.SURFACE0, Theme.TEXT, this::next);
    }

    private void installDesktop(DesktopStep look) {
        if (installer.error() != null && installer.job() == GuestInstall.Job.DESKTOP) warn(Texts.get(R.string.guide_ubuntu_failed, installer.error()));
        if (askingMetered && look != DesktopStep.SHORT) { askMetered(GuestManifest.desktopDownload(GuestLanguage.code()), GuestInstall.Job.DESKTOP); return; }
        long need = installer.desktopFree(), free = installer.freeBytes();
        para(Texts.get(R.string.guide_ubuntu_space, size(need), size(free), size(GuestManifest.desktopDownload(GuestLanguage.code()))));
        if (look == DesktopStep.SHORT) warn(Texts.get(R.string.guide_ubuntu_short, size(UbuntuStep.more(need, free))));
        pill(look == DesktopStep.CONTINUE ? R.string.guide_ubuntu_continue : R.string.ubuntu_desktop_title, true,
                look == DesktopStep.SHORT ? null : () -> start(GuestInstall.Job.DESKTOP));
    }

    // ================= 추천 확장 (#38, 결정 51·93·94) =================
    /** 확장을 깔 수 없게 하는 우분투 일 */
    private String otherWork() { return ((PocketopApp) getApplication()).guestWork(); }

    private void extensions() {
        MarketDesk.State s = marketDrawn = desk.state();
        String other = otherDrawn = otherWork();
        Market m = s.market();
        para(Texts.get(R.string.guide_extensions_intro));
        for (Extensions.Result r : s.results()) {
            if (r.done()) body(views.heading(r.title())); else warn(r.title());
            for (String line : r.lines()) para(line);
        }
        if (s.job() != null) {
            body(views.heading(MarketWords.job(s.job())));
            pill(R.string.market_cancel, false, desk::cancel);
        } else if (s.busy()) para(Texts.get(R.string.market_busy));
        boolean free = !s.busy() && other == null;
        List<Market.Item> starters = m == null ? List.of() : ExtensionPicks.starters(m), others = m == null ? List.of() : ExtensionPicks.others(m);
        // 목록에서 온 것이 없으면 까닭을 말한다. 앱에 실려 나오는 것은 목록을 못 받아도 있다
        if (starters.isEmpty() && others.stream().allMatch(i -> i.feature != null)) {
            if (m == null || s.refreshing()) para(Texts.get(R.string.market_refreshing));
            else if (m.problem() != null) para(FailureText.text(m.problem()));
            else if (others.isEmpty()) para(Texts.get(R.string.guide_extensions_none));
        }
        if (other != null && !(starters.isEmpty() && others.isEmpty())) warn(Texts.get(R.string.ext_why_other_work, other));
        if (!starters.isEmpty()) {
            body(views.heading(Texts.get(R.string.guide_starters)));
            para(Texts.get(R.string.guide_starters_text));
            for (Market.Item i : starters) offer(i, free);
            boolean none = starters.stream().noneMatch(picks::on);
            pick(Texts.get(R.string.guide_starters_none), none, free ? () -> { picks.noStarter(); draw(); } : null);
        }
        if (!others.isEmpty()) body(views.heading(Texts.get(R.string.guide_extensions_more)));
        for (Market.Item i : others) offer(i, free);
        boolean any = starters.stream().anyMatch(ExtensionPicks::can) || others.stream().anyMatch(ExtensionPicks::can);
        if (any) {
            List<Market.Item> chosen = picks.chosen(m);
            page.body().addView(views.pill(Texts.get(R.string.guide_extensions_install, chosen.size()), Theme.BLUE, Theme.CRUST,
                    free && !chosen.isEmpty() ? () -> desk.installAll(m, chosen) : null), GuideViews.wrap());
        }
        para(Texts.get(R.string.guide_extensions_later));
        if (any && s.job() == null && s.results().isEmpty()) button(Texts.get(R.string.guide_skip), Theme.SURFACE0, Theme.TEXT, this::next);
        else nextButton(R.string.guide_next);
    }

    /** 권하는 확장 하나: 고르는 단추, 한 줄 설명, 깔 수 없으면 까닭 */
    private void offer(Market.Item i, boolean free) {
        String name = i.installed == null ? i.name : i.name + " · " + Texts.get(R.string.market_mark_installed);
        pick(name, picks.on(i), free && ExtensionPicks.can(i) ? () -> { picks.press(i); draw(); } : null);
        if (!i.summary.isEmpty()) para(i.summary);
        if (i.installed == null && i.why != null) para(i.why);
    }

    private void pick(String name, boolean on, Runnable press) {
        page.body().addView(views.pill((on ? "● " : "○ ") + name, on ? Theme.BLUE : Theme.SURFACE0, on ? Theme.CRUST : Theme.TEXT, press), GuideViews.wrap());
    }

    /** 안내만 한다: 여기서 켜고 끄는 것은 없다 */
    private void extras() {
        para(Texts.get(R.string.guide_extras_intro));
        card(Texts.get(R.string.setting_auto_start), PocketopSettings.autoStart(this) ? R.string.home_wireless_on : R.string.home_wireless_off, R.string.settings_auto_start_sub);
        nextButton(R.string.guide_finish);
    }

    private void card(String name, int state, int why) {
        body(views.heading(name + " · " + Texts.get(state)));
        para(Texts.get(why));
    }

    // ================= 도구 =================
    private void open(Intent screen) {
        try {
            startActivity(screen);
        } catch (RuntimeException e) {
            // 제조사가 그 화면을 뺐거나 막았으면 설정의 첫 화면으로: 어디로 들어가는지는 그림이 말한다
            Log.w(PocketopActivity.TAG, "설치 가이드: 설정 화면을 열지 못함 " + screen.getAction(), e);
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private static GuideViews.Line line(int text, int tap) { return new GuideViews.Line(Texts.get(text), Texts.get(tap)); }

    private void body(View v) { page.body().addView(v); }

    private void warn(String s) { body(views.text(s, 15, Theme.YELLOW, true)); }

    private void para(String s) { page.body().addView(views.para(s)); }

    private void pill(int label, boolean strong, Runnable press) {
        page.body().addView(views.pill(Texts.get(label), strong ? Theme.BLUE : Theme.SURFACE0, strong ? Theme.CRUST : Theme.TEXT, press), GuideViews.wrap());
    }

    private void nextButton(int label) { button(Texts.get(label), Theme.BLUE, Theme.CRUST, this::next); }

    private void button(String label, int bg, int fg, Runnable press) { page.buttons().addView(views.pill(label, bg, fg, press), GuideViews.wrap()); }

    private static String size(long bytes) {
        long mb = Math.max(0, bytes) >> 20;
        return mb < 1024 ? mb + " MB" : String.format(Texts.locale(), "%.1f GB", mb / 1024f);
    }
}
