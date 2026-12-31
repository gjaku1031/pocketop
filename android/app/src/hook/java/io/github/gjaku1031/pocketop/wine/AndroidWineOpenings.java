package io.github.gjaku1031.pocketop.wine;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.FileObserver;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 게스트가 윈도우 프로그램을 여는 동안 폰에 '여는 중' 알림을 둔다 (ADR-0071). Wine 은 처음 열 때나 x86 프로그램을 번역할 때 창이 늦게 떠,
 * 누른 사람이 다시 누르지 않게 알린다. 미리 데워 두지는 않는다.
 * 게스트의 {@code opening.py} 가 폴더 {@code /run/pocketop/wine-opening} 에 둔 파일을 {@link FileObserver} 로 지켜보고, 무엇을 알릴지는 {@link WineOpenings} 가 정한다.
 * 이 폴더가 있어야 게스트가 파일을 둔다 (감싸개 {@code wine} 이 본다): 이 클래스가 만든다.
 */
public final class AndroidWineOpenings {
    private static final String TAG = "PocketopWine", CHANNEL = "pocketop-wine-opening", NOTICE_TAG = "wine-opening:";
    /** 알림 번호. 프로세스 번호는 태그에 둔다. PocketopService 1, 페어링 코드 2421, 요청 7300 과 겹치지 않게 */
    private static final int ID = 7400;
    /** 알림이 저절로 사라지기까지 (ms): 게스트가 지우지 못하고 죽어도 남지 않게. opening.py 의 상한(180초)보다 조금 길게 */
    private static final long TIMEOUT_MS = 200_000;
    /** 게스트의 폴더 이름 (/run/pocketop 아래) */
    static final String FOLDER = "wine-opening";

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다 (of 가 getApplicationContext 로 바꿔 넣는다)
    private static AndroidWineOpenings instance;

    private final Context app;
    private final NotificationManager nm;
    private final File dir;
    private final WineOpenings openings = new WineOpenings();
    private FileObserver observer;

    private AndroidWineOpenings(Context app) {
        this.app = app;
        nm = app.getSystemService(NotificationManager.class);
        dir = new File(new File(app.getFilesDir(), ".wayland-rt"), FOLDER);   // = LinuxRuntime.guestRun: 그것보다 먼저 불려도 되게
    }

    /**
     * 하나뿐인 것
     * @param c 아무 Context
     * @return 앱에 하나
     */
    public static synchronized AndroidWineOpenings of(Context c) {
        if (instance == null) instance = new AndroidWineOpenings(c.getApplicationContext());
        return instance;
    }

    /** 지켜보기 시작한다. 앞 프로세스가 남긴 파일과 알림은 치운다: 그 프로그램은 이미 열렸거나 끝났다 */
    public synchronized void start() {
        if (observer != null) return;
        if (!dir.isDirectory() && !dir.mkdirs()) {
            Log.w(TAG, "'여는 중' 폴더를 만들지 못함: " + dir);
            return;
        }
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) if (!f.delete()) Log.w(TAG, "남은 '여는 중' 파일을 지우지 못함: " + f.getName());
        for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) {
            if (n.getId() == ID && n.getTag() != null && n.getTag().startsWith(NOTICE_TAG)) nm.cancel(n.getTag(), ID);
        }
        observer = new FileObserver(dir, FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE | FileObserver.DELETE | FileObserver.MOVED_FROM) {
            @Override public void onEvent(int event, String path) { look(); }
        };
        observer.startWatching();
        look();
    }

    /** 폴더를 다시 읽어 알림을 맞춘다. FileObserver 의 스레드에서 */
    private void look() {
        Map<String, String> files = new LinkedHashMap<>();
        String[] names = dir.list();
        if (names != null) {
            java.util.Arrays.sort(names);
            for (String n : names) {
                try {
                    byte[] b = Files.readAllBytes(new File(dir, n).toPath());
                    files.put(n, new String(b, 0, Math.min(b.length, 1024), StandardCharsets.UTF_8));
                } catch (IOException e) {
                    // 읽기 전에 지워졌다: 창이 떴다
                }
            }
        }
        for (WineOpenings.Change c : openings.update(files)) {
            try {
                if (c.show()) show(c);
                else nm.cancel(NOTICE_TAG + c.id(), ID);
            } catch (RuntimeException e) {
                Log.w(TAG, "'여는 중' 알림 실패", e);
            }
        }
    }

    private void show(WineOpenings.Change c) {
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, Texts.get(R.string.wine_opening_channel), NotificationManager.IMPORTANCE_LOW));
        nm.notify(NOTICE_TAG + c.id(), ID, new Notification.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(Texts.get(R.string.wine_opening_title, c.name()))
                .setContentText(Texts.get(R.string.wine_opening_text))
                .setProgress(0, 0, true)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setTimeoutAfter(TIMEOUT_MS)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .build());
    }
}
