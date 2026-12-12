package io.github.gjaku1031.pocketop;

import android.app.Activity;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.capability.Capabilities;
import io.github.gjaku1031.pocketop.guest.GuestInstall;
import io.github.gjaku1031.pocketop.guest.GuestManifest;
import io.github.gjaku1031.pocketop.guest.GuestState;
import io.github.gjaku1031.pocketop.guest.GuestWork;
import io.github.gjaku1031.pocketop.media.MediaPermission;
import io.github.gjaku1031.pocketop.settings.DeckSettings;
import io.github.gjaku1031.pocketop.settings.SettingEffects;
import io.github.gjaku1031.pocketop.setup.Guide;
import io.github.gjaku1031.pocketop.setup.GuideViews;
import io.github.gjaku1031.pocketop.setup.PermissionRows;
import io.github.gjaku1031.pocketop.setup.UbuntuStep;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Theme;

import java.util.List;
import java.util.function.Consumer;

/**
 * 설치 가이드의 화면 (#24, ADR-0043). 차례는 {@link Guide} 가 정하고, 단계마다의 일은 있던 것을 부른다: 권한은 {@link PermissionRows},
 * 우분투는 {@link GuestInstall}, 복원은 폰 덱. 나가도 설치는 이어지고, 앱을 다시 열면 하던 단계에서 뜬다.
 */
public class GuideActivity extends Activity {
    /** '백업에서 가져오기' 를 골랐다: 파일 창과 비밀번호 창이 있는 {@link DeckActivity} 가 이어서 한다 */
    static final int RESULT_RESTORE = RESULT_FIRST_USER;
    /** 진행은 받는 바이트마다 온다 (ms) */
    private static final long REDRAW_MS = 500;

