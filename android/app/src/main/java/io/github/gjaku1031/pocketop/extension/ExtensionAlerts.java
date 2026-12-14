package io.github.gjaku1031.pocketop.extension;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import io.github.gjaku1031.pocketop.DeckApp;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 확장의 알림을 폰의 알림으로 (규격 4.3, ADR-0048 결정 4·6). 묶음 하나가 한 줄이고 새 것이 덮는다. 줄마다 그 확장의 알림을 끄는 단추가 있고, 대상을 적은 알림에는 그 대상만 끄는 단추도 있다 (ADR-0063):
 * 삼성 폰은 알림 채널을 설정에서 숨겨 두기도 해서, 안드로이드의 채널 끄기에 기대지 않는다.
 */
public final class ExtensionAlerts {
    private static final String TAG = "DeckExtension", CHANNEL = "deck-extension";
    /** 앱의 다른 알림과 겹치지 않게. 확장의 줄은 안드로이드의 알림 이름표로 가른다 */
    private static final int ID = 7400;
    /** 줄이 무엇의 알림인지 적어 두는 자리: 그 대상을 끄면 떠 있는 것도 거둔다 */
    private static final String TARGET = "deck.target";
    /** 두 번 짧게 떤다: 앱이 herdr 알림에 쓰던 것과 같다 (ADR-0029 결정 5) */
    private static final long[] BUZZ = {0, 120, 80, 120};
    /** 모든 확장의 줄을 합친 수. 안드로이드는 앱 하나의 알림이 50 을 넘으면 새 것을 버린다: 앱의 몫을 남기고, 넘치면 우리가 오래된 것부터 거둔다 */
    static final int LINES = 40;

    /**
     * 알림 하나. 글은 이미 다듬은 것이다 ({@link UntrustedText}).
     *
     * @param tag   묶음. 적지 않았으면 null 이고, 그런 알림은 저마다 한 줄이다
     * @param target 무엇의 알림인지 (사람이 이것만 끌 수 있다). 적지 않았으면 null. 다듬지 않은 글이다: 화면에 그대로 내지 않는다
     * @param title 적지 않았으면 빈 글
     * @param aloud 소리와 진동을 낸다
     */
    public record Alert(String ext, String name, String tag, String target, String title, String text, boolean aloud) { }

    /** 떠 있는 줄 하나 */
    record Line(String ext, String tag, long at) { }

    private ExtensionAlerts() { }

    static void show(Context app, Alert a) {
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
            if (a.target() != null) {
                // 단추에 대상의 이름을 넣지 않는다: 확장이 쓴 글이 앱의 단추로 보인다. 무엇을 껐는지는 끈 뒤에 알린다
                b.addAction(new Notification.Action.Builder(null, Texts.get(R.string.extension_alert_mute_target), mute(app, a.ext(), a.target())).build());
                Bundle of = new Bundle();
                of.putString(TARGET, a.target());
                b.addExtras(of);
            }
            b.addAction(new Notification.Action.Builder(null, Texts.get(R.string.extension_alert_mute), mute(app, a.ext(), null)).build());
            // 채널이 정한 소리를 이 알림만 내지 않게 하는 길: 묶음의 대표만 소리 내기로 하고 대표를 두지 않는다
            if (!a.aloud()) b.setGroup(CHANNEL + "-quiet").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY);
            String line = line(a.ext(), a.tag() == null ? "\n" + System.nanoTime() : a.tag());
            for (String old : over(lines(nm), line)) nm.cancel(old, ID);
            nm.notify(line, ID, b.build());
        } catch (RuntimeException e) {   // 시스템이 막는 까닭은 안드로이드의 판마다 다르다. 부탁 하나 때문에 앱이 죽으면 안 된다
            Log.w(TAG, "확장의 알림을 띄우지 못함", e);
        }
    }

    /** 그 확장의 줄을 모두 거둔다 */
    static void clear(Context app, String ext) {
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        for (Line l : lines(nm)) if (l.ext().equals(ext)) nm.cancel(l.tag(), ID);
    }

    /** 그 대상의 줄을 거둔다 */
    private static void clear(Context app, String ext, String target) {
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        for (StatusBarNotification s : nm.getActiveNotifications())
            if (s.getId() == ID && s.getTag() != null && s.getTag().startsWith(ext + "/") && target.equals(s.getNotification().extras.getString(TARGET))) nm.cancel(s.getTag(), ID);
    }

    /** @param target 이 대상만. null 이면 확장의 알림 모두. 주소에 넣어야 대상마다 다른 단추가 된다 */
    private static PendingIntent mute(Context app, String ext, String target) {
        Intent i = new Intent(app, Mute.class).setData(Uri.fromParts("extension", ext, target));
        return PendingIntent.getBroadcast(app, ID, i, PendingIntent.FLAG_IMMUTABLE);
    }

    /** 알림의 '이 확장의 알림 끄기' 와 '이 대상만 끄기' 단추. 내보내지 않는 수신기라 이 앱만 보낸다 */
    public static final class Mute extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            String ext = i.getData() == null ? null : i.getData().getSchemeSpecificPart();
            if (ext == null) return;
            DeckApp app = (DeckApp) c.getApplicationContext();
            String target = i.getData().getFragment();
            if (target == null) {
                app.muteExtension(ext);
                clear(c, ext);
            } else {
                app.muteTargetAndTell(ext, target);
                clear(c, ext, target);
            }
        }
    }

    // ================= 줄 =================
    /** 확장의 id 에는 빗금이 없다 */
    private static String line(String ext, String tag) { return ext + "/" + tag; }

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
