package io.github.gjaku1031.pocketop.notice;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;

/**
 * 앱이 보이지 않는 동안 기다리는 요청을 알리는 시스템 알림 하나. 버튼도 답장 칸도 없고, 누르면 앱이 열려 폰 모달이 뜬다.
 * 밀어서 지워도 요청은 앱 안에서 계속 기다린다. 알림 권한이 없으면 안드로이드가 보이지 않을 뿐, 모달은 그대로다.
 */
public final class SystemNotice {
    private static final String TAG = "DeckNotice", CHANNEL = "deck-notice";
    /** 예전 답장 알림의 채널 (#16 에서 없앰): 안드로이드 설정의 목록에 남지 않게 지운다 */
    private static final String OLD_CHANNEL = "deck-mcp";
    /** DeckService 1, 페어링 코드 2421, 에이전트 알림과 겹치지 않게 */
    private static final int ID = 7300;
    /** 이 알림을 눌러 화면을 열었다 ({@code DeckActivity}) */
    public static final String ACTION_OPEN = "io.github.gjaku1031.pocketop.notice.OPEN";

    private final Context app;
    private final NotificationManager nm;
    private final Notices notices;
    private boolean visible;
    /** 알린 것 가운데 가장 새 요청: 새 요청이 올 때만 소리를 낸다 */
    private long announced;

    SystemNotice(Context app, Notices notices) {
        this.app = app;
        this.notices = notices;
        nm = app.getSystemService(NotificationManager.class);
        nm.deleteNotificationChannel(OLD_CHANNEL);
        nm.cancel(ID);   // 지난 프로세스의 것: 그 요청은 이미 없다
        notices.addObserver(this::update);
    }

    /** 폰 덱이 보이기 시작했거나 가려졌다 */
    public synchronized void visible(boolean on) {
        visible = on;
        update();
    }

    private synchronized void update() {
        List<Notices.Waiting> w = notices.waiting();
        if (visible || w.isEmpty()) { nm.cancel(ID); return; }
        long newest = w.get(w.size() - 1).id();
        try {
            // 채널은 처음 알릴 때 만든다: targetSdk 28 은 첫 채널에서 시스템이 알림 권한을 묻는다
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, Texts.get(R.string.notice_channel), NotificationManager.IMPORTANCE_HIGH));
            Intent open = new Intent(ACTION_OPEN).setClassName(app, "io.github.gjaku1031.pocketop.DeckActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            nm.notify(ID, new Notification.Builder(app, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentTitle(Texts.get(R.string.notice_system_title, w.size()))
                    .setContentText(w.get(0).request().title())
                    .setContentIntent(PendingIntent.getActivity(app, ID, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                    .setCategory(Notification.CATEGORY_STATUS)
                    .setOnlyAlertOnce(newest <= announced)
                    .build());
            announced = Math.max(announced, newest);
        } catch (RuntimeException e) {
            Log.w(TAG, "시스템 알림 실패 (요청은 앱 안에서 기다린다)", e);
        }
    }
}
