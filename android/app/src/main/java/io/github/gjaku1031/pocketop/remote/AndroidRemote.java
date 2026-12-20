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
 * 명령 {@code remote close} 를 화면 입구로 부른다.
 */
public final class AndroidRemote implements RemoteTunnel.Port, RemoteTunnel.Display {
    /** 앱 로그의 태그 */
    public static final String TAG = "PocketopRemote";
    /** 알림의 '닫기' 가 보내는 동작 */
    public static final String ACTION_CLOSE = "io.github.gjaku1031.pocketop.REMOTE_CLOSE";
    private static final String PROGRAM = "/usr/local/bin/pocketop-remote";
    private static final String CHANNEL = "pocketop-remote";
    private static final int NOTICE_ID = 0x7e30;
    /** 서버 맞추기(40초)와 통로 열기(40초)를 기다리는 한도 */
    private static final long READY_S = 90;

    private final Context app;
    private final NotificationManager nm;

    /** @param app 앱 Context */
    public AndroidRemote(Context app) {
        this.app = app.getApplicationContext();
        nm = this.app.getSystemService(NotificationManager.class);
    }

    @Override public RemoteTunnel.Running start(String host, String token, long seconds) throws IOException {
        if (!LinuxRuntime.available() || !LinuxRuntime.prepared()) throw new ShownFailure(Texts.get(R.string.remote_no_ubuntu));
        Process p = LinuxRuntime.process("/usr/bin/python3", PROGRAM, host, Long.toString(seconds)).redirectErrorStream(true).start();
        try (OutputStream in = p.getOutputStream()) {
            in.write((token + "\n").getBytes(StandardCharsets.US_ASCII));   // 토큰은 명령줄 인자에 두지 않는다
        }
        BlockingQueue<String> first = new ArrayBlockingQueue<>(1);
        Thread t = new Thread(() -> {
            boolean told = false;
            try (BufferedReader out = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = out.readLine()) != null; ) {
                    if (!told && (line.equals("@ready") || line.startsWith("@fail"))) { told = first.offer(line); continue; }
                    Log.i(TAG, line);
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
            String why = line != null && line.startsWith("@fail ") ? line.substring(6) : Texts.get(R.string.remote_open_failed);
            Log.w(TAG, "통로를 열지 못함: " + host + " — " + why);
            throw new ShownFailure(why);
        }
        Log.i(TAG, "통로 엶: " + host + " (" + seconds + "초)");
        return new RemoteTunnel.Running() {
            @Override public boolean alive() { return p.isAlive(); }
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

    @Override public void shown(String host, long until) {
        try {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, Texts.get(R.string.remote_notice_channel), NotificationManager.IMPORTANCE_LOW));
            PendingIntent close = PendingIntent.getBroadcast(app, 0, new Intent(ACTION_CLOSE).setClassName(app, "io.github.gjaku1031.pocketop.RemoteCloseReceiver"),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            String at = android.text.format.DateFormat.getTimeFormat(app).format(new java.util.Date(until));
            nm.notify(NOTICE_ID, new Notification.Builder(app, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_upload)
                    .setContentTitle(Texts.get(R.string.remote_notice_title, host))
                    .setContentText(Texts.get(R.string.remote_notice_text, at))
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
}
