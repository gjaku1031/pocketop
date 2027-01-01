package io.github.gjaku1031.pocketop;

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

import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.capability.Capabilities;
import io.github.gjaku1031.pocketop.capability.Capability;
import io.github.gjaku1031.pocketop.capability.Verdict;
import io.github.gjaku1031.pocketop.capability.DexWatch;
import io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit;
import io.github.gjaku1031.pocketop.childlimit.ChildProcessLimitKeeper;
import io.github.gjaku1031.pocketop.command.PocketopCommands;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.guest.GuestState;
import io.github.gjaku1031.pocketop.guest.GuestWork;
import io.github.gjaku1031.pocketop.media.MediaPermission;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.screen.notice.PhoneModal;
import io.github.gjaku1031.pocketop.pacesetter.Monitor;
import io.github.gjaku1031.pocketop.pacesetter.MonitorFeed;
import io.github.gjaku1031.pocketop.pacesetter.DebugFlag;
import io.github.gjaku1031.pocketop.pacesetter.DebugFlags;
import io.github.gjaku1031.pocketop.pacesetter.Known;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.pacesetter.SecureSettingsGrant;
import io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging;
import io.github.gjaku1031.pocketop.phonefiles.PhoneFiles;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.SettingEffects;
import io.github.gjaku1031.pocketop.setup.DesktopStep;
import io.github.gjaku1031.pocketop.setup.Guide;
import io.github.gjaku1031.pocketop.screen.guide.GuideViews;
import io.github.gjaku1031.pocketop.screen.guide.PermissionRows;
import io.github.gjaku1031.pocketop.setup.UbuntuStep;
import io.github.gjaku1031.pocketop.setup.WirelessStep;
import io.github.gjaku1031.pocketop.text.GuestLanguage;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Theme;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 설치 가이드의 화면 (ADR-0043·0044). 차례는 {@link Guide} 가 정하고, 단계마다의 일은 있던 것을 부른다: 권한은 {@link PermissionRows},
 * 우분투와 데스크탑은 {@link UbuntuSetup}, 페어링은 {@link MonitorPacesetter}, 복원은 폰 화면. 나가도 설치는 이어지고, 앱을 다시 열면 하던 단계에서 뜬다.
 */
public class GuideActivity extends io.github.gjaku1031.pocketop.screen.PhoneActivity {
    /** '백업에서 가져오기' 를 골랐다: 파일 창과 비밀번호 창이 있는 {@link PocketopActivity} 가 이어서 한다 */
    static final int RESULT_RESTORE = RESULT_FIRST_USER;
    /** 진행은 받는 바이트마다 온다 (ms) */
    private static final long REDRAW_MS = 500;
    /** 무선 디버깅 단계를 다시 읽는 사이 (ms). 보이는 것이 여섯 군데서 오고 그중 권한과 개발자 옵션은 바뀌어도 알려 주지 않는다 */
    private static final long LOOK_MS = 1000;

