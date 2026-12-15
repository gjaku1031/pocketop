package io.github.gjaku1031.pocketop.settings;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 쓰던 폰의 설정을 이름을 바꾼 앱으로 한 번 옮긴다 (#201). 앱 설정·홈 배치·위젯 배치·알림 설정이 이전 이름의 설정 파일("deck", "deck-…")에 있다.
 * 값을 새 이름의 파일에 모두 적은 뒤에야 옛 파일을 지운다: 적지 못하면 옛 파일을 두고 다음에 뜰 때 다시 한다.
 * 새 이름의 파일에 이미 있는 키는 그대로 둔다 (옮기다 끊긴 뒤 새로 고친 값).
 * 알림 채널은 옮길 수 없다 (안드로이드가 채널의 소리·중요도를 앱이 고치지 못하게 한다): 옛 채널을 지우면 새 채널이 기본값으로 생긴다.
 */
public final class PrefsRename {
    private static final String TAG = "PocketopSettings";

    private PrefsRename() { }

    /** 메인 프로세스가 앱을 띄울 때 맨 먼저. 다른 프로세스는 메인이 띄우므로 늘 그 뒤다 */
    public static void move(Context c) {
        File dir = new File(c.getApplicationInfo().dataDir, "shared_prefs");
        String[] files = dir.list();   // 앱의 폴더라 이름이 늘 우리 것이다 (F-30 은 우분투 트리의 일)
        if (files == null) return;
        for (String f : files) {
            if (!f.endsWith(".xml")) continue;
            String old = f.substring(0, f.length() - 4);
            if (OldNames.oldStore(old)) moveStore(c, old);
        }
        dropChannels(c);
    }

    private static void moveStore(Context c, String old) {
        String now = OldNames.store(old);
        SharedPreferences from = c.getSharedPreferences(old, Context.MODE_PRIVATE), to = c.getSharedPreferences(now, Context.MODE_PRIVATE);
        Map<String, Object> moved = new TreeMap<>();
        OldNames.move(old, from.getAll(), moved);
        SharedPreferences.Editor e = to.edit();
        int n = 0;
        for (Map.Entry<String, Object> v : moved.entrySet()) {
            if (to.contains(v.getKey())) continue;
            put(e, v.getKey(), v.getValue());
            n++;
        }
        if (!e.commit()) {
            Log.w(TAG, "설정 파일 " + old + " 를 " + now + " 로 옮기지 못함: 다음에 다시");
            return;
        }
        boolean gone = c.deleteSharedPreferences(old);
        Log.i(TAG, "설정 파일 " + old + " → " + now + " (" + n + "개)" + (gone ? "" : ", 옛 파일은 지우지 못함"));
    }

    @SuppressWarnings("unchecked")
    private static void put(SharedPreferences.Editor e, String k, Object v) {
        if (v instanceof String s) e.putString(k, s);
        else if (v instanceof Boolean b) e.putBoolean(k, b);
        else if (v instanceof Integer i) e.putInt(k, i);
        else if (v instanceof Long l) e.putLong(k, l);
        else if (v instanceof Float f) e.putFloat(k, f);
        else if (v instanceof Set<?> s) e.putStringSet(k, (Set<String>) s);
    }

    /** 이전 이름의 알림 채널 ("deck", "deck-…") */
    private static void dropChannels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        for (NotificationChannel ch : nm.getNotificationChannels()) {
            if (!OldNames.oldStore(ch.getId())) continue;
            nm.deleteNotificationChannel(ch.getId());
            Log.i(TAG, "이전 이름의 알림 채널 " + ch.getId() + " 을 지움");
        }
    }
}
