package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.Trees;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 폰에 두는 확장의 장부 ({@code files/extensions/}, 규격 5.4, ADR-0052): 깔린 확장의 목록({@link #LIST})과 깔 때 쓴 묶음의 사본.
 * 무엇이 깔렸는지를 정하는 것은 게스트의 기록({@link Records})이고 여기는 그 사본이다. 우분투 없이 깔린 것만 여기가 원본이다 ({@link #alone}). 우분투가 바뀌어 기록이 없어지거나 어긋난 때만
 * 여기 것이 앞선다: 그때 {@link Entry#due} 를 켜 두면 {@link Extensions#again} 이 묻고 다시 깐다. 폴더째 백업에 든다 (guest/BackupEntries).
 * 출처만은 사본이 아니다: 게스트의 기록은 게스트의 프로그램이 고칠 수 있어, 폰이 깔 때 적은 것({@link #came})을 지킨다.
 * 쓰는 것은 확장 일을 잡은 스레드뿐이고, 읽기는 아무 데서나 된다. 안드로이드 화면을 쓰지 않는다 (단위 시험).
 */
public final class PhoneRecords {
    /** filesDir 에서의 자리 */
    public static final String DIR = "extensions";
    static final String LIST = "extensions.json";
    /** 내용이 깨진 목록을 치워 두는 이름 */
    static final String SPOILED = LIST + ".bad";
    /** 방금 백업에서 우분투를 가져왔다는 표시. 백업에는 담지 않는다 */
    public static final String RESTORED = "restored";
    private static final String BUNDLES = "bundles";
    /** 그 묶음을 폰이 어디서 받아 깔았는지 ({@link #came}). 묶음마다 파일 하나다 */
    private static final String ORIGINS = "origins";
    /** 우분투 없이 깔린 확장의 설정값이 게스트의 홈과 같은 꼴로 있는 자리 ({@link SettingStore}). 폴더째 백업에 들게 여기 둔다 */
    static final String HOME = "home";
    private static final int FORMAT = 1;
    /** 백업은 남이 만든 것일 수 있다: 폴더 이름이나 엔진의 인자가 되는 값은 꼴을 본다 */
    private static final Pattern ID = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*(\\.[a-z0-9]+(-[a-z0-9]+)*)?"), VERSION = Pattern.compile("\\d+\\.\\d+\\.\\d+"),
            DIGEST = Pattern.compile("[0-9a-f]{64}");

    /**
     * 깔린(깔려 있던) 확장 하나.
     *
     * @param origin {@link Origin#text}. 게스트의 기록은 공식이라는데 폰이 확인하지 못했으면 빈 글 ({@link #origin})
     * @param digest 깔 때 허용받은 묶음의 해시. 모르면 빈 글
     * @param auto   의존으로 따라왔다
     * @param ubuntu 있어야 하는 우분투 단계
     * @param due    우분투가 바뀌어 다시 깔지 물어야 한다
     * @param broken 다시 깔지 않았거나 못 깔았다 (규격 5.5 의 '고장')
     */
    record Entry(String id, String version, String origin, String digest, boolean auto, String ubuntu, boolean due, boolean broken) {
        Entry marked(boolean due, boolean broken) { return new Entry(id, version, origin, digest, auto, ubuntu, due, broken); }
    }

    private final File dir;

    PhoneRecords(File dir) { this.dir = dir; }

    // ================= 목록 =================
    /** id → 확장. 보기만 하는 쪽의 것이라 없거나 읽지 못하면 비어 있다. 고쳐 쓰는 쪽은 {@link #load} */
    Map<String, Entry> read() {
        try {
            return load();
        } catch (IOException e) {
            Log.w(Extensions.TAG, "폰의 확장 장부를 읽지 못함", e);
            return new TreeMap<>();
        }
    }

    /** 내용이 깨져 다시 읽어도 같다 */
    private static final class Spoiled extends IOException {
        Spoiled(JSONException e) { super(e); }
    }

    /** 고쳐 쓰려고 읽는다. 없으면 비어 있고, 읽지 못하면 던진다: 못 읽은 것을 빈 것으로 알고 그 위에 쓰면 장부와 묶음을 잃는다 */
    private Map<String, Entry> load() throws IOException {
        Map<String, Entry> out = new TreeMap<>();
        byte[] text;
        try { text = Files.readAllBytes(new File(dir, LIST).toPath()); } catch (NoSuchFileException e) { return out; }
        try {
            JSONObject all = new JSONObject(new String(text, StandardCharsets.UTF_8));
            if (all.getInt("format") > FORMAT) throw new ShownFailure(Texts.get(R.string.ext_fit_update));   // 더 새 앱이 썼다
            JSONArray a = all.getJSONArray("extensions");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Entry e = new Entry(o.getString("id"), o.getString("version"), o.getString("origin"), o.optString("digest"), o.optBoolean("auto"),
                        o.optString("ubuntu", "base"), o.optBoolean("due"), o.optBoolean("broken"));
                if (ID.matcher(e.id).matches() && VERSION.matcher(e.version).matches() && (e.digest.isEmpty() || DIGEST.matcher(e.digest).matches())) out.put(e.id, e);
                else Log.w(Extensions.TAG, "장부의 꼴이 아닌 확장을 건너뜀");
            }
        } catch (JSONException e) { throw new Spoiled(e); }
        return out;
    }

    private void write(Map<String, Entry> all) throws IOException {
        if (all.isEmpty() && !new File(dir, LIST).exists()) return;
        try {
            JSONArray a = new JSONArray();
            for (Entry e : all.values())
                a.put(new JSONObject().put("id", e.id).put("version", e.version).put("origin", e.origin).put("digest", e.digest).put("auto", e.auto)
                        .put("ubuntu", e.ubuntu).put("due", e.due).put("broken", e.broken));
            replace(new File(dir, LIST), new JSONObject().put("format", FORMAT).put("extensions", a).toString(1));
        } catch (JSONException e) { throw new IOException(e); }
    }

    /** 다 쓴 뒤에 한 번에 갈아 끼운다 */
    private static void replace(File to, String text) throws IOException {
        Path tmp = new File(to.getPath() + ".new").toPath();
        Files.createDirectories(to.getParentFile().toPath());
        Files.write(tmp, text.getBytes(StandardCharsets.UTF_8));
        Files.move(tmp, to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * 게스트의 기록에 맞춘다. 출처는 따라 쓰지 않는다 ({@link #origin}). 장부를 읽거나 쓰지 못하면 던지고 아무것도 치우지 않는다.
     * 내용이 깨진 장부는 {@link #SPOILED} 로 치워 두고 게스트의 기록에서 다시 만든다: 그대로 두면 확장 일을 영영 못 한다.
     *
     * @param fresh  우분투가 새로 깔렸다: 설치 폴더가 없는 것과 기록째 없어진 것이 모두 다시 깔 것이다. 아니면 기록에 없는 것은 지워진 것이다
     * @param placed 설치 폴더가 제자리에 있는가
     * @param listed 폰이 가진 서명된 공식 목록의 그 판, 그 묶음인가
     */
    void follow(Map<String, Records.Entry> records, boolean fresh, Predicate<Records.Entry> placed, Predicate<Records.Entry> listed) throws IOException {
        Map<String, Entry> was = loadOrSetAside(), now = new TreeMap<>();
        boolean restored = restored();
        was.forEach((id, e) -> {
            if (!records.containsKey(id) && (fresh || restored || e.due || e.broken)) now.put(id, e.marked(e.due || fresh || restored, e.broken));
        });
        records.forEach((id, r) -> {
            Entry old = was.get(id);
            if (!r.installed()) {   // 더 새 엔진이 하다 만 것: 아는 만큼만 둔다
                if (old != null) now.put(id, old);
                return;
            }
            String digest = r.digest() == null ? "" : r.digest();
            boolean same = old != null && old.version.equals(r.version()) && old.digest.equals(digest);
            now.put(id, new Entry(id, r.version(), origin(old, r, digest, listed), digest, r.auto(), r.ubuntu(), restored || fresh && !placed.test(r) || same && old.due, same && old.broken));
        });
        if (!now.equals(was)) write(now);
        Files.deleteIfExists(new File(dir, RESTORED).toPath());
        // 하다 만 것의 묶음도 둔다: 엔진의 recover 가 앞으로 끝내면 어디서 온 것인지 알아야 한다
        Set<String> used = Stream.concat(now.values().stream().map(Entry::digest), records.values().stream().map(Records.Entry::digest)).collect(Collectors.toSet());
        try { prune(used); } catch (IOException e) { Log.w(Extensions.TAG, "쓰지 않는 묶음을 치우지 못함", e); }   // 장부는 맞았다
    }

    /**
     * 장부에 적을 출처. 게스트의 기록이 공식이라고 하는 말은 믿지 않는다: 파일로 깐 확장이 제 기록을 고쳐 두고 다음 확장 일을 기다릴 수 있다.
     * 폰이 아는 것({@link #known})이 먼저다. 폰이 모르는 확장은 서명된 목록에 있는 그 묶음일 때만 공식이다. 아니면 비워 두고, 목록을 받은 뒤({@link Extensions#listReceived})와 다음 확장 일 때 다시 본다. 공식이 아니라는 말은 얻는 것이 없어 그대로 적는다
     */
    private String origin(Entry old, Records.Entry r, String digest, Predicate<Records.Entry> listed) {
        String known = known(old, r.id(), digest);
        if (known != null) return known;
        return !r.origin().equals(Origin.OFFICIAL_TEXT) || listed.test(r) ? r.origin() : "";
    }

    /**
     * 폰이 아는 그 묶음의 출처: 깔며 적은 것({@link #came}), 없으면(그것을 적지 않던 앱에서 깔았다) 같은 묶음일 때 장부의 값. 게스트의 기록은 보지 않는다.
     *
     * @param kept 장부의 그 확장. 없으면 null
     * @param digest 모르면 빈 글이나 null
     * @return 모르면 null
     */
    String known(Entry kept, String id, String digest) {
        if (digest == null) digest = "";   // 장부가 적는 꼴
        String came = cameFrom(id, digest);
        if (came != null) return came;
        return kept != null && kept.digest.equals(digest) && !kept.origin.isEmpty() ? kept.origin : null;
    }

    private Map<String, Entry> loadOrSetAside() throws IOException {
        try {
            return load();
        } catch (Spoiled e) {
            Log.w(Extensions.TAG, "폰의 확장 장부가 깨져 " + SPOILED + " 로 치워 두고 다시 만듦", e);
            Files.move(new File(dir, LIST).toPath(), new File(dir, SPOILED).toPath(), StandardCopyOption.REPLACE_EXISTING);
            return new TreeMap<>();
        }
    }

    /** 다시 깔지를 정했다: 다시 깔았거나(broken 거짓) 고장으로 둔다 */
    void settled(Collection<String> ids, boolean broken) throws IOException {
        Map<String, Entry> all = load();
        for (String id : ids) all.computeIfPresent(id, (k, e) -> e.marked(false, broken));
        write(all);
    }

    void drop(Collection<String> ids) throws IOException {
        Map<String, Entry> all = load();
        if (all.keySet().removeAll(Set.copyOf(ids))) write(all);
    }

    // ================= 우분투 없이 깔린 것 =================
    /**
     * 깔린 확장 모두: 게스트의 기록에, 게스트에는 없고 여기의 묶음만으로 쓰는 것을 더한다 (규격 3.2 의 none, ADR-0051).
     * 우분투가 생긴 뒤에도 그리로 옮길 때까지는 여기 것을 쓴다: 입은 테마가 그동안 사라지지 않는다
     */
    Map<String, Records.Entry> with(Map<String, Records.Entry> guest) {
        Map<String, Records.Entry> out = alone(guest);
        out.putAll(guest);
        return out;
    }

    /** 게스트에는 없고 여기의 묶음만으로 쓰는 것 */
    Map<String, Records.Entry> alone(Map<String, Records.Entry> guest) {
        Map<String, Records.Entry> out = new TreeMap<>();
        for (Entry e : read().values()) {
            if (guest.containsKey(e.id) || !e.ubuntu.equals("none") || e.digest.isEmpty() || !bundle(e.digest).isDirectory()) continue;
            try { out.put(e.id, Records.phone(e, bundle(e.digest))); } catch (IOException x) { Log.w(Extensions.TAG, e.id + " 의 묶음을 읽지 못함", x); }
        }
        return out;
    }

    /** 우분투 없이 깔았다. 묶음은 {@link #keep} 으로 먼저 넣는다. 내용이 깨진 장부는 {@link #follow} 처럼 치워 둔다 */
    void place(Collection<Entry> added) throws IOException {
        Map<String, Entry> all = loadOrSetAside();
        for (Entry e : added) all.put(e.id, e);
        write(all);
    }

    /** 장부에 없는 묶음을 치운다 */
    void tidy() throws IOException { prune(load().values().stream().map(Entry::digest).collect(Collectors.toSet())); }

    // ================= 백업에서 가져온 뒤 =================
    boolean restored() { return new File(dir, RESTORED).exists(); }

    /**
     * 풀어 둔 백업의 장부에 표시를 남긴다: 우분투와 함께 제자리에 들어가면 ({@code guest/ImportSwap}) 다음에 뜬 앱이 다시 깔지 묻는다.
     * 장부가 들지 않은 백업이면 빈 장부로 둔다: 가져온 우분투의 기록에서 다시 만든다.
     *
     * @param dir 풀어 둔 백업의 {@link #DIR}
     */
    public static void markRestored(File dir) throws IOException {
        if (!new File(dir, LIST).isFile()) Trees.removeTree(dir);
        Files.createDirectories(dir.toPath());
        Files.write(new File(dir, RESTORED).toPath(), new byte[0]);
    }

    // ================= 깔 때 허락받은 것 =================
    /**
     * 깔려 있고, 게스트의 기록과 폰의 장부가 같은 출처와 같은 묶음을 말한다. 한쪽만 고친 것을 거른다.
     * 공식 확장만 받는 것(MCP, 모니터 검색창)은 이것과 {@link #allowed} 를 함께 본다 (ADR-0048)
     */
    static boolean agree(Records.Entry now, Entry kept) {
        return now != null && kept != null && now.installed() && now.origin().equals(kept.origin) && now.digest() != null && now.digest().equals(kept.digest);
    }

    /** 깔 때 허락받은 manifest: 남겨 둔 묶음의 것이고, 해시가 장부와 다르면 던진다. 설치 폴더의 것은 깔린 뒤에 고칠 수 있다. 묶음 전체의 해시를 낸다 */
    Manifest allowed(Entry kept, ManifestReader reader) throws IOException {
        Manifest m = reader.full(StrictJson.parse(Offer.kept(Bundle.kept(bundle(kept.digest)), kept).bundle().manifest()));
        if (!m.id().equals(kept.id)) throw new IOException("남겨 둔 묶음이 다른 확장의 것: " + m.id());
        return m;
    }

    // ================= 묶음의 사본 =================
    /** 깔 때 쓴 묶음의 사본. 있는지, 그 묶음 그대로인지는 쓰는 쪽이 해시로 본다 */
    File bundle(String digest) { return new File(dir, BUNDLES + "/" + digest); }

    private File came(String digest) { return new File(dir, ORIGINS + "/" + digest); }

    /**
     * 폰이 이 묶음을 이 출처에서 받아 깐다. 엔진을 부르기 전에 적는다: 엔진이 하는 동안 앱이 죽고 다음에 뜬 앱이 일을 끝내도 출처를 안다.
     * 묶음마다 파일을 따로 두어 장부가 깨져도 남는다
     */
    void came(String id, String digest, Origin from) throws IOException { replace(came(digest), id + "\n" + from.text()); }

    /** {@link #came} 이 적은 출처. 없으면 null. 게스트의 기록이 남의 해시를 댈 수 있어 id 도 본다 */
    private String cameFrom(String id, String digest) {
        if (!DIGEST.matcher(digest).matches()) return null;
        try {
            String[] lines = new String(Files.readAllBytes(came(digest).toPath()), StandardCharsets.UTF_8).split("\n", 2);
            return lines.length == 2 && lines[0].equals(id) ? lines[1] : null;
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException e) {
            Log.w(Extensions.TAG, id + " 의 묶음이 어디서 왔는지 읽지 못함", e);
            return null;
        }
    }

    /** 그 묶음의 자산을 두는 자리 (규격 3.10). 우분투 없이 깐 것만 있다 */
    File assets(String digest) { return new File(bundle(digest), ManifestRules.ASSETS); }

    /** 우분투에 놓였다: 거기 있는 큰 파일을 폰에 한 벌 더 두지 않는다 */
    void dropAssets(String digest) {
        try { Trees.removeTree(assets(digest)); } catch (IOException e) { Log.w(Extensions.TAG, "폰에 둔 자산을 지우지 못함", e); }
    }

    /** 사본에 자산을 함께 넣는 일 */
    interface Adding { void into(File assets) throws IOException; }

    /** 묶음을 남겨 둔다. 같은 판을 그대로 다시 깔 수 있게. 자산은 들지 않는다: 폰에도 백업에도 큰 파일이 두 벌이 된다 */
    void keep(String digest, File from) throws IOException { keep(digest, from, null); }

    /** @param assets 자산까지 여기서 쓰는 것이면 그것을 넣는 일. 다 넣은 뒤에 한 번에 제자리로 간다. 없으면 null */
    void keep(String digest, File from, Adding assets) throws IOException {
        File to = bundle(digest), tmp = new File(dir, BUNDLES + "/.new");
        if (to.equals(from)) return;   // 이 사본으로 다시 까는 중이다
        Trees.removeTree(tmp);
        Files.createDirectories(tmp.toPath());
        List<Path> all;
        try (Stream<Path> s = Files.walk(from.toPath())) { all = s.collect(Collectors.toList()); }
        for (Path p : all) {
            Path t = tmp.toPath().resolve(from.toPath().relativize(p).toString());
            if (Files.isDirectory(p)) Files.createDirectories(t);
            else Files.copy(p, t, StandardCopyOption.COPY_ATTRIBUTES);   // 실행 권한까지 묶음 해시에 든다
        }
        if (assets != null) assets.into(new File(tmp, ManifestRules.ASSETS));
        Trees.removeTree(to);
        Files.move(tmp.toPath(), to.toPath());
    }

    /** 쓰지 않는 묶음과 그 출처를 치운다 */
    private void prune(Set<String> used) throws IOException {
        for (String of : List.of(BUNDLES, ORIGINS)) {
            File[] kept = new File(dir, of).listFiles();
            if (kept != null) for (File f : kept) if (!used.contains(f.getName())) Trees.removeTree(f);
        }
    }
}
