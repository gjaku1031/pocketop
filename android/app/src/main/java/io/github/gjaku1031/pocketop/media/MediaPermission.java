package io.github.gjaku1031.pocketop.media;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 카메라·마이크 런타임 권한. 게스트가 처음 카메라나 마이크를 열 때 폰 화면에 안드로이드 권한 창을 띄운다 (사용자 12-06 가정 ④).
 * 둘은 함께 묻는다: 화상회의는 둘을 같이 쓴다.
 * <p>
 * 권한 창은 Activity 만 띄울 수 있다. {@link #request} 는 PocketopActivity 를 {@link #ACTION} 으로 앞에 부르고(Pocketop 이 보이고 있으면 그대로 뜬다),
 * Pocketop 이 뒤에 있어 안드로이드가 뒤에서 여는 Activity 를 막을 때를 위해 같은 일을 하는 알림도 하나 둔다. 답이 오면 PocketopActivity 가
 * {@link #answered} 를 부르고, 기다리던 쪽은 {@link #addObserver} 로 다시 해 본다. 메인 프로세스에서 부른다 (카메라 {@code camera.CameraFeed}·
 * 마이크 {@link Mic} 모두 메인 프로세스에서 돈다).
 */
public final class MediaPermission {
    static final String TAG = "PocketopMedia";
    /** PocketopActivity 가 이 action 의 인텐트를 받으면 권한 창을 띄운다 */
    public static final String ACTION = "io.github.gjaku1031.pocketop.MEDIA_PERMISSION";
    public static final String[] PERMISSIONS = {Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO};
    /** PocketopActivity.requestPermissions 의 요청 번호 */
    public static final int REQUEST = 420;
    private static final String CHANNEL = "pocketop-media";
    private static final int NOTICE = 420;
    private static final List<Runnable> observers = new CopyOnWriteArrayList<>();

    private MediaPermission() { }

    /**
     * 그 장치의 런타임 권한을 받았는지 본다.
     *
     * @param c 아무 Context
     * @param k 카메라(CAMERA 권한) 또는 마이크(RECORD_AUDIO 권한)
     * @return 받았으면 참
     */
    public static boolean granted(Context c, MediaInUse.Kind k) {
        String p = k == MediaInUse.Kind.CAMERA ? Manifest.permission.CAMERA : Manifest.permission.RECORD_AUDIO;
        return c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * 아직 받지 못한 권한 (둘 다 받았으면 빈 배열)
     *
     * @param c 아무 Context
     * @return 받지 못한 권한 이름들
     */
    public static String[] missing(Context c) {
        List<String> out = new ArrayList<>();
        for (String p : PERMISSIONS) if (c.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) out.add(p);
        return out.toArray(new String[0]);
    }

    /**
     * 권한 답이 왔을 때 (허용이든 거절이든) 부를 것. 아무 스레드에서나 단다; 부르는 것은 메인 스레드
     *
     * @param r 부를 것
     */
    public static void addObserver(Runnable r) { observers.add(r); }
    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param r 단 것
     */
    public static void removeObserver(Runnable r) { observers.remove(r); }

    /**
     * 빠진 권한이 있으면 폰 화면에 권한 창을 띄운다. 이미 다 있으면 아무 일 없다
     *
     * @param c 아무 Context (앱 Context 로 창과 알림을 띄운다)
     */
    public static void request(Context c) {
        if (missing(c).length == 0) return;
        Context app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        Intent i = intent(app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            app.startActivity(i);
        } catch (Exception e) {
            Log.w(TAG, "권한 창 띄우기", e);
        }
        // Pocketop 이 뒤에 있으면 안드로이드가 위 startActivity 를 말없이 막는다 (뒤에서 Activity 열기 제한): 눌러서 열 알림을 둔다
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, Texts.get(R.string.media_channel), NotificationManager.IMPORTANCE_HIGH));
        PendingIntent pi = PendingIntent.getActivity(app, NOTICE, intent(app), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(NOTICE, new Notification.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle(Texts.get(R.string.media_title))
                .setContentText(Texts.get(R.string.media_text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .build());
        Log.i(TAG, "권한 요청: 빠진 것 " + String.join(",", missing(c)));
    }

    private static Intent intent(Context app) {
        return new Intent(ACTION).setClassName(app, "io.github.gjaku1031.pocketop.PocketopActivity");
    }

    /**
     * 사용자가 카메라·마이크 권한을 한 번이라도 거절했나 (사용자 12-06): 그러면 처음 실행 마법사를 다시 띄우지 않는다
     * ({@code setup.SetupActivity.shouldOpenOnStart}). 게스트가 장치를 열 때만 다시 묻고 머리줄로 알린다
     *
     * @param c 아무 Context
     * @return 거절한 적이 있으면 참
     */
    public static boolean declined(Context c) { return prefs(c).getBoolean(DECLINED, false); }

    private static final String DECLINED = "mediaDeclined";

    private static android.content.SharedPreferences prefs(Context c) { return c.getSharedPreferences("setup", Context.MODE_PRIVATE); }

    /**
     * 권한 창의 답을 받았다 (PocketopActivity·마법사): 알림을 걷고, 거절이면 기억하고, 기다리던 쪽을 깨운다 (메인 스레드)
     *
     * @param c 아무 Context
     */
    public static void answered(Context c) {
        c.getSystemService(NotificationManager.class).cancel(NOTICE);
        if (missing(c).length > 0 && !declined(c)) prefs(c).edit().putBoolean(DECLINED, true).apply();
        Log.i(TAG, "권한 답: 빠진 것 " + (missing(c).length == 0 ? "없음" : String.join(",", missing(c))));
        for (Runnable r : observers) r.run();
    }
}