    private Guide guide;
    private GuestInstall installer;
    private GuideViews views;
    private GuideViews.Page page;
    private Guide.Step now;
    /** 설정에서 다시 연 것: 적어 둔 자리를 건드리지 않는다 */
    private boolean again;
    /** 모바일 데이터로 받을지 묻고 있다 */
    private boolean askingMetered;
    /** 우분투 단계의 진행 줄 (그 화면일 때만) */
    private TextView doing;
    private ProgressBar bar;
    /** 지금 화면에 멈추기 단추가 있다 */
    private boolean stoppableDrawn;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable redraw = this::progressed;
    private final GuestInstall.Listener installing = () -> {
        if (!main.hasCallbacks(redraw)) main.postDelayed(redraw, REDRAW_MS);
    };
    private final Consumer<String> settings = key -> { if (key.equals(DeckSettings.LANGUAGE)) draw(); };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        guide = Guide.of(this);
        installer = GuestInstall.get(this);
        views = new GuideViews(this);
        page = GuideViews.page(this);
        again = !guide.pending();
        now = again ? Guide.steps().get(0) : guide.step();
        Log.i(DeckActivity.TAG, "설치 가이드: " + now + (again ? " (다시 보기)" : ""));
    }

    @Override protected void onStart() {
        super.onStart();
        installer.addListener(installing);
        SettingEffects.of(this).addObserver(settings);
    }

    @Override protected void onStop() {
        installer.removeListener(installing);
        main.removeCallbacks(redraw);
        SettingEffects.of(this).removeObserver(settings);
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        // 앱이 죽었다 이 화면부터 살아나면 끊긴 설치를 이어 줄 서비스가 아직 없다. 안드로이드 설정에 다녀왔으면 권한과 빈자리도 다시 읽는다
        DeckService.refreshForeground(this);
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
        Log.i(DeckActivity.TAG, "설치 가이드: " + to);
        draw();
    }

    private void next() {
        if (now == Guide.Step.PERMISSIONS) askNotices();   // 단추를 누르지 않고 넘어가도 여기서 채널을 만든다: 뒤의 설치 진행이 알림에 뜬다
        Guide.Step to = Guide.after(now);
        if (to != null) { go(to); return; }
        if (!again) guide.finish();
        finish();
    }

    /** 나가면 홈이고, 마치지 않았으면 앱을 다시 열 때 이 단계에서 뜬다 */
    @Override public void onBackPressed() {
        Guide.Step to = Guide.before(now);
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
        DeckService.refreshForeground(this);
    }

    // ================= 그리기 =================
    private void draw() {
        LinearLayout body = page.body();
        body.removeAllViews();
        page.buttons().removeAllViews();
        doing = null;
        bar = null;
        List<Guide.Step> steps = Guide.steps();
        page.title().setText(Texts.get(R.string.guide_title, steps.indexOf(now) + 1, steps.size(), title(now)));
        if (Guide.before(now) != null) button(Texts.get(R.string.guide_back), Theme.SURFACE0, Theme.TEXT, this::onBackPressed);
        switch (now) {
            case DEVICE: device(body); break;
            case PERMISSIONS:
                para(Texts.get(R.string.guide_permissions_intro));
                new PermissionRows(this).addTo(body, guide.holdsNotices() ? () -> { askNotices(); draw(); } : null);
                nextButton(R.string.guide_next);
                break;
            case CRASH_REPORT:
                para(Texts.get(R.string.guide_crash_text));
                nextButton(R.string.guide_next);
                break;
            case UBUNTU: ubuntu(); break;
        }
    }

    private static String title(Guide.Step s) {
        switch (s) {
            case DEVICE: return Texts.get(R.string.guide_device);
            case PERMISSIONS: return Texts.get(R.string.setup_title);
            case CRASH_REPORT: return Texts.get(R.string.guide_crash);
            default: return Texts.get(R.string.settings_group_ubuntu);
        }
    }

    private void device(LinearLayout body) {
        para(Texts.get(R.string.guide_intro));
        body.addView(views.heading(Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE));
        para(Texts.get(Capabilities.confirmed() ? R.string.capability_confirmed : R.string.capability_unconfirmed_line));
        Capabilities.of(this).tellUnconfirmed();   // 여기서 알렸으니 홈의 머리줄은 되풀이하지 않는다
        Capabilities.of(this).table().rows().forEach((c, v) -> { if (v.no()) para(Texts.get(R.string.guide_unsupported, Texts.get(c.label), v.why())); });

        DeckSettings.Choice language = (DeckSettings.Choice) DeckSettings.item(DeckSettings.LANGUAGE);
        body.addView(views.heading(language.label()));
        LinearLayout row = new LinearLayout(this);
        for (int i = 0; i < language.values.length; i++) {
            String value = language.values[i];
            boolean on = value.equals(DeckSettings.language(this));
            // 설정 화면과 같은 명령 (ADR-0035). 바뀌면 settings 가 다시 그린다
            row.addView(views.pill(language.label(i), on ? Theme.BLUE : Theme.SURFACE0, on ? Theme.CRUST : Theme.TEXT,
                    () -> DeckMcp.get(this).screen.run(SettingsPage.SET, () -> SettingsPage.set(DeckSettings.LANGUAGE, value), reply -> {
                        if (reply.error) Log.w(DeckActivity.TAG, "설치 가이드: 언어를 바꾸지 못함");
                    })), GuideViews.wrap());
        }
        body.addView(row);
        nextButton(R.string.guide_start);
    }

    // ================= 우분투 =================
    private UbuntuStep look() {
        GuestState g = GuestState.read();
        return UbuntuStep.of(GuestWork.PROCESS.now() != null, installer.replaces(), g.stage1Done(), g.stage1Interrupted(), installer.freeBytes(), GuestManifest.STAGE1_FREE);
    }

    private void ubuntu() {
        UbuntuStep look = look();
        if (look == UbuntuStep.READY) {
            para(Texts.get(R.string.guide_ubuntu_ready));
            nextButton(R.string.guide_finish);
            return;
        }
        para(Texts.get(R.string.guide_ubuntu_intro));
        if (look == UbuntuStep.WORKING) { working(); return; }
        if (look == UbuntuStep.BROKEN) {
            para(Texts.get(R.string.guide_ubuntu_broken));
            button(Texts.get(R.string.guide_home), Theme.BLUE, Theme.CRUST, this::leave);
            return;
        }
        String failed = installer.error() != null ? installer.error() : ((DeckApp) getApplication()).backups().failed();
        if (failed != null) page.body().addView(views.text(Texts.get(R.string.guide_ubuntu_failed, failed), 15, Theme.YELLOW, true));
        GuestInstall.Job job = look == UbuntuStep.CONTINUE ? GuestInstall.Job.REFRESH : GuestInstall.Job.BASE;
        if (askingMetered && look != UbuntuStep.SHORT) {
            para(Texts.get(R.string.guide_metered, size(GuestManifest.STAGE1_DOWNLOAD)));
            pill(R.string.guide_metered_yes, true, () -> { guide.agreeMetered(); start(job); });
            pill(R.string.guide_metered_no, false, () -> { askingMetered = false; draw(); });
            return;
        }
        if (look == UbuntuStep.CONTINUE) {
            para(Texts.get(R.string.guide_ubuntu_cut));
            pill(R.string.guide_ubuntu_continue, true, () -> start(job));
            return;
        }
        para(Texts.get(R.string.guide_ubuntu_space, size(GuestManifest.STAGE1_FREE), size(installer.freeBytes()), size(GuestManifest.STAGE1_DOWNLOAD)));
        if (look == UbuntuStep.SHORT)
            page.body().addView(views.text(Texts.get(R.string.guide_ubuntu_short, size(GuestManifest.STAGE1_FREE - installer.freeBytes())), 15, Theme.YELLOW, true));
        pill(R.string.job_name_base, true, look == UbuntuStep.SHORT ? null : () -> start(job));
        para(Texts.get(R.string.guide_restore_text));
        pill(R.string.guide_restore, false, this::restore);
    }

    private void start(GuestInstall.Job job) {
        // 끊긴 마무리도 패키지를 받는다
        if (!guide.meteredAgreed() && getSystemService(ConnectivityManager.class).isActiveNetworkMetered()) {
            askingMetered = true;
            draw();
            return;
        }
        askingMetered = false;
        if (job == GuestInstall.Job.BASE) guide.installing();
        // 이 화면은 우분투가 없을 때만 까니 남길 홈도 없지만, 있다면 남기는 쪽으로
        if (!installer.start(job, true)) Log.w(DeckActivity.TAG, "설치 가이드: 다른 우분투 일이 돌고 있어 시작하지 못함");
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
        button(Texts.get(R.string.guide_home), Theme.BLUE, Theme.CRUST, this::leave);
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
        if (now != Guide.Step.UBUNTU) return;
        if (doing == null || look() != UbuntuStep.WORKING || installer.replaceStoppable() != stoppableDrawn) draw();
        else fill();
    }

    // ================= 도구 =================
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
