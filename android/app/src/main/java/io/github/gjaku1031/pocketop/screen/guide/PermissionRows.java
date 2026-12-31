package io.github.gjaku1031.pocketop.screen.guide;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.capability.LocalNetwork;
import io.github.gjaku1031.pocketop.media.MediaPermission;
import io.github.gjaku1031.pocketop.phonefiles.PhoneFiles;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Theme;

/** 권한마다 이름·까닭·허용 단추. 권한 화면({@link SetupActivity})과 설치 가이드가 같이 쓴다 */
public final class PermissionRows {
    /**
     * 카메라·마이크 권한이 모두 있는지.
     *
     * @param c 아무 Context
     * @return 모두 있으면 참
     */
    public static boolean mediaGranted(Context c) { return MediaPermission.missing(c).length == 0; }
    /**
     * 앱의 알림이 켜져 있는지.
     *
     * @param c 아무 Context
     * @return 켜졌으면 참
     */
    public static boolean notificationsOn(Context c) { return c.getSystemService(NotificationManager.class).areNotificationsEnabled(); }
    /**
     * 배터리 최적화에서 빠졌는지 (뒤에서도 멈추지 않는다).
     *
     * @param c 아무 Context
     * @return 빠졌으면 참
     */
    public static boolean batteryExempt(Context c) { return c.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(c.getPackageName()); }

    private final Activity act;
    private final GuideViews views;

    /**
     * 권한 줄을 만드는 것을 만든다.
     *
     * @param act 권한 창과 설정을 열 Activity
     */
    public PermissionRows(Activity act) {
        this.act = act;
        views = new GuideViews(act);
    }

    /**
     * 권한마다 한 줄(이름·까닭·허용 단추)을 몸통에 더한다.
     *
     * @param body    줄을 더할 곳
     * @param notices 알림을 허용하는 길. null 이면 안드로이드의 알림 설정을 연다
     */
    @SuppressLint("BatteryLife")   // Play 에 올리지 않는 앱이다 (targetSdk 28, 배포는 GitHub Release 만)
    public void addTo(LinearLayout body, Runnable notices) {
        String pkg = act.getPackageName();
        Uri self = Uri.parse("package:" + pkg);
        row(body, R.string.setup_notices, R.string.setup_notices_why, notificationsOn(act), notices != null ? notices
                : () -> open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg)));
        row(body, R.string.setup_battery, R.string.setup_battery_why, batteryExempt(act),
                () -> open(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, self)));
        row(body, R.string.setup_install, R.string.setup_install_why, act.getPackageManager().canRequestPackageInstalls(),
                () -> open(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, self)));
        // 카메라·마이크 (ADR-0026 결정 5 개정): 런타임 권한이라 안드로이드 권한 창으로 묻는다. 한 번 거절해 창이 더 뜨지 않으면 앱 정보 화면으로
        row(body, R.string.setup_media, R.string.setup_media_why, mediaGranted(act), () -> ask(MediaPermission.missing(act), MediaPermission.REQUEST));
        // 저절로 받는 권한이라 권한 창으로 묻지 않는다 (F-57). 끈 사람에게 이 화면을 스스로 띄우지도 않는다
        if (LocalNetwork.canTurnOff())
            row(body, R.string.setup_local_network, R.string.setup_local_network_why, LocalNetwork.allowed(act),
                    () -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, self)));
    }

    /**
     * 우분투에서 폰 파일 쓰기의 줄을 몸통에 더한다. 허용하면 Activity 가 {@link PhoneFiles#REQUEST} 의 답을 받는다.
     *
     * @param body 줄을 더할 곳
     */
    public void addPhoneFiles(LinearLayout body) {
        row(body, R.string.setting_phone_files, R.string.setup_phone_files_why, PhoneFiles.on(act), () -> ask(PhoneFiles.permissions(), PhoneFiles.REQUEST));
    }

    /** 안드로이드의 권한 창으로 묻는다. 전에 거절해 창이 더 뜨지 않으면 앱 정보 화면으로 */
    private void ask(String[] permissions, int request) {
        boolean ask = false;
        for (String m : permissions) ask |= !asked(m) || act.shouldShowRequestPermissionRationale(m);
        if (ask) { for (String m : permissions) markAsked(m); act.requestPermissions(permissions, request); }
        else open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.getPackageName())));
    }

    /** 이 권한을 권한 창으로 물은 적 있나: 거절 뒤 '다시 묻지 않음'이면 창이 뜨지 않아 설정 화면으로 보낸다 */
    private boolean asked(String perm) { return act.getSharedPreferences("setup", Context.MODE_PRIVATE).getBoolean("asked." + perm, false); }
    private void markAsked(String perm) { act.getSharedPreferences("setup", Context.MODE_PRIVATE).edit().putBoolean("asked." + perm, true).apply(); }

    private void row(LinearLayout body, int name, int why, boolean granted, Runnable grant) {
        String label = Texts.get(name);
        body.addView(views.heading(granted ? Texts.get(R.string.setup_granted, label) : label));
        body.addView(views.para(Texts.get(why)));
        if (granted) return;
        TextView t = views.pill(Texts.get(R.string.setup_allow, label), Theme.SURFACE0, Theme.TEXT, grant);
        body.addView(t, GuideViews.wrap());
    }

    private void open(Intent settings) {
        try {
            act.startActivity(settings);
        } catch (RuntimeException e) {
            // 제조사가 그 설정 화면을 뺐으면 앱 정보 화면으로
            act.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.getPackageName())));
        }
    }
}
