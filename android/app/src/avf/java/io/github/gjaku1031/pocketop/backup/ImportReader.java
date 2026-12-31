package io.github.gjaku1031.pocketop.backup;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * 가져오기의 첫 번째 읽기: 백업을 끝까지 읽어 무엇을 옮길지 정하고, 쓸 수 없는 백업을 여기서 거른다. 우분투는 건드리지 않는다.
 * <p>
 * 두 번 읽는 까닭: 어떤 파일이 꾸러미의 것인지는 dpkg 장부를 다 봐야 알고(tar 안의 차례는 정해져 있지 않다), 차지할 자리는 옛 백업에 적혀 있지 않다.
 * 잘리거나 고쳐진 백업도 끝까지 읽어야 안다.
 */
final class ImportReader {
    private static final String TAG = Backup.TAG;
    /** apt 의 설정과 키 하나의 한도. 남이 만든 백업이 메모리를 채우지 못하게 */
    private static final int MAX_APT = 1 << 20, MAX_APT_FILES = 500, MAX_ENTRY = 64 << 10, MAX_LISTED = 200, MAX_JSON = 8 << 20;
    /** 이보다 큰 설정 파일은 견주지 않고 모아 둔다 */
    private static final int MAX_CONF = 4 << 20;
    /** 지금 판의 데스크탑이 함께 깔던 것 가운데 스스로 다시 까는 것. 없으면 홈의 저장소와 스크립트가 바로 멎는다 */
    private static final List<String> BASICS = List.of("git", "rsync");
    /** 함께 깔려 있던 명령줄 도구. 창이 있는 것은 백업의 desktop-apps.list 에 있다 */
    private static final List<String> BUNDLED_TOOLS = List.of("ffmpeg", "flatpak", "gdb", "man-db", "smbclient", "socat");
    private static final String APPS_LIST = "/usr/local/share/pocketop/desktop-apps.list";
    private static final String STATUS = "/var/lib/dpkg/status", INFO = "/var/lib/dpkg/info/";

    /** 모아 둘지 아직 모르는 파일 */
    private static final class Candidate {
        final long size;
        final String md5;
        Candidate(long size, String md5) { this.size = size; this.md5 = md5; }
    }

    private final ImportPlan plan = new ImportPlan();
    private final byte[] buf = new byte[1 << 16];
    private final Map<String, Candidate> candidates = new HashMap<>();
    private final Set<String> owned = new HashSet<>(), installed = new HashSet<>(), apps = new HashSet<>();
    private final Map<String, String> conffiles = new HashMap<>();
    /** 꾸러미가 베껴 놓는 본의 md5 ({@link OldUbuntu#template}) */
    private final Set<String> templates = new HashSet<>();
    private final Map<String, byte[]> apt = new HashMap<>();
    /** 링크를 지나 쓰는 백업을 거르려고: 링크인 이름, 무엇인가의 윗폴더인 이름, 하드 링크의 쌍 */
    private final Set<String> links = new HashSet<>(), parents = new HashSet<>(), tops = new HashSet<>();
    /** 옮길 보통 파일. 홈에는 백만 개도 있을 수 있어 이름 대신 해시만 쥔다. 겹쳐도 알림의 수 하나가 틀릴 뿐이다 */
    private final Hashes files = new Hashes();
    private final List<String[]> hardLinks = new ArrayList<>();
    private long aptBytes;
    private Relocation.Finder oldPath;

    private ImportReader() { }

    /**
     * 끝까지 읽는다. 압축과 암호의 꼬리까지 확인하는 것은 부른 쪽이다 ({@link Backup#unzip}).
     *
     * @param tar   압축을 푼 백업
     * @param stage 앱 파일(문라이트의 키, 글꼴, 타일 그림)을 풀어 둘 앱의 폴더. null 이면 풀지 않는다
     * @param seen  진행: 항목 수, 읽은 바이트
     * @return 정한 것
     * @throws IOException 읽을 수 없거나 우리 백업이 아니다
     */
    static ImportPlan read(InputStream tar, File stage, BiConsumer<Long, Long> seen) throws IOException {
        ImportReader r = new ImportReader();
        r.all(tar, stage, seen);
        return r.decide();
    }

