package io.github.gjaku1031.pocketop.phonefiles;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.util.Log;

import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * '우분투에서 폰 파일 쓰기' 의 저장된 값과 안드로이드의 저장소 권한 ({@link PhoneFilesSwitch.Port} 의 운영 구현).
 * <p>
 * 권한은 예전 저장소 권한(READ·WRITE_EXTERNAL_STORAGE)이다. targetSdk 28 인 앱은 이것만으로 폰의 공용 폴더 전체를 경로로 읽고 쓴다
 * (안드로이드 17 의 AOSP 소스로 확인, F-179). "모든 파일 접근" 은 쓰지 않는다. targetSdk 를 30 이상으로 올리면 이 길이 사라진다.
 * <p>
 * 권한 창은 Activity 만 띄울 수 있어 {@link #ask} 가 PocketopActivity 를 {@link #ACTION} 으로 부르고, 답이 오면 그쪽이 {@link #answered} 를 부른다.
 */
public final class PhoneFiles implements PhoneFilesSwitch.Port {
    private static final String TAG = "PocketopPhoneFiles";
    /** PocketopActivity 가 이 action 의 인텐트를 받으면 권한 창을 띄운다 */
    public static final String ACTION = "io.github.gjaku1031.pocketop.PHONE_FILES_PERMISSION";
    /** PocketopActivity.requestPermissions 의 요청 번호 */
    public static final int REQUEST = 421;
    /** 권한 창의 답을 기다리는 상한 (초) */
    private static final int WAIT_SEC = 60;
    private static final List<CountDownLatch> waiting = new CopyOnWriteArrayList<>();
    /** 권한을 내려놓는다고 말했다. 거둬질 때는 이 프로세스가 없으므로 저장하지 않는다: 다시 떴는데 권한이 남아 있으면 {@link #tidy} 가 또 말한다 */
    private static volatile boolean dropping;

    private final Context app;
    private final Consumer<String> save;

    /**
     * 저장된 값과 권한을 잇는다.
     *
     * @param app  앱 Context
     * @param save 값("on"/"off")을 저장하고 화면에 알리는 길
     */
    public PhoneFiles(Context app, Consumer<String> save) { this.app = app; this.save = save; }

    /** @return 물을 권한들 */
    public static String[] permissions() { return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}; }

    /**
     * 켜져 있는가: 저장한 값이 켬이고 권한도 있다. 메인과 {@code :wayland} 두 프로세스에서 부른다.
     *
     * @param c 아무 Context
     * @return 켜져 있으면 참
     */
    public static boolean on(Context c) { return storedOn(c) && granted(c); }

    /**
     * @param c 아무 Context
     * @return 저장소 권한을 둘 다 받았는가
     */
    public static boolean granted(Context c) {
        for (String p : permissions()) if (c.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    /**
     * 설정 화면이 보일 상태.
     *
     * @param c 아무 Context
     * @return 지금 상태
     */
    public static PhoneFilesSwitch.State state(Context c) { return toggle(c).state(); }

    /**
     * 앱이 뜰 때와 저장한 값이 바뀔 때 권한과 맞춘다 ({@link PhoneFilesSwitch#tidy}). 메인 프로세스에서 부른다.
     *
     * @param c 아무 Context
     * @return 켬을 끔으로 고쳤으면 참
     */
    public static boolean tidy(Context c) { return toggle(c).tidy(); }

    private static PhoneFilesSwitch toggle(Context c) {
        return new PhoneFilesSwitch(new PhoneFiles(c, v -> prefs(c).edit().putString(PocketopSettings.PHONE_FILES, v).commit()));
    }

    /** 권한 창의 답을 받았다 (PocketopActivity, 메인 스레드) */
    public static void answered() { for (CountDownLatch l : waiting) l.countDown(); }

    /** 스위치는 메인 프로세스가 바꾸고 데스크탑은 {@code :wayland} 가 띄운다: 그 프로세스에 남은 옛 값을 읽지 않게 파일이 바뀌었으면 다시 읽는다 */
    @SuppressWarnings("deprecation")
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("pocketop", Context.MODE_MULTI_PROCESS); }

    private static boolean storedOn(Context c) {
        // 되돌리기·가져오기가 끔을 지움으로 적는 일이 있다: 값이 없으면 끔 (PocketopSettings 의 기본값)
        return "on".equals(prefs(c).getString(PocketopSettings.PHONE_FILES, "off"));
    }

    @Override public boolean stored() { return storedOn(app); }

    @Override public void store(boolean on) { save.accept(on ? "on" : "off"); }

    @Override public boolean granted() { return granted(app); }

    @Override public boolean held() { return !heldOf(permissions()).isEmpty(); }

    @Override public boolean dropping() { return dropping; }

    /**
     * 안드로이드 13 부터의 {@code revokeSelfPermissionsOnKill}: 우리 uid 의 프로세스가 모두 끝난 순간 거둬진다 (AOSP 의 OneTimePermissionUserManager,
     * 스스로 거둔 것은 기다림 0). 앱만 다시 띄우면({@code RestartActivity}) uid 가 남아 거둬지지 않는다: '종료' 를 지나야 한다.
     */
    @Override public void drop() {
        if (!Api.android13() || dropping) return;
        try {
            app.revokeSelfPermissionsOnKill(heldOf(permissions()));
            dropping = true;
            Log.i(TAG, "저장소 권한을 내려놓음: Pocketop 이 종료되면 거둬진다");
        } catch (RuntimeException e) {
            Log.w(TAG, "저장소 권한을 내려놓지 못함", e);
            return;
        }
        // 저장소를 허용하면 안드로이드가 같이 준 미디어 권한. 우리 targetSdk 에서는 이것만으로 파일이 열리지 않지만 안드로이드 설정에 '허용' 으로 남는다.
        // 따로 말한다: 이 가운데 하나를 안드로이드가 물리쳐도 위의 둘은 거둬지게
        List<String> media = heldOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO);
        try {
            if (!media.isEmpty()) app.revokeSelfPermissionsOnKill(media);
        } catch (RuntimeException e) {
            Log.w(TAG, "미디어 권한을 내려놓지 못함", e);
        }
    }

    private List<String> heldOf(String... names) {
        List<String> held = new ArrayList<>();
        for (String p : names) if (app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) held.add(p);
        return held;
    }

    @Override public boolean ask() throws InterruptedException {
        CountDownLatch answer = new CountDownLatch(1);
        waiting.add(answer);
        try {
            app.startActivity(new Intent(ACTION).setClassName(app, "io.github.gjaku1031.pocketop.PocketopActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            boolean came = answer.await(WAIT_SEC, TimeUnit.SECONDS);
            Log.i(TAG, "저장소 권한 창: " + (!came ? "답 없음" : granted(app) ? "허용" : "거절"));
            return came;
        } catch (RuntimeException e) {
            Log.w(TAG, "저장소 권한 창을 띄우지 못함", e);
            return false;
        } finally {
            waiting.remove(answer);
        }
    }
}
