package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 엔진의 기록(ext_engine.py 의 ENG)에서 앱이 보는 것: 무엇이 깔렸고, 무엇에 기대고, 무엇을 띄워야 하나. 쓰는 것은 엔진뿐이다.
 * 파일을 바로 읽는다: 엔진을 부르면 1초쯤 걸리고, 다른 일이 도는 동안은 답하지 않는다. 안드로이드 화면을 쓰지 않는다 (단위 시험).
 */
final class Records {
    /** 게스트 홈에서의 자리 */
    private static final String ENGINE = ".local/state/pocketop/engine";
    private static final String FILE = "file://";
    /** 하다 만 일의 state. 엔진이 모르는 것은 세지 않는다: 엔진도 건드리지 않아 부를 때마다 그대로다 */
    private static final Set<String> HALF = Set.of("installing", "updating", "switching", "removing");

    /** 저절로 도는 프로그램 하나 (규격 3.9). 명령은 엔진이 기록에서 읽어 돌린다 */
    record Program(Kind kind, String id, boolean desktop, Restart restart) {
        /** 이름은 엔진의 {@code run} 에 주는 것과 같다 */
        enum Kind {
            SERVICE, STARTUP;
            final String word = name().toLowerCase(java.util.Locale.ROOT);
        }

        enum Restart {
            ON_FAILURE, ALWAYS, NEVER;
            static Restart of(String word) { return word.equals("always") ? ALWAYS : word.equals("never") ? NEVER : ON_FAILURE; }
        }
    }

    /**
     * 깔린 확장 하나.
     *
     * @param origin {@link Origin#text}
     * @param digest 깔 때 허용받은 묶음의 해시 ({@link Bundle#digest}). 모르면 null
     * @param dir    설치 폴더 (게스트 경로, {@link #onPhone} 이면 폰의 경로)
     * @param ubuntu 있어야 하는 우분투 단계: none·base·desktop
     * @param auto   의존으로 따라왔다
     */
    record Entry(String id, String version, String state, String origin, String digest, String dir, String ubuntu, boolean auto, List<Depend> depends, List<String> conflicts, List<Program> programs) {
        boolean installed() { return state.equals("installed") || onPhone(); }
        boolean removing() { return state.equals("removing"); }
        /** 우분투 없이 폰의 묶음에서 쓴다 ({@link PhoneRecords#alone}). 엔진은 모르는 state 다. 게스트의 명령은 돌지 않는다 */
        boolean onPhone() { return state.equals(PHONE); }
        /** 출처만 다른 같은 것 */
        Entry from(String origin) { return new Entry(id, version, state, origin, digest, dir, ubuntu, auto, depends, conflicts, programs); }
        /** 묶음의 파일이 있는 폴더 (폰의 경로) */
        File folder(File guestRoot) { return onPhone() ? new File(dir) : new File(guestRoot, dir); }
    }

    private static final String PHONE = "phone";

    private Records() { }

    /** 우분투 없이 폰에 둔 확장을 같은 꼴로. 엔진이 적어 주는 것은 묶음의 manifest 에서 읽는다 */
    static Entry phone(PhoneRecords.Entry e, File bundle) throws IOException {
        try {
            JSONObject m = new JSONObject(new String(Files.readAllBytes(new File(bundle, Bundle.MANIFEST).toPath()), StandardCharsets.UTF_8));
            return new Entry(e.id(), e.version(), PHONE, e.origin(), e.digest(), bundle.getPath(), e.ubuntu(), e.auto(), depends(m), conflicts(m), List.of());
        } catch (JSONException x) { throw new IOException(x); }
    }

    /** 기록이 있는 폴더 */
    static File folder(File guestHome) { return new File(guestHome, ENGINE + "/records"); }

    /** 엔진이 일한 적이 있는 우분투인가 (ext_engine.py 의 SETTLED). 홈 밖이라 우분투를 새로 깔면 없다 */
    static boolean settled(File guestRoot) { return new File(guestRoot, "var/lib/pocketop/ext-engine").exists(); }

