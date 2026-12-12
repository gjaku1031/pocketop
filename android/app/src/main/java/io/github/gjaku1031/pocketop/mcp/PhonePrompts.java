package io.github.gjaku1031.pocketop.mcp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

import io.github.gjaku1031.pocketop.failure.ShownFailure;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 폰 알림으로 사람에게 묻는다 (#301): 위험한 명령의 '허용/거절', 비밀값의 답장 칸. 답은 {@link McpReceiver} 가 받아 기다리는 스레드를 깨운다.
 * 알림은 채널 {@code deck-mcp}(높은 중요도: 머리 위로 뜬다). 답하거나 {@link Phone#WAIT_MINUTES}분이 지나면 지운다.
 * 비밀값은 알림 답장으로 받은 글자 배열만 건네고 로그·MCP 에 쓰지 않는다.
 */
public final class PhonePrompts implements Phone {
    static final String TAG = Commands.TAG;
    static final String CHANNEL = "deck-mcp";
    static final String EXTRA_ID = "id", EXTRA_ALLOW = "allow", KEY_SECRET = "secret";
    /** 알림 id 의 시작 (DeckService 1, 기준 화면·에이전트 알림과 겹치지 않게) */
    private static final int FIRST_ID = 7300;

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다 (get 이 getApplicationContext 로 바꿔 넣는다)
    private static PhonePrompts instance;

    public static synchronized PhonePrompts get(Context c) {
        if (instance == null) instance = new PhonePrompts(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final NotificationManager nm;
    private final AtomicInteger ids = new AtomicInteger(FIRST_ID);
    /** 답을 기다리는 물음: 알림 id → 답이 들어올 자리 (Boolean 또는 char[]) */
    private final Map<Integer, BlockingQueue<Object>> pending = new ConcurrentHashMap<>();

    private PhonePrompts(Context app) {
        this.app = app;
        this.nm = app.getSystemService(NotificationManager.class);
    }

    private void ready() throws IOException {
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Claude 의 확인 요청", NotificationManager.IMPORTANCE_HIGH));
        if (!nm.areNotificationsEnabled())
            throw new ShownFailure("폰 알림이 꺼져 있어 물을 수 없어요. 안드로이드 설정 → 앱 → Pocketop → 알림을 켜 주세요");
    }

    private PendingIntent answer(int id, int slot, Boolean allow, boolean mutable) {
        Intent i = new Intent(app, McpReceiver.class).putExtra(EXTRA_ID, id);
        if (allow != null) i.putExtra(EXTRA_ALLOW, allow);
        // 답장 칸은 시스템이 결과를 채워 넣어야 해서 MUTABLE (받는 쪽은 Deck 안의 명시 컴포넌트). 30 에서는 따로 말하지 않아도 MUTABLE 이다
        int flag = mutable ? (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0) : PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(app, id * 4 + slot, i, flag | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification.Builder base(String title, String text) {
        return new Notification.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_STATUS)
                .setTimeoutAfter(WAIT_MINUTES * 60_000L)
                .setOnlyAlertOnce(true);
    }

    @Override public boolean approve(String title, String message) throws InterruptedException, IOException {
        ready();
        int id = ids.getAndIncrement();
        BlockingQueue<Object> q = new ArrayBlockingQueue<>(1);
        pending.put(id, q);
        try {
            Notification.Builder b = base("Pocketop: " + title + " 허용?", message)
                    .addAction(new Notification.Action.Builder(Icon.createWithResource(app, android.R.drawable.ic_menu_save), "허용", answer(id, 0, true, false)).build())
                    .addAction(new Notification.Action.Builder(Icon.createWithResource(app, android.R.drawable.ic_menu_close_clear_cancel), "거절", answer(id, 1, false, false)).build())
                    // 밀어서 지우면 거절
                    .setDeleteIntent(answer(id, 2, false, false));
            nm.notify(id, b.build());
            Log.i(TAG, "폰 알림 " + id + ": " + title + " 허용을 기다림");
            Object r = q.poll(WAIT_MINUTES, TimeUnit.MINUTES);
            boolean ok = Boolean.TRUE.equals(r);
            Log.i(TAG, "폰 알림 " + id + ": " + title + (r == null ? " 답 없음 (" + WAIT_MINUTES + "분)" : ok ? " 허용" : " 거절"));
            return ok;
        } finally {
            pending.remove(id);
            nm.cancel(id);
        }
    }

    @Override public char[] secret(String title, String hint) throws InterruptedException, IOException {
        ready();
        int id = ids.getAndIncrement();
        BlockingQueue<Object> q = new ArrayBlockingQueue<>(1);
        pending.put(id, q);
        try {
            RemoteInput ri = new RemoteInput.Builder(KEY_SECRET).setLabel(hint).build();
            Notification.Builder b = base("Pocketop: " + title, "이 알림의 '입력' 을 눌러 넣어 주세요. 값은 Pocketop 안에서만 쓰고 Claude 에게 가지 않아요.")
                    .addAction(new Notification.Action.Builder(Icon.createWithResource(app, android.R.drawable.ic_menu_edit), "입력", answer(id, 0, null, true))
                            .addRemoteInput(ri).build())
                    .addAction(new Notification.Action.Builder(Icon.createWithResource(app, android.R.drawable.ic_menu_close_clear_cancel), "그만", answer(id, 1, false, false)).build())
                    .setDeleteIntent(answer(id, 2, false, false));
            nm.notify(id, b.build());
            Log.i(TAG, "폰 알림 " + id + ": " + title + " 입력을 기다림");
            Object r = q.poll(WAIT_MINUTES, TimeUnit.MINUTES);
            Log.i(TAG, "폰 알림 " + id + ": " + title + (r instanceof char[] ? " 입력 받음" : r == null ? " 답 없음 (" + WAIT_MINUTES + "분)" : " 그만둠"));
            return r instanceof char[] ? (char[]) r : null;
        } finally {
            pending.remove(id);
            nm.cancel(id);
        }
    }

    /** 알림에서 온 답 ({@link McpReceiver}, 메인 스레드) */
    void onAnswer(Intent i) {
        int id = i.getIntExtra(EXTRA_ID, -1);
        BlockingQueue<Object> q = pending.get(id);
        if (q == null) { nm.cancel(id); return; }   // 이미 끝난 물음 (시간 넘김 뒤의 누름)
        Bundle r = RemoteInput.getResultsFromIntent(i);
        CharSequence text = r == null ? null : r.getCharSequence(KEY_SECRET);
        if (text != null) {
            char[] cs = new char[text.length()];
            for (int k = 0; k < cs.length; k++) cs[k] = text.charAt(k);
            q.offer(cs);
        } else {
            q.offer(i.getBooleanExtra(EXTRA_ALLOW, false));
        }
    }

    /** 사람이 따로 할 일을 알리는 알림 (누르면 open 을 연다). 답을 기다리지 않는다 */
    public void notice(int slot, String title, String text, PendingIntent open) {
        try {
            ready();
            Notification.Builder b = new Notification.Builder(app, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title).setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setAutoCancel(true);
            if (open != null) b.setContentIntent(open);
            nm.notify(FIRST_ID - 1 - slot, b.build());
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "알림 실패: " + title, e);
        }
    }
}
