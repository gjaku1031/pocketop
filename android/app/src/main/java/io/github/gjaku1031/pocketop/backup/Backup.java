package io.github.gjaku1031.pocketop.backup;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.system.Os;
import android.system.StructStat;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.GuestFiles;
import io.github.gjaku1031.pocketop.guest.GuestInstall;
import io.github.gjaku1031.pocketop.guest.GuestNotes;
import io.github.gjaku1031.pocketop.guest.GuestSize;
import io.github.gjaku1031.pocketop.guest.ImportSwap;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.guest.OneGzip;
import io.github.gjaku1031.pocketop.guest.Trees;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * Pocketop 백업: 앱 설정·앱 파일(문라이트 페어링 키 등)·우분투(ssh 키 포함)를 비밀번호로 암호화한 파일 하나로.
 * 서명 키·패키지 이름을 바꿀 때(새 앱에는 옛 앱의 데이터가 없다)·새 폰으로 옮길 때 쓴다. 안의 이름 규칙은 {@link BackupEntries}, 암호화는 {@link BackupCipher}.
 * <pre>파일 = BackupCipher( gzip( tar[ pocketop/manifest.json, pocketop/prefs.json, files/…, pocketop/guest.json, pocketop/packages.txt, linuxfs/… ] ) )</pre>
 * 예전 우분투 백업(암호화 없는 tar.gz, linuxfs 만)도 그대로 가져온다. 예전 백업에 든 tailscale/(ADR-0017)은 규칙 밖이라 건너뛴다.
 * tar 는 직접 쓴다 (ustar + GNU 긴 이름 'L'/'K'). 정규 파일·폴더·심볼릭 링크만 (소켓·파이프는 건너뜀).
 * 이 폰의 저장소({@code settings.DeviceValues#STORES}, 앞 판의 업데이트 토큰 자리 pocketop-update 포함)는 담지 않는다.
 */
public final class Backup {
    static final String TAG = "PocketopBackup";
    /** 진행 글을 받는 쪽. 내보내기·가져오기를 도는 뒷 스레드(와 진행 타이머 스레드)에서 불린다 */
    public interface Progress {
        /**
         * 진행 한 줄.
         *
         * @param text 사용자에게 보일 글 (앱의 언어)
         */
        void on(String text);
    }

    /** 이 형식의 판. 가져올 때 이보다 크면 거절 (더 새 Pocketop 이 만든 백업). 3: 머리와 안의 이름을 pocketop 으로 (앱 이름을 바꾸며, 2 도 읽는다) */
    static final int FORMAT = 3;
    /** 머리표·설정 JSON 의 상한 (tar 의 크기 칸은 남이 쓴 값이라 그대로 메모리를 잡지 않는다) */
    private static final int MAX_MANIFEST = 64 << 10, MAX_PREFS = 8 << 20;


    /** 가져오기가 비밀번호를 물어야 할 때 (암호화된 백업인데 비밀번호를 안 줌) */
    public static final class NeedsPassword extends IOException {
        NeedsPassword() { super(Texts.get(R.string.backup_needs_password)); }
    }

    private Backup() { }

    // ================= 내보내기 =================

    /** 마지막으로 내보낸 파일 (시험용) */
    public static volatile Uri lastExport;

    /**
     * 새 백업 파일의 이름.
     *
     * @return "pocketop-backup-yyyyMMdd-HHmm.pocketopbak" (지금 시각, 기기 시간대)
     */
    public static String newName() { return "pocketop-backup-" + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.KOREA).format(new Date()) + ".pocketopbak"; }

    /**
     * 사람이 시스템 파일 창에서 고른 파일로 내보낸다. 쓰다 실패하면 그 파일을 지운다: 반쯤 쓴 것이 백업으로 보이지 않게.
     * 수 분 걸린다: 뒷 스레드에서 부른다.
     *
     * @param c        아무 Context
     * @param to       고른 파일의 content URI (있던 내용은 덮어쓴다)
     * @param password 비밀번호. 다 쓰면 지운다
     * @param p        진행 글을 받을 곳
     * @return 저장한 파일의 보일 이름
     * @throws IOException 쓰지 못했다
     */
    public static String exportTo(Context c, Uri to, char[] password, Progress p) throws IOException {
        boolean ok = false;
        LastBackup.forget(c);   // 예전 백업을 골라 덮어쓰는 것일 수 있다: 열면 비워진다
        try (OutputStream raw = c.getContentResolver().openOutputStream(to, "wt")) {
            if (raw == null) throw new ShownFailure(() -> Texts.get(R.string.backup_no_open));
            write(c, raw, password, p);
            ok = true;
        } finally {
            java.util.Arrays.fill(password, '\0');
            if (!ok) delete(c, to);
        }
        LastBackup.done(c, to);
        return displayName(c, to);
    }

    private static void delete(Context c, Uri u) {
        try {
            android.provider.DocumentsContract.deleteDocument(c.getContentResolver(), u);
        } catch (FileNotFoundException | RuntimeException e) {
            Log.w(TAG, "고른 파일을 지우지 못함", e);
        }
    }

    /**
     * 파일 창이 만들어 둔 빈 파일을 치운다 (백업을 시작하지 못했을 때). 내용이 있으면 사람이 덮어쓰려던 예전 백업일 수 있어 둔다.
     *
     * @param c 아무 Context
     * @param u 파일 창이 준 content URI (이미 없어도 된다)
     */
    public static void deleteIfEmpty(Context c, Uri u) {
        try (android.os.ParcelFileDescriptor f = c.getContentResolver().openFileDescriptor(u, "r")) {
            if (f == null || f.getStatSize() != 0) return;
        } catch (IOException | RuntimeException e) {
            return;   // 이미 없다
        }
        delete(c, u);
    }

    /**
     * 파일의 보일 이름을 묻는다.
     *
     * @param c 아무 Context
     * @param u content URI
     * @return DISPLAY_NAME. 읽지 못하면 '고른 파일' 이라는 글
     */
    public static String displayName(Context c, Uri u) {
        try (android.database.Cursor cur = c.getContentResolver().query(u, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst() && cur.getString(0) != null) return cur.getString(0);
        } catch (RuntimeException e) {
            Log.w(TAG, "파일 이름을 읽지 못함", e);
        }
        return Texts.get(R.string.backup_picked);
    }

    /**
     * 다운로드/Pocketop/pocketop-backup-날짜.pocketopbak 로 내보낸다. 수 분 걸린다: 뒷 스레드에서 부른다.
     *
     * @param c        아무 Context
     * @param password 비밀번호. 다 쓰면 지운다
     * @param p        진행 글을 받을 곳
     * @return 저장한 자리 (다운로드 아래 경로와 이름)
     * @throws IOException 쓰지 못했다
     */
    public static String export(Context c, char[] password, Progress p) throws IOException {
        deleteStalePending(c);
        String name = newName();
        ContentResolver cr = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.Downloads.DISPLAY_NAME, name);
        v.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream");
        v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Pocketop");
        v.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri u = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (u == null) throw new ShownFailure(() -> Texts.get(R.string.backup_no_create));
        boolean ok = false;
        try (OutputStream raw = cr.openOutputStream(u)) {
            if (raw == null) throw new ShownFailure(() -> Texts.get(R.string.backup_no_open));
            write(c, raw, password, p);
            ok = true;
            lastExport = u;
            LastBackup.done(c, u);
            Log.i(TAG, "내보낸 파일: " + u + " (restoretest 가 쓴다)");
        } finally {
            java.util.Arrays.fill(password, '\0');
            // Error(OutOfMemoryError 등)로 빠져나올 때도 반쯤 쓴 .pending 파일이 남지 않게. 여기서 난 것은 원래 실패를 가리지 않게 로그만
            try {
                if (ok) {
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Downloads.IS_PENDING, 0);
                    cr.update(u, done, null, null);
                } else {
                    cr.delete(u, null, null);
                }
            } catch (Throwable t) {
                Log.w(TAG, "내보낸 파일 마무리 실패 (ok=" + ok + ")", t);
            }
        }
        return Texts.get(R.string.backup_where, name);
    }

    /** 암호화한 백업을 raw 에 쓴다. 다 쓰면 raw 도 닫는다 */
    private static void write(Context c, OutputStream raw, char[] password, Progress p) throws IOException {
        p.on(Texts.get(R.string.backup_making_key));
        long t0 = System.currentTimeMillis();
        Writer w = open(raw, password, OS);
        long now = System.currentTimeMillis() / 1000;
        p.on(Texts.get(R.string.backup_key_made, System.currentTimeMillis() - t0));
        // 진행 줄은 쓰는 길과 따로 도는 타이머가 낸다: 읽기·쓰기 한 번이 막혀도 어디서 얼마나 멈췄는지 보이게
        java.util.concurrent.ScheduledExecutorService beat = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
                r -> { Thread t = new Thread(r, "pocketop-export-beat"); t.setDaemon(true); return t; });
        beat.scheduleWithFixedDelay(() -> {
            // 예외가 나면 ScheduledExecutor 는 다음 차례를 소리 없이 버린다: 무엇이든 잡아 로그로
            try {
                String line = w.heartbeat(System.currentTimeMillis());
                Log.i(TAG, line);
                p.on(line);
            } catch (Throwable t) {
                Log.w(TAG, "진행 줄 실패", t);
            }
        }, Writer.REPORT_MS, Writer.REPORT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        try {
            w.bytes(BackupEntries.MANIFEST, manifest(c).getBytes(StandardCharsets.UTF_8), now);
            w.bytes(BackupEntries.PREFS, BackupPrefs.toJson(readPrefs(c)).getBytes(StandardCharsets.UTF_8), now);
            File files = c.getFilesDir();
            addAppFiles(w, files);
            File f = new File(files, BackupEntries.GUEST_DIR);
            // 우분투는 게스트 tar 로 (이름을 바이트 그대로, GuestTar)
            if (f.exists()) { p.on(Texts.get(R.string.backup_adding_ubuntu)); addGuestNotes(w, f, now); GuestTar.create(w, files, GuestTar.GUEST, new File(c.getCacheDir(), "backup-tar-c.log")); }
            w.close();   // 마지막 암호 조각까지 쓰고 raw 도 닫는다
        } finally {
            beat.shutdownNow();
        }
        p.on(Texts.get(R.string.backup_exported, w.count, mb(w.bytes), mb(w.disk.written),
                w.skipped > 0 ? Texts.get(R.string.backup_exported_skipped, w.skipped) : ""));
    }

    /** MediaStore 에서 찾은 파일 하나 */
    static final class Found {
        final long id, dateAdded;
        final String name;
        Found(long id, String name, long dateAdded) { this.id = id; this.name = name; this.dateAdded = dateAdded; }
    }

    /**
     * Pocketop 백업 파일 이름 (같은 이름이 있으면 MediaStore 가 " (1)" 을 붙인다)
     */
    private static final java.util.regex.Pattern BACKUP_NAME = java.util.regex.Pattern.compile("(pocketop-backup-\\d{8}-\\d{4}( \\(\\d+\\))?\\.pocketopbak)");
    /** 그 이름을 MediaStore 에서 찾는 조건 */
    /** 이 앱이 만든 백업 (인자: 앱의 패키지 이름). 저장소 권한을 받으면 남의 파일도 보이므로 만든 앱을 꼭 묻는다 (ADR-0078) */
    static final String OUR_BACKUP = "(" + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE 'pocketop-backup-%' AND " + MediaStore.MediaColumns.OWNER_PACKAGE_NAME + "=?)";

    /** 가장 늦게 더한 Pocketop 백업 (같으면 id 가 큰 것). 없으면 null */
    static Found newestBackup(List<Found> all) {
        Found best = null;
        for (Found f : all) {
            if (!BACKUP_NAME.matcher(f.name).matches()) continue;
            if (best == null || f.dateAdded > best.dateAdded || (f.dateAdded == best.dateAdded && f.id > best.id)) best = f;
        }
        return best;
    }

    /**
     * 다운로드/Pocketop 의 가장 최근 Pocketop 백업 (이 앱이 만든 것만 보인다). 시험 풀기(restoretest)가 메모리의 {@link #lastExport} 를
     * 못 쓸 때 (프로세스가 다시 떴을 때 등).
     *
     * @param c 아무 Context
     * @return 그 파일의 MediaStore URI. 없으면 null
     */
    public static Uri latestExport(Context c) {
        Found f = latest(c);
        return f == null ? null : android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, f.id);
    }

    /** 그 백업을 만든 때 (ms). 없으면 0 */
    static long latestExportMs(Context c) {
        Found f = latest(c);
        return f == null ? 0 : f.dateAdded * 1000;
    }

    private static Found latest(Context c) {
        List<Found> all = new ArrayList<>();
        String[] cols = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED};
        try (android.database.Cursor cur = c.getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cols,
                OUR_BACKUP, new String[]{c.getPackageName()}, null)) {
            while (cur != null && cur.moveToNext()) all.add(new Found(cur.getLong(0), cur.getString(1), cur.getLong(2)));
        } catch (Exception e) {
            Log.w(TAG, "내보낸 파일 찾기 실패: " + e);
            return null;
        }
        Found f = newestBackup(all);
        Log.i(TAG, "다운로드의 Pocketop 백업 " + all.size() + "개 중 최근: " + (f == null ? "없음" : f.name));
        return f;
    }

    /** 지난 내보내기가 프로세스째 끝나 남긴 .pending 백업 파일을 지운다 (이 앱이 만든 것만: {@link #OUR_BACKUP}) */
    private static void deleteStalePending(Context c) {
        ContentResolver cr = c.getContentResolver();
        android.os.Bundle q = new android.os.Bundle();
        q.putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION,
                MediaStore.MediaColumns.IS_PENDING + "=1 AND " + OUR_BACKUP);
        q.putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, new String[]{c.getPackageName()});
        q.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE);
        try (android.database.Cursor cur = cr.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, new String[] {MediaStore.MediaColumns._ID}, q, null)) {
            if (cur == null) return;
            while (cur.moveToNext()) {
                Uri old = android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cur.getLong(0));
                Log.i(TAG, "지난 내보내기가 남긴 .pending 지움: " + old + " (" + cr.delete(old, null, null) + ")");
            }
        } catch (Exception e) {
            Log.w(TAG, "남은 .pending 찾기 실패: " + e);
        }
    }

    /**
     * 내보내기·가져오기 동안 CPU 가 잠들지 않게 (화면이 꺼지거나 배경에 있어도 수 분짜리 일이 이어지게).
     * 상한을 두어 놓치더라도 풀린다
     *
     * @param c    아무 Context
     * @param what wake lock 이름의 뒷말 ("pocketop:" 뒤)
     * @return 잡은 wake lock (세지 않는 것, 3시간 뒤 저절로 풀린다). 다 쓰면 release
     */
    public static android.os.PowerManager.WakeLock awake(Context c, String what) {
        android.os.PowerManager pm = (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
        android.os.PowerManager.WakeLock l = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "pocketop:" + what);
        l.setReferenceCounted(false);
        l.acquire(3 * 60 * 60 * 1000L);
        return l;
    }

    private static String manifest(Context c) throws IOException {
        try {
            org.json.JSONObject m = new org.json.JSONObject();
            m.put("format", FORMAT);
            m.put("package", c.getPackageName());
            m.put("versionCode", io.github.gjaku1031.pocketop.BuildConfig.VERSION_CODE);
            m.put("versionName", io.github.gjaku1031.pocketop.BuildConfig.VERSION_NAME);
            m.put("created", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.ROOT).format(new Date()));
            return m.toString();
        } catch (org.json.JSONException e) {
            throw new IOException(e);
        }
    }

    /** shared_prefs/ 의 설정 파일 전부 (담지 않는 것은 {@link BackupPrefs#included}) */
    private static Map<String, Map<String, ?>> readPrefs(Context c) {
        Map<String, Map<String, ?>> all = new TreeMap<>();
        String[] xml = new File(c.getApplicationInfo().dataDir, "shared_prefs").list();
        if (xml == null) return all;
        for (String x : xml) {
            if (!x.endsWith(".xml")) continue;
            String name = x.substring(0, x.length() - 4);
            if (BackupPrefs.included(name)) all.put(name, c.getSharedPreferences(name, Context.MODE_PRIVATE).getAll());
        }
        return all;
    }

    static String mb(long b) { return String.format(Locale.KOREA, "%,.0fMB", b / 1048576.0); }

    /** 앱 파일 칸: filesDir 바로 아래에서 {@link BackupEntries#APP_KEEP} 에 적은 것만 (나머지는 보지도 않는다) */
    static void addAppFiles(Writer w, File files) throws IOException {
        for (String k : BackupEntries.APP_KEEP) {
            File f = new File(files, k);
            if (f.exists() || Files.isSymbolicLink(f.toPath())) w.add(files, f);
        }
    }

    /** 쪽지 하나의 글을 만드는 일 */
    private interface Note { String text() throws IOException; }

    /** 우분투의 쪽지 둘 ({@link GuestNotes}). 게스트 tar 가 tar 끝 표시까지 쓰므로 그보다 먼저 담는다 */
    static void addGuestNotes(Writer w, File root, long now) throws IOException {
        note(w, BackupEntries.GUEST_ABOUT, now, () -> GuestNotes.about(root, GuestSize.measure(root, 0)));
        note(w, BackupEntries.GUEST_PACKAGES, now, () -> GuestNotes.packages(root));
    }

    /** 글을 만들지 못하면 그 쪽지만 빼고 간다: 없어도 되돌릴 수 있는 백업이다. 담다가 난 실패는 백업의 실패다 */
    private static void note(Writer w, String name, long now, Note n) throws IOException {
        w.at(name);
        byte[] data;
        try {
            data = n.text().getBytes(StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "만들지 못해 담지 않음: " + name, e);
            return;
        }
        w.bytes(name, data, now);
    }

    /** lstat 의 쓰는 칸만 (모드·수정 시각 초·장치·inode) */
    static final class Stat {
        final int mode;
        final long mtime, dev, ino;
        Stat(int mode, long mtime, long dev, long ino) { this.mode = mode; this.mtime = mtime; this.dev = dev; this.ino = ino; }
    }

    /** 링크를 따라가지 않는 stat (운영은 {@link #OS}, 단위 테스트는 JVM 의 unix:mode) */
    interface Lstat { Stat of(String path) throws Exception; }

    static final Lstat OS = path -> { StructStat s = Os.lstat(path); return new Stat(s.st_mode, s.st_mtime, s.st_dev, s.st_ino); };

    /** raw 위에 암호화·gzip 을 쌓은 tar Writer. close 하면 마지막 암호 조각까지 쓰고 raw 도 닫는다 */
    static Writer open(OutputStream raw, char[] password, Lstat lstat) throws IOException {
        DiskOut disk = new DiskOut(raw, System::currentTimeMillis);
        OutputStream enc = BackupCipher.encrypt(new BufferedOutputStream(disk, 1 << 20), password);
        GZIPOutputStream gz = new GZIPOutputStream(enc, 1 << 16) {
            { def.setLevel(Deflater.BEST_SPEED); }
        };
        return new Writer(gz, lstat, disk);
    }

    /**
     * 실제 파일(MediaStore)에 닿는 쓰기를 재는 층: 쓴 바이트, 마지막으로 끝난 쓰기 시각, 지금 쓰는 중이면 시작 시각.
     * 진행 줄이 "읽기는 되는데 파일 쓰기가 안 끝난다" 를 가를 수 있게. 한 번에 256KB 씩 넘긴다.
     */
    static final class DiskOut extends java.io.FilterOutputStream {
        private static final int PIECE = 256 << 10;
        final java.util.function.LongSupplier clock;
        volatile long written, lastWriteMs, writingSinceMs;

        DiskOut(OutputStream out, java.util.function.LongSupplier clockMs) { super(out); this.clock = clockMs; }

        @Override public void write(int b) throws IOException { write(new byte[] {(byte) b}, 0, 1); }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                int k = Math.min(len, PIECE);
                writingSinceMs = clock.getAsLong();
                out.write(b, off, k);
                writingSinceMs = 0;
                lastWriteMs = clock.getAsLong();
                written += k;
                off += k;
                len -= k;
            }
        }
    }

    static final class Writer {
        /** 진행 줄 간격 (따로 도는 타이머) */
        static final long REPORT_MS = 3000;
        /** 파일 쓰기 한 번이 이보다 오래면 진행 줄에 "막힘" 을 붙인다 */
        static final long STUCK_MS = 10_000;
        final OutputStream out;
        final Lstat lstat;
        /** 실제 파일 쪽 (없으면 null: 시험에서 out 에 바로 쓸 때) */
        final DiskOut disk;
        /** 담은 항목 수, 읽은 파일 바이트, 건너뛴 항목(소켓·파이프·장치·lstat 실패) 수. 타이머 스레드가 읽는다 */
        volatile long count, bytes, skipped;
        /** 지금 다루는 tar 이름과 시작 시각 */
        volatile String current = "";
        volatile long currentSinceMs;
        final byte[] buf = new byte[1 << 16];

        Writer(OutputStream out, Lstat lstat) { this(out, lstat, null); }

        Writer(OutputStream out, Lstat lstat, DiskOut disk) {
            this.out = out;
            this.lstat = lstat;
            this.disk = disk;
        }

        /** 진행 줄 한 줄 (타이머가 부른다). 쓰는 스레드가 막혀 있어도 값만 읽으므로 늘 나온다 */
        String heartbeat(long now) {
            StringBuilder b = new StringBuilder(Texts.get(R.string.backup_beat, count, mb(bytes)));
            if (disk != null) {
                b.append(Texts.get(R.string.backup_beat_written, mb(disk.written)));
                long since = disk.writingSinceMs;
                if (since > 0 && now - since >= STUCK_MS) b.append(Texts.get(R.string.backup_beat_stuck, (now - since) / 1000));
                else if (disk.lastWriteMs > 0) b.append(Texts.get(R.string.backup_beat_last, (now - disk.lastWriteMs) / 1000));
                else b.append(Texts.get(R.string.backup_beat_unwritten));
            }
            String cur = current;
            if (!cur.isEmpty()) b.append(Texts.get(R.string.backup_beat_now, cur, (now - currentSinceMs) / 1000));
            if (skipped > 0) b.append(Texts.get(R.string.backup_beat_skipped, skipped));
            return b.toString();
        }

        private void at(String rel) {
            current = rel;
            currentSinceMs = disk != null ? disk.clock.getAsLong() : System.currentTimeMillis();
        }

        /** tar 끝 표시를 쓰고 아래 층(gzip·암호화·파일)까지 닫는다 */
        void close() throws IOException {
            at(Texts.get(R.string.backup_finishing));
            finish();
            out.close();
            at("");
        }

        /**
         * 앱 파일 칸: root 와 그 아래를 "files/" + (base 기준 경로) 로 쓴다. {@link BackupEntries#appFile} 규칙,
         * 정규 파일·폴더만 (심볼릭 링크·소켓·파이프·장치는 열지 않고 건너뛰며 센다). 우분투는 여기로 오지 않는다 ({@link GuestTar}, F-30).
         * 재귀 대신 스택으로 돌고, 같은 폴더(장치·inode)를 두 번 만나면 건너뛴다.
         */
        void add(File base, File root) throws IOException {
            java.util.ArrayDeque<File> todo = new java.util.ArrayDeque<>();
            java.util.Set<String> seenDirs = new java.util.HashSet<>();
            todo.push(root);
            while (!todo.isEmpty()) {
                File f = todo.pop();
                String path = base.toPath().relativize(f.toPath()).toString();
                String rel = BackupEntries.APP_FILES + path;
                if (!BackupEntries.appFile(path)) continue;
                at(rel);
                Stat st;
                try { st = lstat.of(f.getPath()); } catch (Exception e) { Log.w(TAG, "lstat 실패, 건너뜀: " + rel + " " + e); skipped++; continue; }
                int type = st.mode & 0170000;
                int mode = st.mode & 07777;
                if (type == 0040000) {   // 폴더
                    if (!seenDirs.add(st.dev + ":" + st.ino)) { Log.w(TAG, "이미 담은 폴더라 건너뜀 (순환): " + rel); skipped++; continue; }
                    entry(rel + "/", '5', 0, mode, st.mtime, null);
                    count++;
                    String[] kids = f.list();
                    if (kids == null) continue;
                    java.util.Arrays.sort(kids);
                    // 스택이라 거꾸로 넣어야 이름 순서대로 나온다
                    for (int i = kids.length - 1; i >= 0; i--) todo.push(new File(f, kids[i]));
                } else if (type == 0100000) {   // 정규 파일
                    file(f, rel, mode, st.mtime);
                    count++;
                } else {
                    // 심볼릭 링크·소켓·파이프·장치: 담지 않는다 (파이프는 열면 쓰는 쪽이 없어 영원히 기다린다)
                    skipped++;
                }
            }
        }

        private void file(File f, String rel, int mode, long mtime) throws IOException {
            long size = f.length();
            entry(rel, '0', size, mode, mtime, null);
            long left = size;
            try (InputStream in = new FileInputStream(f)) {
                int n;
                while (left > 0 && (n = in.read(buf, 0, (int) Math.min(buf.length, left))) > 0) {
                    out.write(buf, 0, n);
                    left -= n;
                    bytes += n;
                }
            }
            // 읽는 사이 줄었으면 tar 머리에 적은 크기까지 0 으로 채운다
            bytes += left;
            while (left > 0) { int n = (int) Math.min(buf.length, left); java.util.Arrays.fill(buf, 0, n, (byte) 0); out.write(buf, 0, n); left -= n; }
            pad(size);
        }

        void entry(String name, char type, long size, int mode, long mtime, String link) throws IOException {
            byte[] nb = name.getBytes(StandardCharsets.UTF_8);
            if (nb.length > 100) longEntry('L', nb);
            byte[] lb = link == null ? null : link.getBytes(StandardCharsets.UTF_8);
            if (lb != null && lb.length > 100) longEntry('K', lb);
            header(nb, type, size, mode, mtime, lb);
        }

        /** 다른 tar(게스트 tar)의 출력을 그대로 잇는다. 그 tar 가 끝 표시까지 쓴다 */
        void raw(String what, InputStream in) throws IOException {
            at(what);
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                bytes += n;
            }
        }

        /** 메모리의 내용 하나 (머리표·설정 JSON) */
        void bytes(String name, byte[] data, long mtime) throws IOException {
            entry(name, '0', data.length, 0600, mtime, null);
            out.write(data);
            pad(data.length);
            count++;
        }

        void longEntry(char type, byte[] value) throws IOException {
            byte[] data = new byte[value.length + 1];
            System.arraycopy(value, 0, data, 0, value.length);
            header("././@LongLink".getBytes(StandardCharsets.US_ASCII), type, data.length, 0644, 0, null);
            out.write(data);
            pad(data.length);
        }

        void header(byte[] name, char type, long size, int mode, long mtime, byte[] link) throws IOException {
            byte[] h = new byte[512];
            System.arraycopy(name, 0, h, 0, Math.min(100, name.length));
            octal(h, 100, 8, mode);
            octal(h, 108, 8, 0);
            octal(h, 116, 8, 0);
            octal(h, 124, 12, size);
            octal(h, 136, 12, mtime);
            java.util.Arrays.fill(h, 148, 156, (byte) ' ');
            h[156] = (byte) type;
            if (link != null) System.arraycopy(link, 0, h, 157, Math.min(100, link.length));
            System.arraycopy("ustar  \0".getBytes(StandardCharsets.US_ASCII), 0, h, 257, 8);   // GNU 형식
            long sum = 0;
            for (byte b : h) sum += b & 0xff;
            octal(h, 148, 7, sum);
            h[155] = ' ';
            out.write(h);
        }

        void pad(long size) throws IOException {
            int r = (int) (size % 512);
            if (r != 0) out.write(new byte[512 - r]);
        }

        static void octal(byte[] h, int off, int len, long v) {
            String s = Long.toOctalString(v);
            int n = len - 1;
            while (s.length() < n) s = "0" + s;
            byte[] b = s.getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(b, b.length - n, h, off, n);
            h[off + n] = 0;
        }

        void finish() throws IOException { out.write(new byte[1024]); }
    }

    // ================= 가져오기 =================

    /**
     * 파일이 암호화된 Pocketop 백업인지 (가져오기 전에 비밀번호를 물을지 정한다). 첫 8 바이트만 읽는다.
     *
     * @param c   아무 Context
     * @param src 백업 파일의 URI
     * @return 암호화된 백업이면 true. 예전 tar.gz 나 다른 파일이면 false
     * @throws IOException 열지 못했다
     */
    public static boolean encrypted(Context c, Uri src) throws IOException {
        try (InputStream raw = c.getContentResolver().openInputStream(src)) {
            if (raw == null) throw new ShownFailure(() -> Texts.get(R.string.backup_no_open));
            byte[] head = new byte[BackupCipher.MAGIC.length];
            int got = 0;
            for (int n; got < head.length && (n = raw.read(head, got, head.length - got)) > 0; ) got += n;
            return BackupCipher.isEncrypted(java.util.Arrays.copyOf(head, got));
        }
    }

    /**
     * 백업 파일을 filesDir/import 에 다 풀고 끝까지 확인한 뒤에야 바꾼다 (실패하면 기존 그대로):
     * 우분투는 linuxfs 바꿔치기, 앱 파일은 하나씩 덮기, 설정은 Editor 로 다시 넣기. 끝나면 앱을 다시 띄워야 한다.
     * 다른 패키지의 앱이 만든 백업이면 경로와 설정을 이 앱의 것으로 바꿔 넣는다 ({@link Relocation}, {@link ImportPrefs}).
     * 바꾸기 전에 터미널·데스크탑을 멈추고 게스트 프로그램이 끝난 것을 확인한다. 됐으면 멈춘 채로 둔다: 다시 뜬 앱이 복원한 우분투에서 띄운다.
     * 안 됐으면 풀던 것(수 GB)을 치우고 던진다: 꽉 찬 저장소에서 데스크탑을 다시 띄우지 않게.
     *
     * @param c          아무 Context
     * @param src        백업 파일의 URI
     * @param password   암호화된 백업이면 필요 (없으면 {@link NeedsPassword}). 다 쓰면 지운다. 예전 tar.gz 면 null 이어도 된다
     * @param p          진행 글을 받을 곳
     * @param swap       false: 시험용 — filesDir/import 에 풀기만 하고 바꾸지 않는다
     * @param keepLocked 명령으로 바뀌지 않는 설정 열쇠(settings.CommandLocked)는 지금 값을 둔다 (명령으로 시작한 복원)
     * @return 사용자가 볼 남은 일을 읽는 쪽의 언어로 꺼내는 것 (옮기지 못한 것이 있을 때). 없으면 null
     * @throws IOException 풀거나 확인하거나 바꾸지 못했다 (비밀번호가 없으면 {@link NeedsPassword})
     */
    public static java.util.function.Supplier<String> restore(Context c, Uri src, char[] password, Progress p, boolean swap, boolean keepLocked) throws IOException {
        File files = c.getFilesDir();
        // 앞 가져오기가 끊긴 것을 먼저 정리한다: 여기서 처음 부르면 아래에서 풀어 놓는 것까지 치우게 된다
        GuestInstall install = GuestInstall.get(c);
        Relocation move = new Relocation(c.getPackageName(), files.getCanonicalPath());
        File stage = new File(files, "import");
        // 앞 시험이 풀어 둔 우분투가 남아 있을 수 있다: 셸로 지운다 (Java 로 돌면 UTF-8 아닌 이름에서 abort, F-30)
        Trees.removeTree(stage);
        needRoom(c, src);
        return orClear(files, () -> unpackAndSwap(c, src, password, p, swap, keepLocked, install, move, stage));
    }

    /** {@link #restore} 의 본체: stage 에 풀고 바꾼다. 안 됐을 때 stage 를 치우는 것은 부른 쪽({@link #orClear})이다 */
    private static java.util.function.Supplier<String> unpackAndSwap(Context c, Uri src, char[] password, Progress p, boolean swap, boolean keepLocked,
            GuestInstall install, Relocation move, File stage) throws IOException {
        File files = c.getFilesDir();
        if (!stage.mkdirs()) throw new ShownFailure(() -> Texts.get(R.string.backup_no_stage));
        Unpacked u = new Unpacked();
        java.util.concurrent.ScheduledExecutorService beat = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
                r -> { Thread t = new Thread(r, "pocketop-import-beat"); t.setDaemon(true); return t; });
        long startMs = System.currentTimeMillis();
        beat.scheduleWithFixedDelay(() -> {
            try {
                Log.i(TAG, String.format(Locale.KOREA, "가져오는 중 (%d초): 항목 %,d개 · %s · 지금 %s", (System.currentTimeMillis() - startMs) / 1000,
                        u.count, mb(u.bytes), u.current));
            } catch (Throwable t) { Log.w(TAG, "진행 줄 실패", t); }
        }, Writer.REPORT_MS, Writer.REPORT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        try (InputStream raw = c.getContentResolver().openInputStream(src)) {
            if (raw == null) throw new ShownFailure(() -> Texts.get(R.string.backup_no_open));
            BufferedInputStream peek = new BufferedInputStream(raw, 1 << 20);
            peek.mark(16);
            byte[] head = new byte[BackupCipher.MAGIC.length];
            int got = readUpTo(peek, head);
            peek.reset();
            if (BackupCipher.isBeforeRename(java.util.Arrays.copyOf(head, got))) throw new ShownFailure(() -> Texts.get(R.string.backup_before_rename));
            InputStream plain;
            if (BackupCipher.isEncrypted(java.util.Arrays.copyOf(head, got))) {
                if (password == null) throw new NeedsPassword();
                p.on(Texts.get(R.string.backup_checking_password));
                plain = BackupCipher.decrypt(peek, password);
            } else {
                plain = peek;   // 예전 우분투 백업 (암호화 없는 tar.gz)
            }
            unzip(plain, in -> unpack(in, stage, GuestTar.extractor(stage, new File(c.getCacheDir(), "backup-tar-x.log"), install::freeBytes), p, u, move));
        } finally {
            beat.shutdownNow();
            if (password != null) java.util.Arrays.fill(password, '\0');
        }
        if (u.linksCopied + u.linksSkipped > 0)
            p.on(Texts.get(R.string.backup_links, u.linksCopied,
                    u.linksSkipped > 0 ? Texts.get(R.string.backup_links_left, u.linksSkipped) : ""));
        boolean guest = u.guest, appFiles = u.appFiles;
        String prefsJson = u.prefsJson;
        long count = u.count, bytes = u.bytes;
        if (guest && !new File(stage, "linuxfs/usr/bin/bash").isFile()) throw new ShownFailure(() -> Texts.get(R.string.backup_ubuntu_incomplete));
        if (guest) lockDir(new File(stage, BackupEntries.GUEST_DIR));
        if (!guest && !appFiles && prefsJson == null) throw new ShownFailure(() -> Texts.get(R.string.backup_not_backup));
        Map<String, Map<String, Object>> prefs = prefsJson == null ? null : BackupPrefs.fromJson(prefsJson);
        String what = (guest ? Texts.get(R.string.backup_part_ubuntu) : "") + (prefs != null ? Texts.get(R.string.backup_part_prefs, prefs.size()) : "")
                + (appFiles ? Texts.get(R.string.backup_part_files) : "");
        // '끝: …' 으로 시작: 로그 줄이 'restoretest 끝: …' 이 되어 tools/debug/gui-wait.sh 의 끝 패턴 'restoretest (끝|실패)' 와 맞는다
        if (!swap) {
            @NotShown("시험 풀기의 진행은 로그로만 간다") String end = String.format(Locale.KOREA, "끝: 시험 풀기 %s· 파일 %,d개 · %s (import/)", what, count, mb(bytes));
            p.on(end);
            return null;
        }
        ImportPrefs table = move.moved() && prefs != null ? new ImportPrefs(prefs) : null;
        java.util.function.Supplier<String> note = move.moved() ? adopt(c, new File(stage, BackupEntries.GUEST_DIR), guest, move, table) : null;
        boolean done = false;
        try {
            if (guest) ImportSwap.swap(files, stage, install::stopGuest);
            if (appFiles) moveInto(new File(stage, BackupEntries.APP_FILES), files);
            List<String> keptOff = new ArrayList<>();
            if (table != null) keptOff = applyPrefs(c, table.kept, false, keepLocked);
            else if (prefs != null) keptOff = applyPrefs(c, prefs, true, keepLocked);
            if (!keptOff.isEmpty()) p.on(Texts.get(R.string.set_kept_off, String.join(", ", keptOff)));
            if (guest) {
                Trees.flush();   // 표시를 지우면 예전 우분투를 버린다: 새것이 먼저 디스크에 닿아야 한다
                ImportSwap.commit(files);
                LinuxRuntime.rootReplaced();
            }
            done = true;
        } finally {
            if (guest && !done) {
                try {
                    if (ImportSwap.undo(files)) LinuxRuntime.rootReplaced();
                } finally {
                    install.resumeGuest();
                }
            }
        }
        // 여기부터는 치우기다: 못 치워도 가져오기는 됐다 (deleteTree 는 실패를 로그에만 남긴다)
        deleteTree(stage);
        p.on(Texts.get(R.string.backup_imported_line, what, count, mb(bytes)));
        deleteTree(new File(files, ImportSwap.OLD));
        return note;
    }

    /** 가져오기의 일 하나 */
    interface Import { java.util.function.Supplier<String> run() throws IOException; }

    /**
     * 가져오기를 돌리고, 던지면 풀던 것과 되돌리며 치워 둔 우분투를 지운다. 예전 우분투({@link ImportSwap#OLD})는 건드리지 않는다:
     * 되돌리지 못한 때면 그것이 하나뿐인 사용자의 우분투다.
     */
    static java.util.function.Supplier<String> orClear(File files, Import work) throws IOException {
        boolean done = false;
        try {
            java.util.function.Supplier<String> note = work.run();
            done = true;
            return note;
        } finally {
            if (!done) {
                deleteTree(new File(files, ImportSwap.STAGE));
                for (File f : ImportSwap.trash(files)) deleteTree(f);
            }
        }
    }

    /**
     * 틀림없이 모자랄 때만 막는다. 푼 크기는 백업에 적혀 있지 않다. 다만 압축된 파일보다 작게 풀리지는 않으므로
     * (지금 우분투와 나란히 풀린다) 빈자리가 파일보다도 적으면 될 수 없다. 앞 가져오기가 남긴 것을 아직 치우는 중이면 빈자리를 알 수 없어 막지 않는다:
     * 풀다 모자라면 {@link #orClear} 가 치운다.
     *
     * @param c   아무 Context
     * @param src 백업 파일의 URI
     * @throws ShownFailure 자리가 모자란다 (그 까닭이 사용자 글)
     */
    static void needRoom(Context c, Uri src) throws ShownFailure {
        if (ImportSwap.leftovers(c.getFilesDir())) return;
        long size = -1;
        try (android.os.ParcelFileDescriptor f = c.getContentResolver().openFileDescriptor(src, "r")) {
            if (f != null) size = f.getStatSize();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "백업 파일의 크기를 모름: 자리를 미리 보지 않는다", e);
        }
        needRoom(size, GuestInstall.get(c).freeBytes());
    }

    /**
     * {@link #needRoom(Context, Uri)} 의 셈.
     *
     * @param size 백업 파일의 바이트 (모르면 0 이하: 막지 않는다)
     * @param free 앱 저장소의 남은 바이트
     * @throws ShownFailure 자리가 모자란다
     */
    static void needRoom(long size, long free) throws ShownFailure {
        // 이미 압축된 내용이면 백업이 머리와 암호 꼬리만큼 푼 것보다 조금 클 수 있다: 그만큼은 봐준다
        long need = size - size / 50 - (64L << 20);
        if (free < need) throw new ShownFailure(() -> Texts.get(R.string.backup_no_room, need >> 20, free >> 20));
    }

    interface Unzipped { void read(InputStream tar) throws IOException; }

    /** 암호를 벗긴 백업의 gzip 을 풀어 읽고, 파일 끝까지 확인한다. 백업을 쓰는 쪽은 처음부터 늘 gzip 조각 하나로 냈다: 둘 이상이면 우리 것이 아니다 */
    static void unzip(InputStream plain, Unzipped to) throws IOException {
        InputStream in;
        try {
            in = new OneGzip(plain, 1 << 16, () -> new ShownFailure(() -> Texts.get(R.string.backup_not_ours)));
        } catch (java.util.zip.ZipException | java.io.EOFException e) {
            // 암호화도 gzip 도 아닌 파일 (12-01 실기: 글 파일을 고르면 'Not in GZIP format' 이 화면에 나갔다)
            throw new ShownFailure(() -> Texts.get(R.string.backup_not_pocketopbak), e);
        }
        to.read(in);
        // tar 끝 뒤의 gzip 꼬리(CRC)와 마지막 암호 조각까지 읽어야 파일 전체가 확인된다 (잘린 파일을 여기서 거른다)
        byte[] buf = new byte[1 << 16];
        drain(in, buf);
        drain(plain, buf);
    }

    /** /var/lock 이 가리키는 폴더. /run 안은 백업에 담지 않고, 부팅이 없는 우분투라 만들어 주는 것도 없다 */
    static void lockDir(File root) throws IOException {
        File lock = new File(root, "run/lock");
        if (new SafeDirs(root).safe(lock)) Files.createDirectories(lock.toPath());
    }

    /** 우분투 안에서 본 알림 파일 (옮기지 못한 설정과, 이전 앱의 경로가 든 파일) */
    private static final String REPORT = "/var/lib/pocketop/import-report.txt";

    /**
     * 다른 앱의 우분투를 이 앱의 것으로 만든다 (바꿔 넣기 전, 풀어 놓은 자리에서): 우리 게스트 파일을 이 앱의 것으로 맞추고
     * (위젯 이름이 바뀌므로 데스크탑이 뜨기 전에 새 위젯이 있어야 한다), 배치 파일의 위젯 이름을 바꾸고, 옮기지 못한 것을 적어 둔다.
     * @return 사용자에게 알릴 한 줄을 꺼내는 것. 옮기지 못한 것이 없으면 null
     */
    private static java.util.function.Supplier<String> adopt(Context c, File root, boolean guest, Relocation move, ImportPrefs table) throws IOException {
        List<String> left = table == null ? java.util.Collections.emptyList() : table.left;
        Log.i(TAG, "다른 앱의 백업: 이전 경로가 든 파일 " + move.staleCount() + "개, 옮기지 못한 설정 " + left);
        if (guest) {
            try {
                GuestFiles.Source apk = path -> c.getAssets().open(path);
                SafeDirs dirs = new SafeDirs(root);
                // 백업의 폴더가 링크면 지금 쓰는 우분투에 쓰게 된다: 그때는 바꿔 넣은 뒤의 맞추기(LinuxRuntime)에 맡긴다
                boolean plain = true;
                for (GuestFiles.Entry e : GuestFiles.index(apk)) plain &= dirs.safe(new File(root, e.path).getParentFile());
                if (plain) GuestFiles.sync(apk, root, null);
                else Log.w(TAG, "게스트 파일 자리가 링크라 지금 맞추지 않음");
            } catch (FileNotFoundException e) {
                Log.w(TAG, "게스트 파일이 안 든 APK (로컬 빌드): 백업의 것을 쓴다", e);
            }
            if (move.renameWidget(root)) Log.i(TAG, "상단바 위젯 이름을 이 앱의 것으로 바꿈");
            StringBuilder head = new StringBuilder(Texts.get(R.string.import_report_again)).append('\n');
            if (!left.isEmpty()) head.append('\n').append(Texts.get(R.string.import_report_settings)).append('\n').append(String.join("\n", left)).append('\n');
            File f = new File(root, REPORT.substring(1));
            if (!new SafeDirs(root).safe(f.getParentFile())) throw new ShownFailure(() -> Texts.get(R.string.backup_ubuntu_incomplete));
            Files.createDirectories(f.getParentFile().toPath());
            Files.deleteIfExists(f.toPath());
            Files.write(f.toPath(), move.report(head.toString(), Texts.get(R.string.import_report_files)));
        }
        if (left.isEmpty() && move.staleCount() == 0) return null;
        int files = move.staleCount();
        return guest ? () -> Texts.get(R.string.import_left, left.size(), files, REPORT) : () -> Texts.get(R.string.import_left_settings, String.join(", ", left));
    }

    /** 풀어 본 결과 */
    static final class Unpacked {
        boolean guest, appFiles;
        /** 하드 링크를 복사로 채운 수, 이름이 UTF-8 이 아니라 채우지 못한 수 */
        int linksCopied, linksSkipped;
        String prefsJson;
        /** 진행 타이머가 읽는다 */
        volatile long count, bytes;
        @NotShown("진행 타이머의 로그 줄") volatile String current = "(시작)";

        void now(@NotShown("진행 타이머의 로그 줄") String what) { current = what; }
    }

    /** 우분투 항목(linuxfs/…)을 받아 푸는 쪽: 열면 tar 프로세스에 그대로 흘리고, 끝내면 그 tar 가 끝나기를 기다린다 */
    interface GuestSink {
        OutputStream begin() throws IOException;
        void end() throws IOException;
        /** 끝까지 넘기지 못했다: 받는 tar 를 끝내고 돌아온다. 열지 않았으면 아무것도 하지 않는다 */
        void stop();
    }

    /**
     * 백업 tar 스트림을 stage 에 푼다. 설정·머리표는 메모리로, 앱 파일(files/…)은 Java 로, 우분투(linuxfs/…)는 tar 블록을
     * 바이트 그대로 sink 의 tar 에 흘린다: 우분투 안에는 이름이 UTF-8 이 아닌 파일이 있어 Java 로 만들면 이름이 깨진다 (실기,
     * File.list() 가 CheckJNI 에서 프로세스째 멈춤). 우분투 항목은 이름이 linuxfs/ 로 시작하고 ".." 이 없는 것만 넘긴다.
     */
    static Unpacked unpack(InputStream in, File stage, GuestSink sink, Progress p) throws IOException {
        return unpack(in, stage, sink, p, new Unpacked(), null);
    }

    /** @param move 우분투의 링크를 이 앱의 자리로 바꾸는 규칙. null 이면 담긴 그대로 (시험) */
    static Unpacked unpack(InputStream in, File stage, GuestSink sink, Progress p, Unpacked u, Relocation move) throws IOException {
        boolean done = false;
        try {
            unpackAll(in, stage, sink, p, u, move);
            done = true;
            return u;
        } finally {
            // tar 가 입력을 기다리며 남으면, 부른 쪽이 stage 를 치우는 동안에도 거기에 쓸 수 있다
            if (!done && sink != null) sink.stop();
        }
    }

    private static void unpackAll(InputStream in, File stage, GuestSink sink, Progress p, Unpacked u, Relocation move) throws IOException {
        long lastReport = System.currentTimeMillis();
        byte[] h = new byte[512], buf = new byte[1 << 16];
        SafeDirs dirs = new SafeDirs(stage);
        OutputStream guestOut = null;
        Writer longs = null;   // guestOut 에 긴 링크 항목을 쓰는 손
        java.io.ByteArrayOutputStream pendingLong = new java.io.ByteArrayOutputStream();   // L 항목의 블록 그대로 (다음 항목이 우분투면 함께 넘긴다). K(긴 링크 대상)는 링크를 넘길 때 다시 만든다
        String longName = null, longLink = null;
        byte[] longNameRaw = null, longLinkRaw = null;
        // 하드 링크(이름, 대상): 앱 데이터 폴더에서는 링크를 만들 수 없어(SELinux, 시스템 tar 'can't link … Permission denied') tar 에 넘기지 않고 끝난 뒤 복사로 채운다
        List<byte[][]> hardLinks = new ArrayList<>();
        while (true) {
            if (!readFully(in, h)) break;
            boolean empty = true;
            for (byte b : h) if (b != 0) { empty = false; break; }
            if (empty) break;
            char type = (char) h[156];
            long size = parseNumber(h, 124, 12);
            if (size < 0 || size > Long.MAX_VALUE - 512) throw new ShownFailure(() -> Texts.get(R.string.backup_damaged_size));
            readable(h);
            int mode = (int) parseNumber(h, 100, 8);
            String name = longName != null ? longName : cstr(h, 0, 100);
            String link = longLink != null ? longLink : cstr(h, 157, 100);
            // 이 형식을 만드는 쪽(Java Writer, 게스트 GNU tar --format=gnu)이 내지 않는 종류(pax x·g, GNU 희소 S·이어진 볼륨 M 등)는 거절:
            // 넘기면 그 머리가 뒤 항목의 이름·크기를 바꿔, 이름 규칙을 거친 것과 다른 자리에 풀릴 수 있다
            if (!KNOWN_TYPES.contains(type)) throw new ShownFailure(() -> Texts.get(R.string.backup_unknown_entry, type, name));
            if (type == 'L' || type == 'K') {
                if (size > 1 << 16) throw new ShownFailure(() -> Texts.get(R.string.backup_damaged_name));
                byte[] data = new byte[(int) (size + pad(size))];
                if (!readFully(in, data)) throw new ShownFailure(() -> Texts.get(R.string.backup_cut));
                if (type == 'L') { pendingLong.write(h); pendingLong.write(data); }
                byte[] raw = cbytes(data, 0, (int) size);
                String s = new String(raw, StandardCharsets.UTF_8);
                if (type == 'L') { longName = s; longNameRaw = raw; } else { longLink = s; longLinkRaw = raw; }
                continue;
            }
            byte[] nameRaw = longNameRaw != null ? longNameRaw : cbytes(h, 0, 100);
            byte[] linkRaw = longLinkRaw != null ? longLinkRaw : cbytes(h, 157, 100);
            longName = null; longLink = null; longNameRaw = null; longLinkRaw = null;
            u.now(name);
            if (guestName(name) && type == '1') {
                pendingLong.reset();
                if (guestName(link)) hardLinks.add(new byte[][] {nameRaw, linkRaw});
                else Log.w(TAG, "우분투 밖을 가리키는 하드 링크라 건너뜀: " + name);
                skip(in, size + pad(size));
                u.guest = true;
                u.count++;
                continue;
            }
            if (guestName(name)) {
                if (guestOut == null) { guestOut = sink.begin(); longs = new Writer(guestOut, null); }
                pendingLong.writeTo(guestOut);
                pendingLong.reset();
                if (type == '2') linkRaw = setLink(longs, h, move == null ? linkRaw : move.link(linkRaw));
                guestOut.write(h);
                boolean look = move != null && (type == '0' || type == 0 || type == '7');
                if (look) move.fileBegins();
                // 머리의 크기만큼 블록이 따른다 (폴더·링크·장치는 크기 0). tar 가 종류마다 해석한다
                long left = size + pad(size);
                while (left > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n < 0) throw new ShownFailure(() -> Texts.get(R.string.backup_cut));
                    guestOut.write(buf, 0, n);
                    if (look) move.fileData(buf, n);
                    left -= n;
                }
                if (look) move.fileEnds(nameRaw);
                u.guest = true;
                u.count++;
                if (type == '0' || type == 0) u.bytes += size;
            } else {
                pendingLong.reset();
                BackupEntries.Entry e = BackupEntries.of(name);
                if (e == null || e.kind == BackupEntries.Kind.GUEST) { skip(in, size + pad(size)); continue; }
                if (e.kind == BackupEntries.Kind.MANIFEST || e.kind == BackupEntries.Kind.PREFS) {
                    if (type != '0' && type != 0) { skip(in, size + pad(size)); continue; }
                    String text = new String(small(in, size, e.kind == BackupEntries.Kind.PREFS ? MAX_PREFS : MAX_MANIFEST), StandardCharsets.UTF_8);
                    skip(in, pad(size));
                    if (e.kind == BackupEntries.Kind.MANIFEST) checkManifest(text, move);
                    else u.prefsJson = text;
                    continue;
                }
                // 앱 파일: 폴더·정규 파일만 (링크는 담지 않는다)
                File f = new File(stage, BackupEntries.APP_FILES + e.path);
                if (type == '5') {
                    if (!dirs.safe(f)) { Log.w(TAG, "심볼릭 링크 아래라 건너뜀: " + name); continue; }
                    f.mkdirs();
                    try { Os.chmod(f.getPath(), mode == 0 ? 0755 : mode); } catch (Exception ignored) { }
                } else if (type == '0' || type == 0) {
                    if (!dirs.safe(f.getParentFile())) { Log.w(TAG, "심볼릭 링크 아래라 건너뜀: " + name); skip(in, size + pad(size)); continue; }
                    f.getParentFile().mkdirs();
                    if (Files.isSymbolicLink(f.toPath())) Files.delete(f.toPath());
                    try (OutputStream out = new FileOutputStream(f)) {
                        long left = size;
                        while (left > 0) {
                            int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                            if (n < 0) throw new ShownFailure(() -> Texts.get(R.string.backup_cut));
                            out.write(buf, 0, n);
                            left -= n;
                        }
                    }
                    skip(in, pad(size));
                    try { Os.chmod(f.getPath(), mode); } catch (Exception ignored) { }
                    u.bytes += size;
                } else {
                    skip(in, size + pad(size));
                    continue;
                }
                u.appFiles = true;
                u.count++;
            }
            if (System.currentTimeMillis() - lastReport >= Writer.REPORT_MS) {
                lastReport = System.currentTimeMillis();
                p.on(Texts.get(R.string.backup_importing, u.count, mb(u.bytes)));
            }
        }
        if (guestOut != null) {
            u.now("(tar 가 끝나기를 기다림)");
            guestOut.write(new byte[1024]);   // tar 끝 표시
            sink.end();
        }
        u.now("(하드 링크 " + hardLinks.size() + "개 채우는 중)");
        for (byte[][] l : hardLinks) copyHardLink(stage, dirs, l[0], l[1], u);
        if (!hardLinks.isEmpty()) Log.i(TAG, "하드 링크 " + u.linksCopied + "개를 복사로 채움, 못 채움 " + u.linksSkipped);
    }

    /**
     * 심볼릭 링크 머리의 대상을 to 로 바꾼다. 100바이트를 넘으면 GNU 긴 링크(K) 항목을 먼저 out 에 쓴다.
     * 하나라도 바뀌면 검사합도 다시 쓴다 (짧은 대상이 그대로면 머리도 그대로다)
     */
    private static byte[] setLink(Writer out, byte[] h, byte[] to) throws IOException {
        if (to.length > 100) out.longEntry('K', to);
        byte[] field = java.util.Arrays.copyOf(to, 100);
        if (java.util.Arrays.equals(field, java.util.Arrays.copyOfRange(h, 157, 257))) return to;
        System.arraycopy(field, 0, h, 157, 100);
        seal(h);
        return to;
    }

    /** 크기 말고 수를 적는 칸 {자리, 길이}: 모드·uid·gid·시각·장치 번호 둘 */
    private static final int[][] NUMBERS = {{100, 8}, {108, 8}, {116, 8}, {136, 12}, {329, 8}, {337, 8}};

    /**
     * 폰의 tar(toybox)가 읽지 못하는 수를 0 으로 바꾸고 검사합을 다시 쓴다. GNU tar 는 1970년보다 앞선 시각을 음수 이진수로 적는데,
     * 안드로이드 13 부터의 toybox 는 그 머리에서 'bad header' 로 끝나 우분투가 통째로 안 풀린다. 읽을 수 있는 머리는 그대로다.
     */
    static void readable(byte[] h) {
        boolean changed = false;
        for (int[] n : NUMBERS) {
            if (parseNumber(h, n[0], n[1]) >= 0) continue;
            Writer.octal(h, n[0], n[1], 0);
            changed = true;
        }
        if (changed) seal(h);
    }

    /** 머리의 검사합을 다시 쓴다 */
    private static void seal(byte[] h) {
        java.util.Arrays.fill(h, 148, 156, (byte) ' ');
        long sum = 0;
        for (byte b : h) sum += b & 0xff;
        Writer.octal(h, 148, 7, sum);
        h[155] = ' ';
    }

    /** tar 이름 칸의 바이트 (NUL 앞까지) */
    static byte[] cbytes(byte[] h, int off, int len) {
        int end = off;
        while (end < off + len && h[end] != 0) end++;
        return java.util.Arrays.copyOfRange(h, off, end);
    }

    /**
     * 하드 링크 하나를 대상 파일의 복사로 채운다 (모드·시각 그대로). 이름이 UTF-8 이 아니면 Java 로 그 파일을 만들 수 없어 건너뛰고 센다.
     * 쓰는 자리는 stage 안이고 심볼릭 링크를 거치지 않는지 본다 (남이 만든 백업이 stage 밖에 쓰지 못하게).
     */
    private static void copyHardLink(File stage, SafeDirs dirs, byte[] nameRaw, byte[] targetRaw, Unpacked u) {
        String name = strictUtf8(nameRaw), target = strictUtf8(targetRaw);
        if (name == null || target == null) { u.linksSkipped++; Log.w(TAG, "이름이 UTF-8 이 아닌 하드 링크라 못 채움"); return; }
        File dst = new File(stage, name), src = new File(stage, target);
        try {
            if (!dirs.safe(dst.getParentFile()) || !dirs.safe(src.getParentFile()) || !Files.isRegularFile(src.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                u.linksSkipped++;
                Log.w(TAG, "하드 링크를 못 채움 (대상이 파일이 아니거나 링크 아래): " + name + " → " + target);
                return;
            }
            Files.copy(src.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.COPY_ATTRIBUTES, java.nio.file.LinkOption.NOFOLLOW_LINKS);
            u.linksCopied++;
        } catch (IOException e) {
            u.linksSkipped++;
            Log.w(TAG, "하드 링크 복사 실패: " + name + " → " + target + " " + e);
        }
    }

    /** 바이트가 올바른 UTF-8 이면 그 글, 아니면 null */
    private static String strictUtf8(byte[] b) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            return null;
        }
    }

    /** 받는 tar 항목 종류: 보통 파일(0·NUL·7), 하드 링크, 심볼릭 링크, 장치·폴더·FIFO, GNU 긴 이름(L·K) */
    static final java.util.Set<Character> KNOWN_TYPES = new java.util.HashSet<>(java.util.Arrays.asList(
            '0', (char) 0, '7', '1', '2', '3', '4', '5', '6', 'L', 'K'));

    /** 우분투 항목 이름인지: linuxfs/ 로 시작, 절대 경로·".." 칸 없음 (이름의 나머지 바이트는 따지지 않는다) */
    static boolean guestName(String name) {
        if (!name.startsWith(BackupEntries.GUEST_DIR + "/")) return false;
        for (String part : name.split("/", -1)) if (part.equals("..")) return false;
        return true;
    }

    private static void checkManifest(String text, Relocation move) throws IOException {
        try {
            org.json.JSONObject m = new org.json.JSONObject(text);
            int format = m.getInt("format");
            if (format > FORMAT) throw new ShownFailure(() -> Texts.get(R.string.backup_too_new, format));
            if (move != null) move.from(m.has("package") ? m.getString("package") : null);
        } catch (org.json.JSONException e) {
            throw new ShownFailure(() -> Texts.get(R.string.backup_bad_manifest), e);
        }
    }

    /** 앱 파일: 풀어 둔 것을 filesDir 의 같은 자리로 하나씩 옮긴다 (있으면 덮는다) */
    private static void moveInto(File from, File to) throws IOException {
        String[] kids = from.list();
        if (kids == null) return;
        for (String k : kids) {
            File src = new File(from, k), dst = new File(to, k);
            if (Files.isSymbolicLink(src.toPath())) continue;
            if (src.isDirectory()) {
                if (Files.isSymbolicLink(dst.toPath()) || dst.isFile()) deleteTree(dst);
                if (!dst.isDirectory() && !dst.mkdirs()) throw new ShownFailure(() -> Texts.get(R.string.backup_no_folder, k));
                moveInto(src, dst);
            } else {
                deleteTree(dst);
                if (!src.renameTo(dst)) throw new ShownFailure(() -> Texts.get(R.string.backup_no_move_file, k));
            }
        }
    }

    /**
     * 설정 파일마다 다시 넣는다. clear 면 있던 값을 지우고, 아니면 얹는다 (commit: 앱을 곧 다시 띄우므로 디스크에 쓰인 뒤에 돌아온다)
     * @return 명령으로 시작한 복원이라 꺼진 채 둔 열쇠들 ({@link io.github.gjaku1031.pocketop.settings.AskToTurnOn})
     */
    private static List<String> applyPrefs(Context c, Map<String, Map<String, Object>> prefs, boolean clear, boolean keepLocked) throws IOException {
        List<String> keptOff = new ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> f : prefs.entrySet()) {
            if (!BackupPrefs.included(f.getKey())) continue;
            android.content.SharedPreferences now = c.getSharedPreferences(f.getKey(), Context.MODE_PRIVATE);
            if (keepLocked) keptOff.addAll(BackupPrefs.keptOff(f.getKey(), f.getValue(), now.getAll(), clear));
            android.content.SharedPreferences.Editor ed = now.edit();
            if (clear) ed.clear();
            for (Map.Entry<String, Object> e : BackupPrefs.replaced(f.getKey(), f.getValue(), now.getAll(), keepLocked).entrySet()) {
                Object v = e.getValue();
                String k = e.getKey();
                if (v instanceof String) ed.putString(k, (String) v);
                else if (v instanceof Integer) ed.putInt(k, (Integer) v);
                else if (v instanceof Long) ed.putLong(k, (Long) v);
                else if (v instanceof Float) ed.putFloat(k, (Float) v);
                else if (v instanceof Boolean) ed.putBoolean(k, (Boolean) v);
                else if (v instanceof java.util.Set) {
                    @SuppressWarnings("unchecked") java.util.Set<String> set = (java.util.Set<String>) v;
                    ed.putStringSet(k, set);
                }
            }
            if (!ed.commit()) throw new ShownFailure(() -> Texts.get(R.string.backup_no_write_prefs, f.getKey()));
        }
        return keptOff;
    }

    /**
     * 풀 자리(stage 안)의 폴더가 심볼릭 링크를 거치지 않는지. 백업 안의 링크(예: x → /data/…) 아래로
     * 파일을 쓰면 stage 밖에 써진다. 확인한 폴더는 기억해 같은 폴더의 파일 수만큼 다시 보지 않는다.
     */
    static final class SafeDirs {
        private final java.nio.file.Path root;
        private final java.util.Set<String> ok = new java.util.HashSet<>();

        SafeDirs(File root) { this.root = root.toPath(); }

        boolean safe(File dir) {
            if (dir == null) return false;
            String key = dir.getPath();
            if (ok.contains(key)) return true;
            for (java.nio.file.Path q = dir.toPath(); q != null && !q.equals(root); q = q.getParent()) {
                if (!q.startsWith(root)) return false;
                if (Files.isSymbolicLink(q)) return false;
            }
            ok.add(key);
            return true;
        }
    }

    /** size 바이트를 메모리로 (상한을 넘으면 손상으로 본다) */
    private static byte[] small(InputStream in, long size, int max) throws IOException {
        if (size < 0 || size > max) throw new ShownFailure(() -> Texts.get(R.string.backup_damaged_size));
        byte[] data = new byte[(int) size];
        if (!readFully(in, data)) throw new ShownFailure(() -> Texts.get(R.string.backup_cut));
        return data;
    }

    private static void drain(InputStream in, byte[] buf) throws IOException {
        while (in.read(buf) >= 0) { /* 끝까지 읽어 확인만 */ }
    }

    private static int readUpTo(InputStream in, byte[] b) throws IOException {
        int got = 0;
        for (int n; got < b.length && (n = in.read(b, got, b.length - got)) > 0; ) got += n;
        return got;
    }

    static long pad(long size) { long r = size % 512; return r == 0 ? 0 : 512 - r; }

    static boolean readFully(InputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) { if (off == 0) return false; throw new ShownFailure(() -> Texts.get(R.string.backup_cut)); }
            off += n;
        }
        return true;
    }

    static void skip(InputStream in, long n) throws IOException {
        byte[] b = new byte[8192];
        while (n > 0) { int r = in.read(b, 0, (int) Math.min(b.length, n)); if (r < 0) throw new ShownFailure(() -> Texts.get(R.string.backup_cut)); n -= r; }
    }

    /**
     * tar 머리의 수. 8진수 글자, 또는 첫 비트가 서 있으면 이진수다: GNU tar 는 8진수 11자리에 안 들어가는 크기(8GiB 이상)를 이진수로 적는다.
     * 규칙은 {@code guest/TarReader} 의 것과 같다.
     *
     * @return 그 수. 이진수가 음수이거나 long 에 안 들어가면 -1
     */
    static long parseNumber(byte[] h, int off, int len) {
        long v = 0;
        if ((h[off] & 0x80) != 0) {
            if ((h[off] & 0x7f) != 0) return -1;
            for (int i = off + 1; i < off + len; i++) {
                if (v >>> 55 != 0) return -1;
                v = v << 8 | h[i] & 0xff;
            }
            return v;
        }
        boolean seen = false;
        for (int i = off; i < off + len; i++) {
            byte b = h[i];
            if (b >= '0' && b <= '7') { v = v * 8 + (b - '0'); seen = true; }
            else if (seen || b == 0) break;
        }
        return v;
    }

    static String cstr(byte[] h, int off, int len) {
        int end = off;
        while (end < off + len && h[end] != 0) end++;
        return new String(h, off, end - off, StandardCharsets.UTF_8);
    }

    /** 심볼릭 링크는 따라가지 않고 지운다. 우분투 이름이 닿을 수 있어 Java 로 돌지 않는다 ({@link Trees}, F-30). 실패는 로그만 */
    static void deleteTree(File f) {
        if (f == null) return;
        try { Trees.removeTree(f); } catch (IOException e) { Log.w(TAG, e.getMessage()); }
    }
}
