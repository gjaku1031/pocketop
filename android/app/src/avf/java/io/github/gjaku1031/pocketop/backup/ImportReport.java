package io.github.gjaku1031.pocketop.backup;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 옮긴 결과: 옮긴 것, 옮기지 않은 것, 할 일. 화면과 홈의 파일과 명령의 답이 같은 것을 읽는다. 앱이 다시 뜬 뒤에도 보이고 꾸러미를 그때 까므로
 * JSON 으로 남기고, 글은 읽는 쪽의 언어로 그때 만든다.
 */
public final class ImportReport {
    /** 제목 하나와 그 아래 줄들 */
    public record Section(String title, List<String> lines) { }

    /** 화면에 이름을 늘어놓는 수. 다 적은 것은 홈의 파일에 있다 */
    private static final int SHOWN = 12;
    /** 모아 둔 폴더 안의 글 파일 */
    static final String FILE = "README.txt";

    private final JSONObject o;

    ImportReport(JSONObject o) { this.o = o; }

    /**
     * 다 옮긴 뒤의 결과.
     *
     * @param kept 쓰던 홈을 둔 폴더. 없으면 null
     * @param left 옮기지 못한 앱 설정의 이름
     */
    static ImportReport of(ImportPlan p, String kept, List<String> left) { return of(p, kept, left, true); }

    /** @param app 앱의 설정과 파일까지 넣었나. 홈을 바꾼 바로 뒤에는 거짓으로 먼저 적어 둔다 */
    static ImportReport of(ImportPlan p, String kept, List<String> left, boolean app) {
        JSONObject o = new JSONObject();
        try {
            o.put("ubuntu", p.guest).put("prefs", app && p.prefs != null).put("appLeft", !app && (p.prefs != null || p.appFiles)).put("items", p.items).put("bytes", p.bytes).putOpt("kept", kept).put("folder", p.keptDir);
            o.put("outside", array(new TreeSet<>(p.keep)));
            o.put("listed", p.packages != null).put("format", p.format);
            // 기본 도구는 사람이 깐 것의 목록에 없다: 함께 깔 것에 넣는다
            Set<String> names = new TreeSet<>(p.packages == null ? List.of() : p.packages);
            names.addAll(p.basics);
            o.put("packages", array(names)).put("bundled", array(p.bundled)).put("keyless", array(p.keyless));
            JSONArray sources = new JSONArray();
            for (AptSource s : p.sources)
                sources.put(new JSONObject().put("name", s.name).put("address", s.address()).put("uris", array(s.uris)).put("suites", array(s.suites))
                        .put("components", array(s.components)).put("architectures", array(s.architectures)).put("armored", s.armored())
                        .put("key", Base64.getEncoder().encodeToString(s.key)));
            o.put("sources", sources);
            o.put("noSandbox", array(p.noSandbox)).put("oldPaths", array(p.oldPaths)).put("oldPathCount", p.oldPathCount);
            o.put("wine", p.wine).put("appImages", p.appImages).put("lostLinks", p.lostLinks).put("special", p.special).put("left", array(left));
        } catch (JSONException e) {
            throw new IllegalStateException(e);   // null 열쇠와 셀 수 없는 수뿐이다
        }
        return new ImportReport(o);
    }

    private static JSONArray array(Collection<String> all) { return new JSONArray(all); }

    private List<String> list(String key) {
        List<String> out = new ArrayList<>();
        JSONArray a = o.optJSONArray(key);
        for (int i = 0; a != null && i < a.length(); i++) out.add(a.optString(i));
        return out;
    }

    /** 앱에 남길 글 */
    String json() { return o.toString(); }

    /** 우분투에 모아 둔 폴더 (홈 기준) */
    String folder() { return o.optString("folder"); }

    /** 우분투가 든 백업이었나 */
    boolean ubuntu() { return o.optBoolean("ubuntu"); }

    /**
     * 깔 것이 남았는지.
     *
     * @return 남았으면 참
     */
    public boolean waiting() { return !o.optBoolean("packagesDone") && !list("packages").isEmpty(); }

    /**
     * 새 우분투에서 다시 받아 깔 꾸러미.
     *
     * @return 이름들
     */
    public List<String> packages() { return list("packages"); }

    /**
     * 백업의 우분투에 더해져 있던 apt 저장소의 주소. 넣으면 그 저장소의 꾸러미가 관리자 권한으로 깔린다.
     *
     * @return 주소들. 키가 없어 옮길 수 없는 것은 들지 않는다
     */
    public List<String> addresses() {
        List<String> out = new ArrayList<>();
        JSONArray a = o.optJSONArray("sources");
        for (int i = 0; a != null && i < a.length(); i++) out.add(a.optJSONObject(i).optString("address"));
        return out;
    }

    /** @param skip 빼기로 한 저장소의 주소 */
    JSONObject want(Collection<String> skip) {
        try {
            JSONArray a = o.optJSONArray("sources"), kept = new JSONArray();
            for (int i = 0; a != null && i < a.length(); i++) if (!skip.contains(a.getJSONObject(i).getString("address"))) kept.put(a.getJSONObject(i));
            return new JSONObject().put("packages", o.optJSONArray("packages")).put("sources", kept);
        } catch (JSONException e) {
            throw new IllegalStateException(e);   // 우리가 적은 것이다
        }
    }