    /** id → 기록. 하다 만 것도 든다. 읽지 못한 기록은 뺀다 */
    static Map<String, Entry> read(File guestHome) {
        Map<String, Entry> out = new TreeMap<>();
        File[] files = folder(guestHome).listFiles((d, name) -> name.endsWith(".json"));
        if (files != null) for (File f : files) {
            try {
                Entry e = entry(new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)));
                out.put(e.id, e);
            } catch (IOException | JSONException e) {
                Log.w(Extensions.TAG, "확장의 기록을 읽지 못함: " + f.getName(), e);
            }
        }
        return out;
    }

    /** 하다 만 설치·업데이트·제거가 있다: 엔진의 recover 가 되돌리거나 끝낼 것이다 */
    static boolean unfinished(File guestHome) {
        // 여럿을 다루는 일의 장부. 기록은 모두 온전한데 이것만 남은 때가 있다 (제거를 시작하기 바로 전, 설치를 다 마친 바로 뒤)
        for (String ledger : List.of("commit.json", "removal.json")) if (new File(guestHome, ENGINE + "/" + ledger).exists()) return true;
        return read(guestHome).values().stream().anyMatch(e -> HALF.contains(e.state));
    }

    /** 테마나 확장의 배경화면이 데스크탑이 처음 뜨기를 기다린다 */
    static boolean wallpaperWaits(File guestHome) {
        JSONObject worn = engine(guestHome, "theme.json").optJSONObject("wallpaper"), hung = engine(guestHome, "wallpapers.json");
        boolean waits = worn != null && worn.optBoolean("waiting");
        for (Iterator<String> ext = hung.keys(); ext.hasNext(); ) {
            JSONObject w = hung.optJSONObject(ext.next());
            waits |= w != null && w.optBoolean("waiting");
        }
        return waits;
    }

    /** 그 확장이 모니터 바탕화면에 건 그림의 게스트 경로 (규격 3.8 의 desktop). 건 것이 없으면 빈 글 */
    static String wallpaper(File guestHome, String ext) {
        JSONObject w = engine(guestHome, "wallpapers.json").optJSONObject(ext);
        String value = w == null ? "" : w.optString("value");
        return value.startsWith(FILE) ? value.substring(FILE.length()) : "";
    }

    /** 엔진의 장부 파일 하나. 없거나 읽지 못하면 빈 객체 */
    private static JSONObject engine(File guestHome, String name) {
        File f = new File(guestHome, ENGINE + "/" + name);
        try {
            if (f.exists()) return new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            Log.w(Extensions.TAG, "엔진의 장부를 읽지 못함: " + name, e);
        }
        return new JSONObject();
    }

    private static Entry entry(JSONObject r) throws JSONException {
        List<Program> programs = new ArrayList<>();
        for (JSONObject s : objects(r, "startup")) programs.add(program(Program.Kind.STARTUP, s));   // 한 번 도는 것을 먼저 띄운다. 차례뿐이고, 서비스는 그것이 끝나기를 기다리지 않는다 (규격 3.9)
        for (JSONObject s : objects(r, "services")) programs.add(program(Program.Kind.SERVICE, s));
        return new Entry(r.getString("id"), r.getString("version"), r.getString("state"), r.isNull("origin") ? Origin.FILE.text() : r.getString("origin"),
                r.isNull("digest") ? null : r.getString("digest"), r.getString("dir"), r.optString("ubuntu", "base"), r.optBoolean("auto"), depends(r), conflicts(r), List.copyOf(programs));
    }

    private static List<Depend> depends(JSONObject r) throws JSONException {
        List<Depend> out = new ArrayList<>();
        for (JSONObject d : objects(r, "depends")) out.add(new Depend(d.getString("id"), d.getString("version"), d.optBoolean("optional")));
        return List.copyOf(out);
    }

    private static List<String> conflicts(JSONObject r) throws JSONException {
        List<String> out = new ArrayList<>();
        JSONArray c = r.optJSONArray("conflicts");
        for (int i = 0; c != null && i < c.length(); i++) out.add(c.getString(i));
        return List.copyOf(out);
    }

    private static Program program(Program.Kind kind, JSONObject s) throws JSONException {
        return new Program(kind, s.getString("id"), s.getString("when").equals("desktop"), Program.Restart.of(s.optString("restart")));
    }

    private static List<JSONObject> objects(JSONObject r, String key) throws JSONException {
        List<JSONObject> out = new ArrayList<>();
        JSONArray a = r.optJSONArray(key);
        for (int i = 0; a != null && i < a.length(); i++) out.add(a.getJSONObject(i));
        return out;
    }
}