    private void all(InputStream tar, File stage, BiConsumer<Long, Long> seen) throws IOException {
        TarItems t = new TarItems(tar);
        Backup.SafeDirs dirs = stage == null ? null : new Backup.SafeDirs(stage);
        long count = 0, bytes = 0;
        for (TarItems.Item i; (i = t.next()) != null; ) {
            seen.accept(++count, bytes += i.size);
            if (i.name.startsWith(BackupEntries.GUEST_DIR + "/")) { guest(t, i); continue; }
            if (i.name.equals(BackupEntries.GUEST_PACKAGES)) { packages(text(t, i)); continue; }
            BackupEntries.Entry e = BackupEntries.of(i.name);
            if (e == null) continue;
            if (e.kind == BackupEntries.Kind.MANIFEST) manifest(text(t, i));
            else if (e.kind == BackupEntries.Kind.PREFS) plan.prefs = text(t, i);
            else if (e.kind == BackupEntries.Kind.APP_FILE && stage != null) {
                if (Backup.unpackAppFile(new ItemStream(t), i.isDir() ? '5' : i.type, i.size, i.mode, e.path, stage, dirs, buf)) plan.appFiles = true;
            }
        }
    }

    private void manifest(String text) throws IOException {
        try {
            JSONObject m = new JSONObject(text);
            plan.format = m.getInt("format");
            if (plan.format > Backup.VM_FORMAT) throw new ShownFailure(() -> Texts.get(R.string.backup_too_new, plan.format));
            plan.pkg = Relocation.name(m.has("package") ? m.getString("package") : null);
            if (plan.pkg != null) oldPath = new Relocation.Finder(TarItems.raw("/" + plan.pkg + "/files"));
        } catch (JSONException e) {
            throw new ShownFailure(() -> Texts.get(R.string.backup_bad_manifest), e);
        }
    }

    /** 한 줄에 "이름 판" ({@code GuestNotes.packages}). 판은 쓰지 않는다: 새 우분투에서는 지금의 것을 받는다 */
    private void packages(String text) {
        List<String> names = new ArrayList<>();
        for (String l : text.split("\n")) {
            String n = l.trim().split("\\s+")[0];
            if (n.matches("[a-z0-9][a-z0-9.+-]*(:[a-z0-9-]+)?")) names.add(n);
        }
        plan.packages = names;
    }

    private void guest(TarItems t, TarItems.Item i) throws IOException {
        plan.guest = true;
        String path = path(i.name), rel = OldUbuntu.inHome(path);
        if ("".equals(rel) && !i.isDir()) throw damaged("홈이 폴더가 아님");
        if (rel == null && wanted(path)) { ledger(t, i, path); return; }
        if (rel != null ? !OldUbuntu.homeMoves(rel) : !sorted() && !OldUbuntu.mayKeep(path)) return;
        if (i.type == '3' || i.type == '4' || i.type == '6') { plan.special++; return; }
        if (rel != null) { home(t, i, path, rel); return; }
        if (i.isDir() || !sorted() && path.startsWith("/etc/") && i.isLink()) return;   // 폴더는 따라 생기고, 지금 판의 /etc 에 있는 링크는 까는 스크립트가 만든 것이다
        byte[] conf = i.isFile() && (path.startsWith("/etc/") || path.startsWith("/root/.")) && i.size <= MAX_CONF ? t.all(i) : null;
        if (conf != null && OldUbuntu.hasLines(path) && OldUbuntu.asMade(path, new String(conf, StandardCharsets.UTF_8))) return;
        track(i, path);
        candidates.put(path, new Candidate(i.size, conf == null ? "" : md5(conf)));
    }

    /** 새 앱의 백업: 홈 밖의 것은 백업을 만든 우분투가 이미 가렸다 (vm/session/import). 다시 가를 장부도 들어 있지 않다 */
    private boolean sorted() { return plan.format >= Backup.VM_FORMAT; }

    private void home(TarItems t, TarItems.Item i, String path, String rel) throws IOException {
        String hidden = OldUbuntu.hiddenStart(rel);
        if (hidden != null && i.isFile() && i.size == hidden.length() && TarItems.text(t.all(i)).equals(hidden)) {
            plan.homeDrop.add(rel);
            return;
        }
        track(i, path);
        if (!rel.isEmpty()) tops.add(rel.split("/", 2)[0]);
        count(i.size);
        plan.wine |= rel.startsWith(".wine/");
        plan.appImages |= rel.startsWith(".local/share/pocketop/appimages/");
        if (!i.isFile() || hidden != null) return;
        if (rel.endsWith(".desktop") && i.size <= MAX_ENTRY) {
            String text = TarItems.text(t.all(i));
            if (text.contains("--no-sandbox")) note(plan.noSandbox, rel);
            return;
        }
        if (oldPath == null) return;
        oldPath.reset();
        for (int n; (n = t.read(buf, buf.length)) >= 0; ) oldPath.feed(buf, n);
        if (oldPath.found) {
            plan.oldPathCount++;
            note(plan.oldPaths, rel);
        }
    }

