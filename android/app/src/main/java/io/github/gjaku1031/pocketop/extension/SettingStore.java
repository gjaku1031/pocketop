package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.guest.Trees;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 확장의 설정값 (규격 3.8): 게스트의 {@code ~/.config/pocketop/ext/<id>/settings.json} 하나가 원본이다. 앱이 쓰고 확장은 읽는다.
 * 따로 앱에 두지 않는 까닭: 설정 폴더는 '같이 지우기' 로 지우고, 백업과 우분투 다시 설치에 홈과 함께 남는다 (규격 4.1). 두 벌이면 어긋난다.
 * 확장이 고쳐 쓸 수 있으므로 읽을 때마다 항목의 규칙으로 다시 보고, 맞지 않으면 기본값이다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
final class SettingStore {
    /** 확장의 설정 폴더들이 있는 자리, 홈 기준 (규격 4.1) */
    static final String CONFIGS = ".config/pocketop/ext";
    private static final String FILE = "settings.json";
    /** 항목 32개에 글 256자씩이면 넉넉한 크기. 넘으면 확장이 고친 것이다 */
    private static final long MAX = 256 * 1024;

    /** 폰 쪽 자리 */
    final File home;

    /** @param home 게스트 홈의 폰 쪽 자리. 우분투 없이 깔린 확장의 것이면 {@link PhoneRecords#HOME} */
    SettingStore(File home) { this.home = home; }

    /** 확장의 설정 폴더 (폰 쪽 자리) */
    File folder(String ext) { return new File(home, CONFIGS + "/" + ext); }

    /** 설정 폴더가 있는 확장 */
    List<String> all() {
        String[] names = new File(home, CONFIGS).list();
        return names == null ? List.of() : List.of(names);
    }

    void remove(String ext) {
        try { Trees.removeTree(folder(ext)); } catch (IOException e) { Log.w(Extensions.TAG, ext + " 의 설정을 지우지 못함", e); }
    }

    /** 그 값이 가리키는 그림 (폰 쪽 자리) */
    File picture(ExtensionSetting s, String value) { return new File(folder(s.ext()), s.pictures() + "/" + ExtensionSetting.name(value)); }

    /** 항목 id → 값. 값이 있는 항목은 모두 든다 */
    synchronized Map<String, Object> read(String ext, List<ExtensionSetting> items) { return checked(stored(ext), items); }

    private JSONObject stored(String ext) {
        File f = new File(folder(ext), FILE);
        try {
            if (f.isFile() && f.length() <= MAX) return new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            Log.w(Extensions.TAG, ext + " 의 설정값을 읽지 못해 기본값을 씀", e);
        }
        return new JSONObject();
    }

    private static Map<String, Object> checked(JSONObject stored, List<ExtensionSetting> items) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (ExtensionSetting s : items) {
            if (!s.valued()) continue;
            Object v = plain(stored.opt(s.id()));
            out.put(s.id(), s.valid(v) ? v : s.def());
        }
        return out;
    }

    private static Object plain(Object v) { return v instanceof Integer i ? (Object) i.longValue() : v; }

    /** 값 하나를 바꾼다. 없어진 항목의 값은 이때 버려진다 (규격 5.2) */
    synchronized void write(String ext, List<ExtensionSetting> items, String id, Object value) throws IOException {
        Map<String, Object> all = read(ext, items);
        all.put(id, value);
        save(ext, all);
    }

    /** 파일에 모든 항목의 값이 있게 한다: 확장은 기본값을 따로 알 필요가 없다. 이미 그러면 건드리지 않는다 */
    synchronized void fill(String ext, List<ExtensionSetting> items) throws IOException {
        JSONObject stored = stored(ext);
        Map<String, Object> all = checked(stored, items);
        if (all.isEmpty()) return;
        boolean same = stored.length() == all.size();
        for (Map.Entry<String, Object> e : all.entrySet()) same &= e.getValue().equals(plain(stored.opt(e.getKey())));
        if (!same) save(ext, all);
    }

    /**
     * 마련해 둔 그림을 확장이 읽을 자리로 옮긴다. 그 항목의 그림은 이것과 쓰고 있는 것만 남긴다: 앞의 것은 확장이 아직 읽고 있을 수 있다
     *
     * @param ready 같은 파일 시스템의 임시 파일
     * @param used  아직 쓰고 있는 값들: 지금 값과, 바탕화면에 걸려 있는 것 (없으면 빈 글)
     * @return 홈 기준 경로
     */
    synchronized String keep(ExtensionSetting s, Path ready, String name, List<String> used) throws IOException {
        Path dir = folder(s.ext()).toPath().resolve(s.pictures()), to = dir.resolve(name);
        Files.createDirectories(dir);
        Files.move(ready, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        String path = home.toPath().relativize(to).toString();
        if (Files.isSymbolicLink(dir)) return path;   // 사람이 제 사진 폴더로 이어 두었으면 그 안의 것은 우리 것이 아니다
        try (DirectoryStream<Path> all = Files.newDirectoryStream(dir)) {
            for (Path p : all) if (!p.equals(to) && used.stream().noneMatch(v -> v.endsWith("/" + p.getFileName())) && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) Files.delete(p);
        }
        return path;
    }

    /** 다 쓴 뒤에 바꿔 끼운다: 확장이 반쯤 쓰인 것을 읽지 않고, 그 이름이 링크면 링크를 따라가지 않고 갈아 끼운다 */
    private void save(String ext, Map<String, Object> all) throws IOException {
        Path dir = folder(ext).toPath();
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, FILE, ".new");
        try {
            Files.write(tmp, (new JSONObject(all) + "\n").getBytes(StandardCharsets.UTF_8));
            Files.move(tmp, dir.resolve(FILE), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
