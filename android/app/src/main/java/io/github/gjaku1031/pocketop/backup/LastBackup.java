package io.github.gjaku1031.pocketop.backup;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * 마지막 백업이 언제였나 (#17, 결정 71). 사람은 이 날짜를 보고 우분투를 지울지 정하므로, 파일이 없어졌으면 없는 것으로 친다.
 * 이 폰의 사실이라 백업에 담지 않는다 ({@link BackupPrefs}): 담으면 복원이 날짜를 되돌린다
 */
public final class LastBackup {
    static final String PREFS = "pocketop-backup";

    private LastBackup() { }

    static void done(Context c, Uri file) {
        prefs(c).edit().putLong("at", System.currentTimeMillis()).putString("uri", file.toString()).apply();
    }

    /** 고른 파일에 쓰기 시작한다. 끝까지 되면 {@link #done} 이 다시 적는다: 쓰다 죽은 반쪽 파일을 예전 날짜의 백업이라고 하지 않게 */
    @android.annotation.SuppressLint("ApplySharedPref")   // 쓰다가 프로세스가 죽어도 지워져 있어야 한다
    static void forget(Context c) { prefs(c).edit().remove("at").remove("uri").commit(); }

    /** 백업이나 복원이 도는 동안 남는 표시. 끝나면 지운다 */
    @android.annotation.SuppressLint("ApplySharedPref")   // 바로 뒤에 프로세스가 죽어도 남아야 한다
    public static void running(Context c, boolean on) { prefs(c).edit().putBoolean("running", on).commit(); }

    /** 앞 프로세스가 백업이나 복원을 하다 죽었나. 한 번만 답하고 지운다 */
    public static boolean interrupted(Context c) {
        if (!prefs(c).getBoolean("running", false)) return false;
        running(c, false);
        return true;
    }

    /** 마지막 백업의 때 (ms). 없으면 0. 파일을 열어 보므로 뒷 스레드에서 */
    public static long at(Context c) {
        SharedPreferences p = prefs(c);
        String uri = p.getString("uri", null);
        if (uri != null && exists(c, Uri.parse(uri))) return p.getLong("at", 0);
        return Backup.latestExportMs(c);
    }

    private static boolean exists(Context c, Uri u) {
        try (ParcelFileDescriptor f = c.getContentResolver().openFileDescriptor(u, "r")) {
            return f != null;
        } catch (FileNotFoundException | IllegalArgumentException | SecurityException e) {
            Log.i(Backup.TAG, "마지막 백업 파일이 없음", e);
            return false;
        } catch (IOException | RuntimeException e) {
            return true;   // 닫다가 났거나 클라우드가 답하지 않는다: 없어졌다는 뜻은 아니다
        }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    /** "3일 전" 같은 글. 달력의 날로 센다 */
    public static String text(long at, long now, ZoneId zone) {
        if (at <= 0) return Texts.get(R.string.backup_never);
        long days = ChronoUnit.DAYS.between(day(at, zone), day(now, zone));
        return days <= 0 ? Texts.get(R.string.backup_today) : Texts.get(days == 1 ? R.string.backup_yesterday : R.string.backup_days_ago, days);
    }

    private static LocalDate day(long ms, ZoneId zone) { return Instant.ofEpochMilli(ms).atZone(zone).toLocalDate(); }
}