    private static void note(List<String> to, String rel) { if (to.size() < MAX_LISTED) to.add(TarItems.shown(rel)); }

    private void count(long size) {
        plan.items++;
        plan.bytes += (size + 4095 & ~4095L) + 512;   // 파일마다의 inode 와 이름
    }

    // ================= 장부 =================
    private static boolean wanted(String path) {
        return OldUbuntu.source(path) || path.equals(STATUS) || path.equals(APPS_LIST) || OldUbuntu.template(path)
                || path.startsWith(INFO) && path.endsWith(".list");
    }

    private void ledger(TarItems t, TarItems.Item i, String path) throws IOException {
        if (!i.isFile()) return;
        if (OldUbuntu.source(path)) {
            if (i.size > MAX_APT || (aptBytes += i.size) > 8L * MAX_APT || apt.size() >= MAX_APT_FILES) return;
            apt.put(path, t.all(i));
        } else if (OldUbuntu.template(path)) {
            if (i.size <= MAX_CONF) templates.add(md5(t.all(i)));
        } else if (path.equals(APPS_LIST)) lines(t, l -> { if (!l.startsWith("#")) apps.add(l.trim()); });
        else if (path.equals(STATUS)) status(t);
        // 모아 둘 자리 아래의 것만 쥔다: 우분투 전체의 이름은 수십만 개다
        else lines(t, l -> { if (OldUbuntu.mayKeep(l)) owned.add(l); });
    }

    private void status(TarItems t) throws IOException {
        String[] name = {null};
        boolean[] in = {false};
        lines(t, l -> {
            if (l.startsWith("Package: ")) name[0] = l.substring(9).trim();
            if (l.startsWith("Status: ") && l.endsWith(" ok installed")) installed.add(name[0]);
            if (l.startsWith(" ") && in[0]) {
                String[] w = l.trim().split(" ");
                if (w.length >= 2) conffiles.put(w[0], w[1]);
            } else in[0] = l.startsWith("Conffiles:");
        });
    }

