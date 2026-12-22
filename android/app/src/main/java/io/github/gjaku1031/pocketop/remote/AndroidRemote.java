package io.github.gjaku1031.pocketop.remote;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * {@link RemoteTunnel} 의 폰 쪽: 게스트의 {@code pocketop-remote} 를 띄우고(출력은 앱 로그로), 열려 있는 동안 알림을 둔다.
 * 알림은 지우지 못하고(ongoing) '닫기' 단추가 있다. 단추는 앱 안의 receiver({@code RemoteCloseReceiver}, exported=false)로
 * 명령 {@code remote close} 를 화면 입구로 부른다. 안드로이드 14 부터는 ongoing 알림도 사람이 밀어 지울 수 있다: 지우면 통로도 닫는다
 * (시간 한도 없이 열린 통로가 보이지 않은 채 남지 않게, deleteIntent 가 같은 '닫기').
 * 끊겨서 닫혔을 때만 밀어 지울 수 있는 알림 하나를 따로 남긴다 ({@link #lost}).
 */
public final class AndroidRemote implements RemoteTunnel.Port, RemoteTunnel.Display {
    /** 앱 로그의 태그 */
    public static final String TAG = "PocketopRemote";
    /** 알림의 '닫기' 가 보내는 동작 */
    public static final String ACTION_CLOSE = "io.github.gjaku1031.pocketop.REMOTE_CLOSE";
    private static final String PROGRAM = "/usr/local/bin/pocketop-remote";
    private static final String CHANNEL = "pocketop-remote";
    private static final int NOTICE_ID = 0x7e30;
    /** "통로가 끊김" 알림: 열려 있음 알림과 따로 둔다 (그것은 밀어 지우면 통로를 닫는다) */
    private static final int LOST_ID = 0x7e31;
    /** 통로 프로그램이 서버와의 연결이 끊겨 끝날 때 내는 줄 */
    static final String LOST_LINE = "@closed lost";
    /** 서버 맞추기(40초)와 통로 열기(40초)를 기다리는 한도 */
    private static final long READY_S = 90;
    /** 끝난 통로 프로그램의 마지막 줄을 읽기를 기다리는 한도 (ms) */
    private static final long LAST_LINE_MS = 1_000;

    private final Context app;
    private final NotificationManager nm;

    /**
     * 원격 통로의 폰 쪽 표시(알림)를 만든다.
     *
     * @param app 아무 Context (앱 Context 를 쥔다)
     */
    public AndroidRemote(Context app) {
        this.app = app.getApplicationContext();
        nm = this.app.getSystemService(NotificationManager.class);
    }

    /**
     * 앞 프로세스가 남긴 "열려 있음" 알림을 걷는다: 앱이 죽으면 통로 토큰도 사라져 통로는 이미 쓸 수 없다. 앱이 뜰 때 한 번.
     */
    public void forgetOld() { nm.cancel(NOTICE_ID); }

    @Override public String resolve(String host) throws IOException {
        if (!LinuxRuntime.available() || !LinuxRuntime.prepared()) throw new ShownFailure(Texts.get(R.string.remote_no_ubuntu));
        Process p = LinuxRuntime.process("/usr/bin/python3", PROGRAM, "--resolve", host).redirectErrorStream(true).start();
        p.getOutputStream().close();
        String answer = null;
        try (BufferedReader out = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = out.readLine()) != null; ) {
                if (answer == null && (line.startsWith("@dest ") || line.startsWith("@fail"))) answer = line;
                else Log.i(TAG, clean(line));
            }
        } finally {
            stop(p);
        }
        if (answer != null && answer.startsWith("@dest ")) return clean(answer.substring(6));
        String why = answer != null && answer.startsWith("@fail ") ? clean(answer.substring(6)) : Texts.get(R.string.remote_open_failed);
        Log.w(TAG, "닿을 곳을 읽지 못함: " + host + " — " + why);
        throw new ShownFailure(why);
    }

    /** 우분투 프로그램이 준 글을 폰 글·로그에 실어도 되게: 제어 글자와 방향 글자를 ? 로, 200자까지 (게스트 쪽도 다듬지만 한 번 더) */
    static String clean(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length() && b.length() < 200; i++) {
            char c = s.charAt(i);
            boolean bad = c < 0x20 || (c >= 0x7f && c < 0xa0) || c == 0x200e || c == 0x200f || (c >= 0x202a && c <= 0x202e) || (c >= 0x2066 && c <= 0x2069);
            b.append(bad ? '?' : c);
        }
        return b.toString();
    }

    @Override public RemoteTunnel.Running start(String host, String destination, String token, long seconds) throws IOException {
        if (!LinuxRuntime.available() || !LinuxRuntime.prepared()) throw new ShownFailure(Texts.get(R.string.remote_no_ubuntu));
        Process p = LinuxRuntime.process("/usr/bin/python3", PROGRAM, host, Long.toString(seconds), destination).redirectErrorStream(true).start();
        try (OutputStream in = p.getOutputStream()) {
            in.write((token + "\n").getBytes(StandardCharsets.US_ASCII));   // 토큰은 명령줄 인자에 두지 않는다
        }
        BlockingQueue<String> first = new ArrayBlockingQueue<>(1);
        java.util.concurrent.atomic.AtomicBoolean lost = new java.util.concurrent.atomic.AtomicBoolean();
        Thread t = new Thread(() -> {
            boolean told = false;
            try (BufferedReader out = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = out.readLine()) != null; ) {
                    if (!told && (line.equals("@ready") || line.startsWith("@fail"))) { told = first.offer(line); continue; }
                    if (line.equals(LOST_LINE)) lost.set(true);
                    Log.i(TAG, clean(line));
                }
            } catch (IOException e) {
                Log.i(TAG, "출력을 다 읽지 못함 (통로 프로그램이 끝남)");
            }
            if (!told) first.offer("@fail");
        }, "pocketop-remote");
        t.setDaemon(true);
        t.start();
        String line;
        try {
            line = first.poll(READY_S, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            line = null;
        }
        if (!"@ready".equals(line)) {
            stop(p);
            String why = line != null && line.startsWith("@fail ") ? clean(line.substring(6)) : Texts.get(R.string.remote_open_failed);
            Log.w(TAG, "통로를 열지 못함: " + host + " — " + why);
            throw new ShownFailure(why);
        }
        Log.i(TAG, "통로 엶: " + host + " (" + seconds + "초)");
        return new RemoteTunnel.Running() {
            @Override public boolean alive() { return p.isAlive(); }
            @Override public boolean lost() {
                try {
                    t.join(LAST_LINE_MS);   // 프로세스가 끝난 것을 마지막 줄을 읽기 전에 볼 수 있다
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return lost.get();
            }
            @Override public void stop() { AndroidRemote.stop(p); Log.i(TAG, "통로 닫음: " + host); }
        };
    }

    /** SIGTERM: 통로 프로그램이 서버의 토큰 파일과 소켓을 지우고 끝난다. 늦으면 끊는다 */
    private static void stop(Process p) {
        p.destroy();
        try {
            if (!p.waitFor(10, TimeUnit.SECONDS)) p.destroyForcibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
        }
    }

    @Override public long now() { return android.os.SystemClock.elapsedRealtime(); }

    @Override public long wall() { return System.currentTimeMillis(); }

    @Override public boolean canShow() {
        // 알림 권한(안드로이드 13+)을 거절했거나 앱의 알림·이 채널을 꺼 두었으면 "열려 있음" 을 보일 수 없다 → 열지 않는다
        channel();
        if (!nm.areNotificationsEnabled()) return false;
        NotificationChannel ch = nm.getNotificationChannel(CHANNEL);
        return ch == null || ch.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private void channel() {
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, Texts.get(R.string.remote_notice_channel), NotificationManager.IMPORTANCE_LOW));
    }

    @Override public void shown(String host, long until) {
        nm.cancel(LOST_ID);   // 다시 열었다: 앞의 "끊김" 은 지난 일이다
        try {
            channel();
            PendingIntent close = PendingIntent.getBroadcast(app, 0, new Intent(ACTION_CLOSE).setClassName(app, "io.github.gjaku1031.pocketop.RemoteCloseReceiver"),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            // 밀어 지워도 닫는다 (요청 번호만 다르고 같은 동작): 보이지 않는 통로를 두지 않는다
            PendingIntent swiped = PendingIntent.getBroadcast(app, 1, new Intent(ACTION_CLOSE).setClassName(app, "io.github.gjaku1031.pocketop.RemoteCloseReceiver"),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            String text = until == 0 ? Texts.get(R.string.remote_notice_text_no_limit)
                    : Texts.get(R.string.remote_notice_text, android.text.format.DateFormat.getTimeFormat(app).format(new java.util.Date(until)));
            nm.notify(NOTICE_ID, new Notification.Builder(app, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_upload)
                    .setContentTitle(Texts.get(R.string.remote_notice_title, host))
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setDeleteIntent(swiped)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setCategory(Notification.CATEGORY_STATUS)
                    .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, Texts.get(R.string.remote_notice_close), close).build())
                    .build());
        } catch (RuntimeException e) {
            Log.w(TAG, "통로 알림을 띄우지 못함", e);
        }
    }

    @Override public void hidden() { nm.cancel(NOTICE_ID); }

    /** 끊긴 통로의 알림 하나. 밀어 지울 수 있고, 지워도 아무 일도 하지 않는다. 주소는 싣지 않는다 (서버 이름은 ~/.ssh/config 의 Host) */
    @Override public void lost(String host) {
        Log.i(TAG, "통로가 끊김: " + host);
        try {
            channel();
            String text = Texts.get(R.string.remote_lost_text, host);
            nm.notify(LOST_ID, new Notification.Builder(app, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle(Texts.get(R.string.remote_lost_title, host))
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setCategory(Notification.CATEGORY_STATUS)
                    .build());
        } catch (RuntimeException e) {
            Log.w(TAG, "통로가 끊긴 알림을 띄우지 못함", e);
        }
    }
}
