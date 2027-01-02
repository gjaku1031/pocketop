package io.github.gjaku1031.pocketop.notify;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.util.Log;
import android.widget.Toast;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.favourite.AndroidFavouritePort;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * {@code pocketop notify} 의 안드로이드 알림. 채널 {@value #CHANNEL} 하나라 사람이 폰의 설정 › 알림에서 이것만 끌 수 있고, 끄면
 * {@link #enabled} 가 false 라 띄우지 않는다. 앱의 다른 알림(세션·Pocketop 알림)과 이름표({@value #TAG})로 가른다.
 * 누르면 Pocketop 을 연다. 보낸 쪽이 명령을 달았으면(사용자 2027-01-03) 앱을 열지 않고 그 명령만 우분투에서 돌린다 ({@code NotifyTapReceiver}, {@link #run}).
 * 명령은 알림의 PendingIntent 가 쥔다: 안드로이드가 알림과 함께 지키고 지우므로 앱이 다시 떠도 남은 알림이 그대로 듣는다. 묶음 줄({@link #fold})은 여럿의 것이라 앱을 연다.
 */
public final class AndroidPhoneNotify implements Notifier.Phone {
    private static final String LOG = "PocketopNotify", TAP = "tap", SHOWN = "shown", CHANNEL = "pocketop-notify", TAG = "pocketop-notify";
    /** 묶음 줄의 번호. 낱낱의 줄은 1 부터 */
    private static final int FOLD_ID = 0;
    /** 낱낱의 줄을 남기는 수. 안드로이드는 앱 하나의 알림이 50 을 넘으면 새 것을 버린다: 앱의 다른 알림 몫을 남긴다 */
    static final int LINES = 20;

    private final Context app;
    private final Deque<Integer> shown = new ArrayDeque<>();
    private int next = 1;

    /**
     * 안드로이드 알림으로 띄우는 쪽을 만든다. 채널은 처음 띄울 때 만든다.
     *
     * @param app 앱 Context
     */
    public AndroidPhoneNotify(Context app) { this.app = app.getApplicationContext(); }

    private NotificationManager nm() { return app.getSystemService(NotificationManager.class); }

    private void channel() {
        // 폰 화면의 글: 명령줄(터미널은 영어)의 스레드에서 불려도 앱의 언어로 (Texts.onPhone)
        nm().createNotificationChannel(new NotificationChannel(CHANNEL, Texts.onPhone(() -> Texts.get(R.string.notify_channel)), NotificationManager.IMPORTANCE_DEFAULT));
    }

    @Override public boolean enabled() {
        channel();   // 처음 부를 때 채널이 있어야 폰의 설정에 보이고 꺼져 있는지도 읽힌다
        NotificationManager nm = nm();
        NotificationChannel c = nm.getNotificationChannel(CHANNEL);
        return nm.areNotificationsEnabled() && c != null && c.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    @Override public Picture decode(byte[] png) {
        try {
            // BitmapFactory 는 뒤가 잘린 PNG 를 반만 그려 준다. ImageDecoder 는 그런 그림에서 던진다
            Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(png)), (d, info, src) -> d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE));
            int w = b.getWidth(), h = b.getHeight();
            int[] argb = new int[w * h];
            b.getPixels(argb, 0, w, 0, 0, w, h);
            return new Picture(w, h, argb);
        } catch (IOException e) {
            Log.w(LOG, "알림의 그림을 풀지 못함", e);
            return null;
        }
    }

    /**
     * 그림을 안드로이드의 비트맵으로. 화면의 밀도에 따라 다시 늘이거나 줄이지 않게 한다.
     *
     * @param p 그릴 크기로 맞춘 그림 ({@link Picture#fit})
     * @return 비트맵
     */
    public static Bitmap bitmap(Picture p) {
        Bitmap b = Bitmap.createBitmap(p.argb(), p.width(), p.height(), Bitmap.Config.ARGB_8888);
        b.setDensity(Bitmap.DENSITY_NONE);
        return b;
    }

    @Override public synchronized int show(String title, String text, String group, Picture icon, String tap) {
        Notification.Builder b = builder().setContentTitle(title);
        if (!text.isEmpty()) b.setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text));
        if (group != null) b.setGroup(group);
        if (icon != null) b.setLargeIcon(bitmap(icon.fit(app.getResources().getDimensionPixelSize(android.R.dimen.notification_large_icon_width))));
        int id = next++;
        // 방송이라 화면을 띄우지 않는다. 받는 쪽은 exported=false 이고 바꿀 수 없게 만든다: 밖에서 부르거나 명령을 바꿔 넣지 못한다.
        // UPDATE_CURRENT: 앱이 다시 뜨면 번호가 1 부터라, 같은 번호의 남은 것에 새 명령을 넣는다 (알림도 같은 번호라 함께 바뀐다)
        if (tap != null) b.setContentIntent(PendingIntent.getBroadcast(app, id, new Intent().setClassName(app, "io.github.gjaku1031.pocketop.NotifyTapReceiver").putExtra(TAP, tap).putExtra(SHOWN, id),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        post(id, b.build());
        shown.addLast(id);
        while (shown.size() > LINES) nm().cancel(TAG, shown.removeFirst());
        return id;
    }

    /**
     * 명령이 달린 폰 알림을 눌렀다: 오른쪽 칸의 줄도 빼고 명령을 돌린다. 메인 스레드에서.
     *
     * @param c 아무 Context
     * @param i {@link #show} 가 알림에 단 것
     */
    public static void tapped(Context c, Intent i) {
        SideAlerts.get().tapped(i.getIntExtra(SHOWN, 0));
        run(c, i.getStringExtra(TAP));
    }

    /**
     * 명령이 달린 오른쪽 칸의 줄을 눌렀다: 같이 띄운 폰 알림도 거두고 명령을 돌린다. 메인 스레드에서.
     *
     * @param c 아무 Context
     * @param a 누른 줄의 알림 ({@link SideAlerts.Alert#tap} 이 null 이 아니다)
     */
    public static void tapped(Context c, SideAlerts.Alert a) {
        if (a.shown() != 0) c.getSystemService(NotificationManager.class).cancel(TAG, a.shown());
        run(c, a.tap());
    }

    /** 즐겨찾기의 명령 타일과 같은 길로 우분투의 사용자가 돌린다. 안 됐으면 까닭을 말한다: 앱이 앞에 없을 수 있어 머리줄이 아니라 토스트로 */
    private static void run(Context c, String command) {
        AndroidFavouritePort.get(c).command(command, why -> { if (why != null) say(c, why); });
    }

    /**
     * 알림의 명령이 안 된 까닭을 짧게 보인다. 메인 스레드에서.
     *
     * @param c   아무 Context
     * @param why 까닭 (앱의 언어)
     */
    public static void say(Context c, String why) { Toast.makeText(c.getApplicationContext(), Texts.get(R.string.notify_tap_failed, why), Toast.LENGTH_LONG).show(); }

    @Override public synchronized void fold(int count, String title) {
        post(FOLD_ID, builder().setContentTitle(Texts.onPhone(() -> Texts.get(R.string.notify_folded, count))).setContentText(title).setOnlyAlertOnce(true).build());
    }

    private Notification.Builder builder() {
        return new Notification.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                // 앱의 글인 척하지 못하게: 어느 길로 온 알림인지 늘 보인다
                .setSubText(Texts.onPhone(() -> Texts.get(R.string.notify_from)))
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(app, 0, app.getPackageManager().getLaunchIntentForPackage(app.getPackageName()), PendingIntent.FLAG_IMMUTABLE));
    }

    private void post(int id, Notification n) {
        try {
            channel();
            nm().notify(TAG, id, n);
        } catch (RuntimeException e) {   // 시스템이 막는 까닭은 안드로이드의 판마다 다르다. 알림 하나 때문에 앱이 죽으면 안 된다
            Log.w(LOG, "알림을 띄우지 못함", e);
        }
    }
}