    private void lines(TarItems t, java.util.function.Consumer<String> to) throws IOException {
        java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new ItemStream(t), StandardCharsets.ISO_8859_1));
        for (String l; (l = r.readLine()) != null; ) to.accept(l);
    }

    // ================= 밖에 쓰지 못하게 =================
    /** "linuxfs/…" → "/…". 거슬러 올라가는 이름이 하나라도 있으면 백업째 거절한다: 우리 백업에는 없다 */
    static String path(String name) throws IOException {
        String p = name.substring(BackupEntries.GUEST_DIR.length());
        while (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
        for (String part : p.substring(1).split("/", -1))
            if (part.equals("..") || part.equals(".") || part.isEmpty() && p.length() > 1) throw damaged("이름이 이상함");
        return p;
    }

    private void track(TarItems.Item i, String path) throws IOException {
        for (int s = path.lastIndexOf('/'); s > 0 && parents.add(path.substring(0, s)); s = path.lastIndexOf('/', s - 1)) { /* 윗폴더 모두 */ }
        if (i.isLink()) links.add(path);
        else if (i.isFile()) files.add(path);
        else if (i.isHardLink()) hardLinks.add(new String[] {path, i.link.startsWith(BackupEntries.GUEST_DIR + "/") ? path(i.link) : ""});
    }

    /**
     * 링크인 이름이 무엇인가의 윗폴더이기도 하면, 링크를 만든 뒤 그것을 지나 홈 밖에 쓰는 백업이다. 차례는 보지 않는다: 이어서 할 때는 뒤의 링크가 먼저 와 있다.
     * 링크에 건 하드 링크도 링크다.
     */
    private void noWayOut() throws IOException {
        for (boolean more = true; more; ) {
            more = false;
            for (String[] h : hardLinks) if (links.contains(h[1])) more |= links.add(h[0]);
        }
        for (String l : links) if (parents.contains(l)) throw damaged("링크 아래에 파일이 있음");
    }

    // ================= 정하기 =================
    private ImportPlan decide() throws IOException {
        noWayOut();
        for (Map.Entry<String, Candidate> c : candidates.entrySet()) {
            String p = c.getKey(), shipped = conffiles.get(p);
            boolean theirs = !sorted() && (owned.contains(p) || shipped != null) && (shipped == null || shipped.equals(c.getValue().md5));
            if (theirs || !sorted() && templates.contains(c.getValue().md5)) continue;
            plan.keep.add(p);
            count(c.getValue().size);
        }
        for (String[] h : hardLinks) if (!reachable(h)) plan.lostLinks++;
        for (int n = 2; tops.contains(plan.keptDir); n++) plan.keptDir = ImportPlan.KEPT_DIR + "-" + n;

        for (AptSource s : AptSource.read(apt)) {
            if (s.key == null) plan.keyless.add(s.address());
            else plan.sources.add(s);
        }
        for (String b : BASICS) if (installed.contains(b)) plan.basics.add(b);
        apps.addAll(BUNDLED_TOOLS);
        for (String a : new java.util.TreeSet<>(apps))
            if (installed.contains(a) && !plan.basics.contains(a) && (plan.packages == null || !plan.packages.contains(a))) plan.bundled.add(a);
        return plan;
    }

    /** 하드 링크의 대상도 옮기는 것인가. 홈의 것은 홈의 것에만, 모아 둔 것은 모아 둔 것에만 걸 수 있다 */
    private boolean reachable(String[] h) {
        if (!files.contains(h[1]) && !links.contains(h[1])) return false;
        return OldUbuntu.inHome(h[0]) != null ? OldUbuntu.inHome(h[1]) != null : plan.keep.contains(h[1]);
    }

    // ================= 도구 =================
    private static ShownFailure damaged(@NotShown("앱 로그") String why) {
        Log.w(TAG, "백업을 거절: " + why);
        return new ShownFailure(() -> Texts.get(R.string.backup_damaged_name));
    }

    private static String text(TarItems t, TarItems.Item i) throws IOException {
        if (!i.isFile() || i.size > MAX_JSON) throw new ShownFailure(() -> Texts.get(R.string.backup_damaged_size));
        return new String(t.all(i), StandardCharsets.UTF_8);
    }

    private static String md5(byte[] data) {
        try {
            StringBuilder b = new StringBuilder();
            for (byte x : MessageDigest.getInstance("MD5").digest(data)) b.append(String.format("%02x", x));
            return b.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);   // 안드로이드에 늘 있다
        }
    }

    /** 글의 64비트 해시 모음 (열린 주소법) */
    static final class Hashes {
        private long[] slots = new long[1 << 12];
        private int used;

        void add(String s) {
            if (used * 2 >= slots.length) {
                long[] old = slots;
                slots = new long[old.length * 2];
                for (long h : old) if (h != 0) slots[slot(h)] = h;
            }
            long h = hash(s);
            int at = slot(h);
            if (slots[at] == 0) used++;
            slots[at] = h;
        }

        boolean contains(String s) { return slots[slot(hash(s))] != 0; }

        private int slot(long h) {
            int at = (int) (h ^ h >>> 32) & slots.length - 1;
            while (slots[at] != 0 && slots[at] != h) at = at + 1 & slots.length - 1;
            return at;
        }

        /** FNV-1a. 0 은 빈 자리의 표시라 쓰지 않는다 */
        private static long hash(String s) {
            long h = 0xcbf29ce484222325L;
            for (int i = 0; i < s.length(); i++) h = (h ^ s.charAt(i)) * 0x100000001b3L;
            return h == 0 ? 1 : h;
        }
    }

    /** 지금 항목의 내용만 읽는 흐름 */
    static final class ItemStream extends InputStream {
        private final TarItems t;
        private final byte[] some = new byte[1 << 13];
        private InputStream now = new ByteArrayInputStream(new byte[0]);

        ItemStream(TarItems t) { this.t = t; }

        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            int n = now.read(b, off, len);
            if (n > 0) return n;
            if ((n = t.read(some, some.length)) < 0) return -1;
            now = new ByteArrayInputStream(some, 0, n);
            return now.read(b, off, len);
        }
    }
}
