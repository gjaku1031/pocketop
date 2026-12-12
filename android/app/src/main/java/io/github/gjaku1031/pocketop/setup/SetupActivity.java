package io.github.gjaku1031.pocketop.setup;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.media.MediaPermission;
import io.github.gjaku1031.pocketop.ui.Theme;

/**
 * 처음 실행 마법사의 권한 단계 (#230 → #303, ADR-0026, 카메라·마이크는 #420). 폰 화면에만 뜬다.
 * Deck 이 켤 때 권한이 하나라도 빠져 있으면 DeckActivity 가 띄운다. 우분투 설치·관리는 여기 없다:
 * 처음 설치·복구는 adb(디버그 인텐트 {@code gui "guest …"}), 갱신은 Claude 가 MCP 로 (#302).
 */
public class SetupActivity extends Activity {
    public static Intent intent(Context c) { return new Intent(c, SetupActivity.class); }

    /**
     * 켤 때 마법사를 스스로 띄울지: 권한이 하나라도 빠졌을 때만. 카메라·마이크는 한 번 거절했으면 빠진 것으로 치지 않는다
     * (#420 사용자 12-06: 게스트가 장치를 열 때만 다시 묻고 머리줄로 알린다)
     */
    public static boolean shouldOpenOnStart(Context c) {
        return missing(notificationsOn(c), batteryExempt(c), c.getPackageManager().canRequestPackageInstalls(),
                mediaGranted(c) || MediaPermission.declined(c));
    }

    /** 알림 · 배터리 최적화 제외 · 앱 설치 · 카메라·마이크(#420) 중 하나라도 없으면 true */
    static boolean missing(boolean notifications, boolean battery, boolean install, boolean media) {
        return !(notifications && battery && install && media);
    }

    private static boolean mediaGranted(Context c) { return MediaPermission.missing(c).length == 0; }

    private static boolean notificationsOn(Context c) { return c.getSystemService(NotificationManager.class).areNotificationsEnabled(); }

    private static boolean batteryExempt(Context c) { return c.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(c.getPackageName()); }

    private LinearLayout body;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.CRUST);
        root.setPadding(56, 36, 56, 28);
        root.addView(text("권한", 24, Theme.TEXT, true));
        ScrollView scroll = new ScrollView(this);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, 18, 0, 18);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView close = pill("닫기", Theme.BLUE, Theme.CRUST);
        close.setOnClickListener(v -> finish());
        buttons.addView(close);
        root.addView(buttons);
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        permissions();   // 안드로이드 설정에 다녀오면 권한 상태가 바뀌어 있다
    }

    @SuppressLint("BatteryLife")   // Play 에 올리지 않는 앱이다 (targetSdk 28, 배포는 GitHub Release 만)
    private void permissions() {
        body.removeAllViews();
        para("모두 나중에 폰 설정에서 바꿀 수 있어요. 빠진 것이 있으면 Pocketop 을 켤 때마다 이 화면이 떠요 (카메라·마이크는 한 번 거절하면 다시 띄우지 않고, 우분투 앱이 쓸 때 물어요).");
        String pkg = getPackageName();
        permission("알림", "세션이 돌고 있다는 상시 알림, 에이전트가 입력을 기다릴 때, Claude 가 허락·비밀번호를 물을 때 써요.", notificationsOn(this),
                new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg));
        permission("배터리 최적화 제외", "화면이 꺼져도 터미널·ssh 연결이 끊기지 않게 해요. 제외하지 않으면 폰이 Pocketop 을 재울 수 있어요.", batteryExempt(this),
                new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + pkg)));
        permission("앱 설치", "새 Pocketop 을 받아 설치할 때 써요.", getPackageManager().canRequestPackageInstalls(),
                new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + pkg)));
        // 카메라·마이크 (#420, ADR-0026 결정 5 개정): 런타임 권한이라 안드로이드 권한 창으로 묻는다. 한 번 거절해 창이 더 뜨지 않으면 앱 정보 화면으로
        boolean media = mediaGranted(this);
        permission("카메라·마이크", "우분투 데스크탑의 화상회의(Chrome 등)가 폰 카메라·마이크를 웹캠처럼 쓸 때 써요. 게스트 앱이 열 때만 켜요.", media,
                () -> {
                    String[] miss = MediaPermission.missing(this);
                    boolean ask = false;
                    for (String m : miss) ask |= !asked(m) || shouldShowRequestPermissionRationale(m);
                    if (ask) { for (String m : miss) markAsked(m); requestPermissions(miss, MediaPermission.REQUEST); }
                    else openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)));
                });
    }

    /** 이 권한을 권한 창으로 물은 적 있나: 거절 뒤 '다시 묻지 않음'이면 창이 뜨지 않아 설정 화면으로 보낸다 */
    private boolean asked(String perm) { return getSharedPreferences("setup", MODE_PRIVATE).getBoolean("asked." + perm, false); }
    private void markAsked(String perm) { getSharedPreferences("setup", MODE_PRIVATE).edit().putBoolean("asked." + perm, true).apply(); }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == MediaPermission.REQUEST) MediaPermission.answered(this);
        // 다시 그리기는 onResume (권한 창이 닫히면 불린다)
    }

    // ================= 그리기 도구 =================
    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(bold ? Theme.UI_BOLD : Theme.UI);
        return t;
    }

    private void para(String s) {
        TextView t = text(s, 15, Theme.SUBTEXT0, false);
        t.setLineSpacing(6, 1f);
        t.setPadding(0, 6, 0, 6);
        body.addView(t);
    }

    private void heading(String s) {
        TextView t = text(s, 17, Theme.TEXT, true);
        t.setPadding(0, 26, 0, 2);
        body.addView(t);
    }

    private TextView pill(String label, int bg, int fg) {
        TextView t = text(label, 16, fg, true);
        t.setPadding(44, 22, 44, 22);
        t.setBackground(round(bg));
        return t;
    }

    private void permission(String name, String why, boolean granted, Intent settings) {
        permission(name, why, granted, () -> openSettings(settings));
    }

    private void openSettings(Intent settings) {
        try {
            startActivity(settings);
        } catch (RuntimeException e) {
            // 제조사가 그 설정 화면을 뺐으면 앱 정보 화면으로
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        }
    }

    private void permission(String name, String why, boolean granted, Runnable grant) {
        heading(name + (granted ? "  ✓ 허용됨" : ""));
        para(why);
        if (granted) return;
        TextView t = pill(name + " 허용", Theme.SURFACE0, Theme.TEXT);
        t.setOnClickListener(v -> grant.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 10, 0, 4);
        body.addView(t, lp);
    }

    private static GradientDrawable round(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(18);
        return d;
    }
}