    /** 꾸러미를 깐 뒤의 결과를 얹는다. 빼거나 안 된 저장소가 있으면 다시 할 수 있게 둔다 */
    ImportReport installed(JSONObject result, Collection<String> skipped) {
        try {
            JSONObject n = new JSONObject(o.toString());
            for (String k : List.of("installed", "missing", "conflict", "badSources")) n.put(k, result.optJSONArray(k) == null ? new JSONArray() : result.optJSONArray(k));
            n.put("skipped", array(skipped)).put("packagesDone", skipped.isEmpty() && n.getJSONArray("badSources").length() == 0);
            return new ImportReport(n);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    // ================= 글 =================
    /**
     * 화면에 보일 글.
     *
     * @return 옮긴 것, 옮기지 않은 것, 할 일. 줄이 없는 것은 들지 않는다
     */
    public List<Section> sections() { return sections(SHOWN); }

    private List<Section> sections(int shown) {
        List<String> moved = new ArrayList<>(), not = new ArrayList<>(), todo = new ArrayList<>();
        List<String> outside = list("outside"), packages = list("packages"), missing = list("missing"), keyless = list("keyless"), left = list("left");
        String folder = "~/" + folder();
        if (ubuntu()) {
            moved.add(Texts.get(R.string.import_r_home, o.optLong("items"), Backup.mb(o.optLong("bytes"))));
            if (o.has("kept")) moved.add(Texts.get(R.string.import_r_kept, "~/" + o.optString("kept")));
            if (!outside.isEmpty()) moved.add(Texts.get(R.string.import_r_outside, outside.size(), folder, names(outside, shown)));
        }
        if (o.optBoolean("prefs")) moved.add(Texts.get(R.string.import_r_prefs));
        if (!list("installed").isEmpty()) moved.add(Texts.get(R.string.import_r_installed, list("installed").size()));

        if (ubuntu()) not.add(Texts.get(o.optInt("format") >= Backup.VM_FORMAT ? R.string.import_r_system_again : R.string.import_r_system));
        if (o.optBoolean("appLeft")) not.add(Texts.get(R.string.import_r_app_left));
        if (!left.isEmpty()) not.add(Texts.get(R.string.import_left_settings, names(left, shown)));
        if (!keyless.isEmpty()) not.add(Texts.get(R.string.import_r_keyless, names(keyless, shown)));
        if (!missing.isEmpty()) not.add(Texts.get(R.string.import_r_missing, names(missing, shown)));
        if (!list("conflict").isEmpty()) not.add(Texts.get(R.string.import_r_conflict, names(list("conflict"), shown)));
        if (!list("badSources").isEmpty()) not.add(Texts.get(R.string.import_r_bad_sources, names(list("badSources"), shown)));
        if (o.optInt("lostLinks") > 0) not.add(Texts.get(R.string.import_r_links, o.optInt("lostLinks")));

        if (waiting()) todo.add(Texts.get(R.string.import_r_install, packages.size(), names(packages, shown)));
        if (ubuntu() && !o.optBoolean("listed")) todo.add(Texts.get(R.string.import_r_no_list));
        if (!list("bundled").isEmpty()) todo.add(Texts.get(R.string.import_r_bundled, "sudo apt install " + String.join(" ", list("bundled"))));
        if (o.optBoolean("wine") || o.optBoolean("appImages")) todo.add(Texts.get(R.string.import_r_wine));
        if (!list("noSandbox").isEmpty()) todo.add(Texts.get(R.string.import_r_no_sandbox, names(home(list("noSandbox")), shown)));
        if (o.optInt("oldPathCount") > 0) todo.add(Texts.get(R.string.import_r_old_paths, o.optInt("oldPathCount"), names(home(list("oldPaths")), shown)));
        todo.add(Texts.get(R.string.import_r_phone));

        List<Section> out = new ArrayList<>();
        if (!moved.isEmpty()) out.add(new Section(Texts.get(R.string.import_r_moved), moved));
        if (!not.isEmpty()) out.add(new Section(Texts.get(R.string.import_r_not), not));
        out.add(new Section(Texts.get(R.string.import_r_todo), todo));
        return out;
    }

    private static List<String> home(List<String> rel) {
        List<String> out = new ArrayList<>();
        for (String r : rel) out.add("~/" + r);
        return out;
    }

    private static String names(List<String> all, int shown) {
        String some = String.join(", ", all.subList(0, Math.min(shown, all.size())));
        return all.size() <= shown ? some : Texts.get(R.string.import_r_more, some, all.size() - shown);
    }

    /**
     * 한 덩이의 글.
     *
     * @param all 이름을 줄이지 않고 다 적을지 (홈의 파일)
     * @return 여러 줄
     */
    public String text(boolean all) {
        StringBuilder b = new StringBuilder();
        for (Section s : sections(all ? Integer.MAX_VALUE : SHOWN)) {
            b.append(b.length() == 0 ? "" : "\n").append(s.title()).append('\n');
            for (String l : s.lines()) b.append("- ").append(l).append('\n');
        }
        return b.toString();
    }
}