    private Guide guide;
    private UbuntuSetup installer;
    private GuideViews views;
    private GuideViews.Page page;
    private Guide.Step now;
    /** 설정에서 다시 연 것: 적어 둔 자리를 건드리지 않는다 */
    private boolean again;
    /** 모바일 데이터로 받을지 묻고 있다 */
    private boolean askingMetered;
    /** 이어서 하면 지워지는 것을 묻고 있다 */
    private boolean askingLoss;
    /** 지워져도 된다고 이번에 답한 것. 적어 두지 않는다 */
    private UbuntuSetup.Loss agreedLoss = UbuntuSetup.Loss.NONE;
    /** 우분투·데스크탑 단계의 진행 줄 (도는 동안만) */
    private TextView doing;
    private ProgressBar bar;
    /** 지금 화면에 멈추기 단추가 있다 */
    private boolean stoppableDrawn;
    /** 무선 디버깅 단계에 그려 둔 것 */
    private Wireless wirelessDrawn;
    private PhoneModal modal;
    /** 이 프로세스에서 가이드가 뜬 적이 있다 (메인 스레드) */
    static boolean opened;
    /** 케이블 글. 보이지 않는 단계면 null */
    private TextView cable;
    private Monitor monitor;
    /** 모니터를 꽂으면 그 자리에서 사라진다. 줄 하나만 바꾼다: 통째로 다시 그리면 누르던 단추가 사라진다 */
    private final Runnable monitorLook = () -> { if (cable != null) cable.setVisibility(monitor.connected() ? View.GONE : View.VISIBLE); };

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable redraw = this::progressed;
    private final UbuntuSetup.Listener installing = () -> {
        if (!main.hasCallbacks(redraw)) main.postDelayed(redraw, REDRAW_MS);
    };
    /** 달라졌을 때만 그린다: 통째로 다시 그리면 누르던 단추가 사라진다 */
    private final Runnable lookAgain = () -> { if (wirelessLook().equals(wirelessDrawn)) watchWireless(); else draw(); };
    private final Consumer<String> settings = key -> { if (key.equals(PocketopSettings.LANGUAGE)) draw(); };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        opened = true;
        guide = Guide.of(this);
        installer = UbuntuSetup.get(this);
        views = new GuideViews(this);
        page = GuideViews.page(this);
        again = !guide.pending();
        now = again ? guide.steps().get(0) : guide.step();
        monitor = MonitorFeed.of(this).monitor();
        modal = new PhoneModal(this, AndroidNotices.of(this));
        Log.i(PocketopActivity.TAG, "설치 가이드: " + now + (again ? " (다시 보기)" : ""));
    }

    @Override protected void onStart() {
        super.onStart();
        installer.addListener(installing);
        SettingEffects.of(this).addObserver(settings);
        monitor.listen(monitorLook);
        askHere();
    }

    @Override protected void onStop() {
        installer.removeListener(installing);
        main.removeCallbacks(redraw);
        main.removeCallbacks(lookAgain);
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
        if (code == PhoneFiles.REQUEST && PhoneFiles.granted(this)) phoneFiles();
    }

    /** 안드로이드의 권한을 받았다: 설정의 스위치도 켠다 (같은 명령, ADR-0035) */
    private void phoneFiles() {
        PocketopCommands.get(this).screen.run("phone_files_on", Map::of, reply -> {
            if (reply.error) Log.w(PocketopActivity.TAG, "설치 가이드: 폰 파일 쓰기를 켜지 못함");
            main.post(this::draw);
        });
    }

    // ================= 차례 =================
    private void go(Guide.Step to) {
        now = to;
        askingMetered = askingLoss = false;
        agreedLoss = UbuntuSetup.Loss.NONE;
        if (!again) guide.at(to);
        Log.i(PocketopActivity.TAG, "설치 가이드: " + to);
        askHere();
        draw();
    }

    /** 마지막 단계에서는 폰의 물음(허용 등)을 이 화면에서 묻는다: 폰 화면은 뒤에 가려 있다 */
    private void askHere() { if (now.compareTo(Guide.Step.EXTRAS) >= 0) modal.start(); else modal.stop(); }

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
                // 켠 뒤에 거두면 가상 머신까지 꺼지므로 우분투를 켜기 전에 고르게 한다
                if (installer.inVm()) new PermissionRows(this).addPhoneFiles(body);
                nextButton(R.string.guide_next);
                break;
            case UBUNTU: ubuntu(); break;
            case DEX: dex(); break;
            case WIRELESS: wireless(); break;
            case DESKTOP: desktop(); break;
            case EXTRAS: extras(); break;
        }
    }

    private static String title(Guide.Step s) {
        switch (s) {
            case DEVICE: return Texts.get(R.string.guide_device);
            case PERMISSIONS: return Texts.get(R.string.setup_title);
            case DEX: return Texts.get(R.string.guide_dex);
            case WIRELESS: return Texts.get(R.string.home_wireless);
            case DESKTOP: return Texts.get(R.string.home_desktop);
            case EXTRAS: return Texts.get(R.string.guide_extras);
            default: return Texts.get(R.string.settings_group_ubuntu);
        }
    }

    private void device(LinearLayout body) {
        para(Texts.get(R.string.guide_intro));
        body.addView(views.heading(Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE));
        para(Texts.get(Capabilities.confirmed() ? R.string.capability_confirmed : R.string.capability_unconfirmed_line));
        Capabilities.of(this).tellUnconfirmed();   // 여기서 알렸으니 홈의 머리줄은 되풀이하지 않는다
        Verdict vm = Capabilities.of(this).table().get(Capability.VIRTUAL_MACHINE);
        boolean impossible = vm != null && vm.no();
        if (impossible) warn(Texts.get(R.string.guide_vm_impossible, vm.why()));
        String memory = Capabilities.vmMemory();
        if (memory != null) para(memory);
        Capabilities.of(this).table().rows().forEach((c, v) -> { if (v.no() && c != Capability.VIRTUAL_MACHINE) para(Texts.get(R.string.guide_unsupported, Texts.get(c.label), v.why())); });

        PocketopSettings.Choice language = (PocketopSettings.Choice) PocketopSettings.item(PocketopSettings.LANGUAGE);
        body.addView(views.heading(language.label()));
        LinearLayout row = new LinearLayout(this);
        for (int i = 0; i < language.values.length; i++) {
            String value = language.values[i];
            boolean on = value.equals(PocketopSettings.language(this));
            // 설정 화면과 같은 명령 (ADR-0035). 바뀌면 settings 가 다시 그린다
            row.addView(views.pill(language.label(i), on ? Theme.BLUE : Theme.SURFACE0, on ? Theme.CRUST : Theme.TEXT,
                    () -> PocketopCommands.get(this).screen.run(SettingsPage.SET, () -> SettingsPage.set(PocketopSettings.LANGUAGE, value), reply -> {
                        if (reply.error) Log.w(PocketopActivity.TAG, "설치 가이드: 언어를 바꾸지 못함");
                    })), GuideViews.wrap());
        }
        body.addView(row);
        // 뒤의 단계는 모두 우분투를 깔려는 것이다: 여기서 마치고 다시 띄우지 않는다
        if (impossible) button(Texts.get(R.string.guide_home), Theme.BLUE, Theme.CRUST, () -> { guide.finish(); leave(); });
        else nextButton(R.string.guide_start);
    }

    // ================= 우분투 =================
    private UbuntuStep look() {
        GuestState g = GuestState.read();
        // 데스크탑은 다음 단계의 일이다: 까는 동안 돌아와도 우분투는 다 된 것으로 보인다
        boolean desktop = installer.running() && installer.job() == UbuntuSetup.Job.DESKTOP;
        return UbuntuStep.of(GuestWork.PROCESS.now() != null && !desktop, installer.replaces(), g.stage1Done(), g.stage1Interrupted(), installer.freeBytes(), installer.baseFree());
    }

    private void ubuntu() {
        UbuntuStep look = look();
        UbuntuSetup.Before before = installer.before();
        if (before != null && look != UbuntuStep.WORKING) {
            warn(before.text());
            if (before.wireless()) pill(R.string.guide_desktop_to_wireless, true, () -> go(Guide.Step.WIRELESS));
            button(Texts.get(R.string.guide_skip), Theme.SURFACE0, Theme.TEXT, this::next);
            return;
        }
        if (installer.caution() != null) para(installer.caution());
        if (look == UbuntuStep.READY) {
            para(Texts.get(R.string.guide_ubuntu_ready));
            // 데스크탑 단계가 없는 판이다: 거기서 말하던 케이블을 여기서 말한다
            if (installer.inVm()) { cable(); restorePart(); }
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
        String failed = installer.error() != null ? installer.error() : io.github.gjaku1031.pocketop.backup.AndroidBackupPort.runner(this).failed();
        if (failed != null) warn(Texts.get(R.string.guide_ubuntu_failed, failed));
        UbuntuSetup.Job job = look == UbuntuStep.CONTINUE ? UbuntuSetup.Job.REFRESH : UbuntuSetup.Job.BASE;
        if (askingLoss && look != UbuntuStep.SHORT) { askLoss(job); return; }
        if (askingMetered && look != UbuntuStep.SHORT) { askMetered(installer.baseDownload(), job); return; }
        if (look == UbuntuStep.CONTINUE) {
            para(Texts.get(R.string.guide_ubuntu_cut));
            pill(R.string.guide_ubuntu_continue, true, () -> start(job));
            return;
        }
        para(Texts.get(R.string.guide_ubuntu_space, size(installer.baseFree()), size(installer.freeBytes()), size(installer.baseDownload())));
        if (look == UbuntuStep.SHORT)
            warn(Texts.get(R.string.guide_ubuntu_short, size(UbuntuStep.more(installer.baseFree(), installer.freeBytes()))));
        pill(R.string.job_name_base, true, look == UbuntuStep.SHORT ? null : () -> start(job));
        // 가상 머신 판은 백업에서 홈만 가져온다: 우분투를 깐 뒤에 보인다
        if (!installer.inVm()) restorePart();
    }

    private void restorePart() {
        para(Texts.get(R.string.guide_restore_text));
        pill(R.string.guide_restore, false, this::restore);
    }

    private void askMetered(long download, UbuntuSetup.Job job) {
        para(Texts.get(R.string.guide_metered, size(download)));
        pill(R.string.guide_metered_yes, true, () -> { guide.agreeMetered(now); start(job); });
        pill(R.string.guide_metered_no, false, () -> { askingMetered = false; draw(); });
    }

    private void askLoss(UbuntuSetup.Job job) {
        para(Texts.get(R.string.guide_loss));
        pill(R.string.guide_ubuntu_continue, true, () -> { agreedLoss = installer.plan(job, true).loss(); start(job); });
        pill(R.string.guide_metered_no, false, () -> { askingLoss = false; draw(); });
    }

    private void start(UbuntuSetup.Job job) {
        UbuntuSetup.Plan plan = installer.plan(job, true);
        // 다시 깔다 끊긴 것을 이어서 하면 우분투의 디스크를 새로 만든다: 설정과 명령의 확인 창처럼 먼저 묻는다
        if (plan.loss() != UbuntuSetup.Loss.NONE && plan.loss() != agreedLoss) {
            askingLoss = true;
            draw();
            return;
        }
        askingLoss = false;
        // 끊긴 마무리도 패키지를 받는다
        if (!guide.meteredAgreed(now) && (installer.inVm() ? plan.metered() > 0 : getSystemService(ConnectivityManager.class).isActiveNetworkMetered())) {
            askingMetered = true;
            draw();
            return;
        }
        askingMetered = false;
        if (job == UbuntuSetup.Job.BASE) guide.installing();
        // 이 화면은 우분투가 없을 때만 까니 남길 홈도 없지만, 있다면 남기는 쪽으로
        agreedLoss = UbuntuSetup.Loss.NONE;   // 한 번의 허락이다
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
        if (now != Guide.Step.UBUNTU && now != Guide.Step.DESKTOP) return;
        boolean working = now == Guide.Step.UBUNTU ? look() == UbuntuStep.WORKING : desktopLook() == DesktopStep.WORKING;
        if (doing == null && !working) return;
        if (doing == null || !working || installer.replaceStoppable() != stoppableDrawn) draw();
        else fill();
    }

    // ================= DeX · 무선 디버깅 · 데스크탑 =================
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
     * @param on      폰의 무선 디버깅을 아는 만큼
     * @param developer 폰의 개발자 옵션을 아는 만큼
     * @param limited 자식 프로세스 한도가 아직 있다
     * @param granted 재부팅 뒤 무선 디버깅을 다시 켤 권한을 받았다
     */
    private record Wireless(WirelessStep step, PacesetterStatus pacer, String detail, Known on, Known developer, boolean limited, boolean granted) { }

    private Wireless wirelessLook() {
        MonitorPacesetter p = MonitorPacesetter.of(this);
        Known developer = DebugFlags.of(this).known(DebugFlag.DEVELOPER);
        WirelessStep step = WirelessStep.of(new WirelessStep.Phone(!Capabilities.of(this).table().get(Capability.WIRELESS_DEBUGGING).no(), PocketopSettings.wirelessUse(this),
                p.pairing() == MonitorPacesetter.Pairing.PAIRED, installer.inVm() || GuestState.read().stage1Done(), PermissionRows.notificationsOn(this),
                developer, p.status()));
        return new Wireless(step, p.status(), p.detail(), WirelessDebugging.known(this), developer, ChildProcessLimitKeeper.of(this).status().limited(),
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
        // 안드로이드 14 이상은 개발자 옵션의 스위치가 첫째 길, 페어링은 둘째 (사용자 12-20). 13 이하에는 스위치가 없다
        boolean developerWay = Api.android14();
        para(Texts.get(developerWay ? R.string.guide_wireless_intro_developer : R.string.guide_wireless_intro));
        // 개발자 옵션이 숨어 있으면 열 화면이 없다: 그때는 아래 DEVELOPER 칸이 먼저 켜는 법을 보인다
        if (developerWay && !installer.inVm() && look.developer != Known.OFF && look.limited && look.step != WirelessStep.DONE) pill(R.string.guide_desktop_open_developer, false, this::openDeveloperOptions);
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
        para(Texts.get(developerWay ? R.string.guide_wireless_skip_text_developer : R.string.guide_wireless_skip_text));
        button(Texts.get(R.string.guide_skip), Theme.SURFACE0, Theme.TEXT, this::next);
    }

    private void wirelessDone(Wireless look) {
        body(views.heading(Texts.get(R.string.settings_pair_done)));
        if (look.limited) {
            if (look.on == Known.ON) para(Texts.get(R.string.guide_wireless_limit_wait));
            else warn((look.on == Known.OFF ? PacesetterStatus.WIRELESS_OFF : PacesetterStatus.WIRELESS_UNKNOWN).message());
        } else para(Texts.get(R.string.guide_wireless_limit_ok));
        para(Texts.get(look.granted ? R.string.guide_wireless_return_ok : R.string.guide_wireless_return_wait));
        if (look.on != Known.ON) pill(R.string.guide_open_developer, false, () -> MonitorPacesetter.of(this).openWirelessDebugging());
        nextButton(R.string.guide_next);
    }

    private void developer() {
        para(Texts.get(R.string.guide_developer_text));
        developerHow(true);
    }

    /** 개발자 옵션을 켜는 자리의 그림과 단추 */
    private void developerHow(boolean first) {
        GuideViews.Line build = line(R.string.guide_developer_build, R.string.guide_developer_tap);
        // 삼성만 한 칸 더 들어간다
        page.body().addView(Build.MANUFACTURER.equalsIgnoreCase("samsung") ? views.picture(line(R.string.guide_developer_software, R.string.guide_tap), build) : views.picture(build));
        pill(R.string.guide_developer_open, first, () -> open(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)));
    }

    private void pairing(Wireless look) {
        // 실패한 까닭은 일꾼이 쥔다. 알림에도 같은 글이 있다
        boolean failed = look.pacer == PacesetterStatus.NOT_PAIRED || look.pacer == PacesetterStatus.FAILED;
        if (failed && !look.detail.isEmpty()) warn(look.detail);
        else if (look.step == WirelessStep.CODE) body(views.heading(look.detail.isEmpty() ? PacesetterStatus.PAIRING.sub() : look.detail));
        para(look.step == WirelessStep.CODE ? PacesetterStatus.PAIRING.message() : Texts.get(R.string.guide_pair_text));
        page.body().addView(views.picture(line(R.string.home_wireless, R.string.guide_pair_tap_on), line(R.string.guide_pair_row, R.string.guide_tap),
                line(R.string.guide_pair_notice, R.string.guide_pair_tap_code)));
        para(Texts.get(R.string.guide_pair_always));
        if (look.developer != Known.UNKNOWN) return;
        // 개발자 옵션이 켜졌는지 앱이 읽지 못한다 (ADR-0076): 막지 않고 켜는 법을 곁들인다
        para(Texts.get(R.string.guide_developer_unknown));
        developerHow(false);
    }

    private void pair() {
        MonitorPacesetter.of(this).startPairing();
        draw();
    }

    /** 설정 화면의 스위치와 같은 명령 (ADR-0035) */
    private void useWireless() {
        PocketopCommands.get(this).screen.run(SettingsPage.SET, () -> SettingsPage.set(PocketopSettings.WIRELESS_USE, "on"), reply -> {
            if (reply.error) Log.w(PocketopActivity.TAG, "설치 가이드: 무선 디버깅 쓰기를 켜지 못함");
        });
    }

    private DesktopStep desktopLook() {
        GuestState g = GuestState.read();
        // 페어링했으면 모니터를 꽂을 때 셸로 풀린다. 아니면 이미 풀렸다고 읽힐 때만 연다 (개발자 옵션의 스위치, 받아 둔 권한으로 쓴 값)
        boolean paired = PocketopSettings.wirelessUse(this) && MonitorPacesetter.of(this).pairing() == MonitorPacesetter.Pairing.PAIRED;
        ChildProcessLimit.Gate gate = ChildProcessLimit.gate(ChildProcessLimitKeeper.of(this).status(), paired);
        return DesktopStep.of(GuestWork.PROCESS.now() != null, g.desktopUsable(), g.stage1Done(), gate, g.desktopInterrupted(), installer.freeBytes(), installer.desktopFree());
    }

    private void desktop() {
        DesktopStep look = desktopLook();
        para(Texts.get(R.string.guide_desktop_intro));
        cable();
        switch (look) {
            case WORKING: working(); return;
            case READY:
                body(views.heading(Texts.get(R.string.guide_desktop_ready)));
                nextButton(R.string.guide_next);
                return;
            case NO_UBUNTU: warn(Texts.get(R.string.install_need_ubuntu)); break;
            case LIMITED:
            case UNCONFIRMED:
                // "안 풀림" 과 "풀렸는지 모름" 을 가른다: 개발자 옵션의 스위치를 켰는데 읽지 못하는 폰이면 뒤의 것이 보인다
                warn(Texts.get(look == DesktopStep.LIMITED ? R.string.guide_desktop_limit_on : R.string.guide_desktop_limit_unknown));
                para(Texts.get(Api.android14() ? R.string.guide_desktop_blocked_developer : R.string.guide_desktop_blocked));
                pill(R.string.ubuntu_desktop_title, true, null);
                // 개발자 옵션의 스위치가 먼저, 무선 디버깅 페어링이 둘째 (안드로이드 14 이상, 사용자 12-20)
                if (Api.android14()) pill(R.string.guide_desktop_open_developer, false, this::openDeveloperOptions);
                pill(R.string.guide_desktop_to_wireless, false, () -> go(Guide.Step.WIRELESS));
                break;
            default: installDesktop(look); break;
        }
        para(Texts.get(R.string.guide_desktop_later));
        button(Texts.get(R.string.guide_skip), Theme.SURFACE0, Theme.TEXT, this::next);
    }

    private void cable() {
        cable = views.para(Texts.get(R.string.guide_cable));
        body(cable);
        monitorLook.run();
    }

    /** 개발자 옵션 화면 ('자식 프로세스 제한 사용 중지' 스위치가 있는 곳) */
    private void openDeveloperOptions() { open(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }

    private void installDesktop(DesktopStep look) {
        if (installer.error() != null && installer.job() == UbuntuSetup.Job.DESKTOP) warn(Texts.get(R.string.guide_ubuntu_failed, installer.error()));
        if (askingMetered && look != DesktopStep.SHORT) { askMetered(installer.desktopDownload(GuestLanguage.code()), UbuntuSetup.Job.DESKTOP); return; }
        long need = installer.desktopFree(), free = installer.freeBytes();
        para(Texts.get(R.string.guide_ubuntu_space, size(need), size(free), size(installer.desktopDownload(GuestLanguage.code()))));
        if (look == DesktopStep.SHORT) warn(Texts.get(R.string.guide_ubuntu_short, size(UbuntuStep.more(need, free))));
        pill(look == DesktopStep.CONTINUE ? R.string.guide_ubuntu_continue : R.string.ubuntu_desktop_title, true,
                look == DesktopStep.SHORT ? null : () -> start(UbuntuSetup.Job.DESKTOP));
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
