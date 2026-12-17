package io.github.gjaku1031.pocketop.extension;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import io.github.gjaku1031.pocketop.PocketopApp;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 확장의 알림을 폰의 알림으로 (규격 4.3, ADR-0048 결정 4·6). 에이전트의 알림({@code --agent})을 폰 화면이 화면에 없을 때만 띄운다: 무엇을 언제 띄우고
 * 지울지는 {@link SideAlerts} 가 정한다 (#195). 목록의 줄 하나가 한 줄이고 새 것이 덮는다. 줄마다 그 확장의 알림을 끄는 단추가 있다:
 * 삼성 폰은 알림 채널을 설정에서 숨겨 두기도 해서, 안드로이드의 채널 끄기에 기대지 않는다.
 */
public final class ExtensionAlerts {
    private static final String TAG = "PocketopExtension", CHANNEL = "pocketop-extension";
    /** 앱의 다른 알림과 겹치지 않게. 확장의 줄은 안드로이드의 알림 이름표로 가른다 */
    private static final int ID = 7400;
    /** 두 번 짧게 떤다: 앱이 옛 herdr 알림에 쓰던 것과 같다 (ADR-0029 결정 5, 앱의 길은 #187 에 뺐다) */
    private static final long[] BUZZ = {0, 120, 80, 120};
    /** 모든 확장의 줄을 합친 수. 안드로이드는 앱 하나의 알림이 50 을 넘으면 새 것을 버린다: 앱의 몫을 남기고, 넘치면 우리가 오래된 것부터 거둔다 */
    static final int LINES = 40;

    /**
     * 알림 하나. 글은 이미 다듬은 것이다 ({@link UntrustedText}).
     *
     * @param tag   묶음. 적지 않았으면 null 이고, 그런 알림은 저마다 한 줄이다
     * @param title 적지 않았으면 빈 글
     * @param aloud 소리와 진동을 낸다
     * @param agent 에이전트의 알림이면 그 종류 ({@code claude}·{@code codex}·{@code other}), 아니면 null (#195)
     * @param open  줄을 누르면 돌릴 확장의 제 명령과 인자. 없으면 빈 목록 (#195)
     */
    public record Alert(String ext, String name, String tag, String title, String text, boolean aloud, String agent, List<String> open) {
        public Alert { open = List.copyOf(open); }
        public Alert(String ext, String name, String tag, String title, String text, boolean aloud) { this(ext, name, tag, title, text, aloud, null, List.of()); }
    }

    /** 떠 있는 줄 하나 */
    record Line(String ext, String tag, long at) { }

    private ExtensionAlerts() { }

    /** @param key 줄의 열쇠 ({@link SideAlerts.Row#key}). 같은 열쇠의 줄은 덮는다 */
    static void show(Context app, String key, Alert a) {
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        try {
            NotificationChannel c = new NotificationChannel(CHANNEL, Texts.get(R.string.extension_alert_channel), NotificationManager.IMPORTANCE_HIGH);
            c.enableVibration(true);
            c.setVibrationPattern(BUZZ);
            nm.createNotificationChannel(c);
            String told = Texts.get(R.string.ask_told, a.name());
            Notification.Builder b = new Notification.Builder(app, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(a.title().isEmpty() ? a.name() : a.name() + ": " + a.title())
                    .setContentText(a.text())
                    .setStyle(new Notification.BigTextStyle().bigText(a.text()))
                    // 잠긴 화면에서 내용을 가리게 해 둔 폰에는 앱이 쓴 글만
                    .setPublicVersion(new Notification.Builder(app, CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(told).build())
                    .setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(app, ID, app.getPackageManager().getLaunchIntentForPackage(app.getPackageName()), PendingIntent.FLAG_IMMUTABLE));
            if (!a.ext().isEmpty()) b.addAction(new Notification.Action.Builder(null, Texts.get(R.string.extension_alert_mute), mute(app, a.ext())).build());   // 앱의 옛 herdr 길(빈 id)은 끌 확장이 없다
            // 채널이 정한 소리를 이 알림만 내지 않게 하는 길: 묶음의 대표만 소리 내기로 하고 대표를 두지 않는다
            if (!a.aloud()) b.setGroup(CHANNEL + "-quiet").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY);
            for (String old : over(lines(nm), key)) nm.cancel(old, ID);
            nm.notify(key, ID, b.build());
        } catch (RuntimeException e) {   // 시스템이 막는 까닭은 안드로이드의 판마다 다르다. 부탁 하나 때문에 앱이 죽으면 안 된다
            Log.w(TAG, "확장의 알림을 띄우지 못함", e);
        }
    }

    /** 오른쪽 칸의 알림 목록과, 그것이 띄우고 지우는 폰의 알림 */
    public static SideAlerts list(Context app) {
        Context c = app.getApplicationContext();
        return new SideAlerts(new SideAlerts.Phone() {
            @Override public void post(String key, Alert a) { show(c, key, a); }
            @Override public void cancel(String key) { ExtensionAlerts.cancel(c, key); }
        });
    }

    /** 그 줄을 거둔다 */
    static void cancel(Context app, String key) { app.getSystemService(NotificationManager.class).cancel(key, ID); }

    /** 그 확장의 줄을 모두 거둔다 */
    static void clear(Context app, String ext) {
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        for (Line l : lines(nm)) if (l.ext().equals(ext)) nm.cancel(l.tag(), ID);
    }

    private static PendingIntent mute(Context app, String ext) {
        Intent i = new Intent(app, Mute.class).setData(Uri.fromParts("extension", ext, null));
        return PendingIntent.getBroadcast(app, ID, i, PendingIntent.FLAG_IMMUTABLE);
    }

    /** 알림의 '이 확장의 알림 끄기' 단추. 내보내지 않는 수신기라 이 앱만 보낸다 */
    public static final class Mute extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            String ext = i.getData() == null ? null : i.getData().getSchemeSpecificPart();
            if (ext == null) return;
            ((PocketopApp) c.getApplicationContext()).muteExtension(ext);
            ((PocketopApp) c.getApplicationContext()).sideAlerts().drop(ext);
            clear(c, ext);
        }
    }

    // ================= 줄 =================
    private static List<Line> lines(NotificationManager nm) {
        List<Line> out = new ArrayList<>();
        for (StatusBarNotification s : nm.getActiveNotifications())
            if (s.getId() == ID && s.getTag() != null) out.add(new Line(s.getTag().substring(0, s.getTag().indexOf('/')), s.getTag(), s.getPostTime()));
        return out;
    }

    /** 이 줄을 띄우려면 거둘 것. 줄이 가장 많은 확장의 오래된 것부터: 많이 알리는 확장이 남의 알림을 밀어내지 못한다 */
    static List<String> over(Collection<Line> up, String next) {
        List<Line> left = new ArrayList<>(up);
        List<String> out = new ArrayList<>();
        left.removeIf(l -> l.tag().equals(next));   // 덮는 줄은 자리가 늘지 않는다
        while (left.size() >= LINES) {
            Map<String, Integer> count = new HashMap<>();
            for (Line l : left) count.merge(l.ext(), 1, Integer::sum);
            int most = count.values().stream().max(Integer::compare).orElseThrow();
            Line old = left.stream().filter(l -> count.get(l.ext()) == most).min(Comparator.comparingLong(Line::at)).orElseThrow();
            left.remove(old);
            out.add(old.tag());
        }
        return out;
    }
}
