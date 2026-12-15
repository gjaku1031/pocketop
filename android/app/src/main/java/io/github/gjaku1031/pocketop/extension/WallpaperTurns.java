package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 폰 화면의 배경을 정한 쪽들의 차례 (규격 6장, ADR-0051): 입은 테마 하나와 {@code pocketop: wallpaper} 로 그림을 고른 확장들과 앱 설정의 배경 사진({@link ExtensionSetting#APP}).
 * 맨 뒤의 것이 보이고, 그것이 빠지면 바로 앞의 것이 보인다. 먼저 정한 쪽이 먼저 빠져도 보이는 것은 그대로다.
 * <p>
 * 테마는 확장 일의 스레드에서, 확장의 설정은 다른 스레드에서 바꾼다. 그래서 읽고 고쳐 적는 동안 phone 의 잠금을 잡는다: 프로세스에서 phone 은 하나여야 한다.
 * 안드로이드 화면을 쓰지 않는다 (단위 시험)
 */
final class WallpaperTurns {
    /** 테마의 이름. 확장의 id 에는 빗금이 없다 */
    static final String THEME = "/theme";

    /**
     * @param who     확장의 id 나 {@link ExtensionSetting#APP} 나 {@link #THEME}
     * @param source  무엇에서 왔나: 확장이면 그 설정값. 값이 달라졌는지를 그림을 다시 읽지 않고 안다
     * @param picture 앱의 폴더에 둔 이름 ({@code ui.Wallpaper})
     */
    private record Turn(String who, String source, String picture) { }

    private final Themes.Phone phone;

    WallpaperTurns(Themes.Phone phone) { this.phone = phone; }

    /** 정한 쪽 → 무엇에서 왔나 */
    Map<String, String> sources() {
        synchronized (phone) { return read().stream().collect(Collectors.toMap(Turn::who, Turn::source)); }
    }

    /** 배경으로 쓸 수 있는 그림인가. 아니면 던진다. 넣은 것은 차례에 없으므로 다음에 치워진다 */
    void look(File image) throws IOException { synchronized (phone) { phone.wallpaper(image); } }

    /**
     * 그쪽의 배경을 정하거나 뺀다
     *
     * @param image  그림. null 이면 뺀다
     * @param latest 사람이 지금 골랐다: 맨 뒤로 간다. 아니면(새 판으로 다시 입힘, 우분투와 함께 돌아온 값) 있던 자리 그대로이고, 없었으면 맨 앞이다: 보이던 것을 가리지 않는다
     * @param with   한 번에 함께 적을 설정
     */
    void set(String who, String source, File image, boolean latest, Map<String, String> with) throws IOException {
        synchronized (phone) {
            List<Turn> turns = read();
            int at = -1;
            for (int i = 0; i < turns.size(); i++) if (turns.get(i).who.equals(who)) at = i;
            if (at >= 0) turns.remove(at);
            // 그림을 폴더에 넣는 것도 잠금 안이다: 다른 스레드가 차례에 없는 그림을 치운다
            if (image != null) turns.add(latest ? turns.size() : Math.max(at, 0), new Turn(who, source, phone.wallpaper(image)));
            Map<String, String> all = new TreeMap<>(with);
            all.put(PocketopSettings.PHONE_WALLPAPERS, turns.isEmpty() ? null : write(turns));
            all.put(PocketopSettings.PHONE_WALLPAPER, turns.isEmpty() ? null : turns.get(turns.size() - 1).picture);
            phone.put(all);
            phone.sweep(turns.stream().map(Turn::picture).collect(Collectors.toSet()));
        }
    }

    private static String write(List<Turn> turns) {
        JSONArray a = new JSONArray();
        for (Turn t : turns) a.put(new JSONArray(List.of(t.who, t.source, t.picture)));
        return a.toString();
    }

    private List<Turn> read() {
        List<Turn> out = new ArrayList<>();
        String saved = phone.get(PocketopSettings.PHONE_WALLPAPERS);
        if (saved != null) try {
            JSONArray a = new JSONArray(saved);
            for (int i = 0; i < a.length(); i++) out.add(new Turn(a.getJSONArray(i).getString(0), a.getJSONArray(i).getString(1), a.getJSONArray(i).getString(2)));
        } catch (JSONException e) {
            Log.w(Extensions.TAG, "배경의 차례를 읽지 못해 다시 적음", e);
            out.clear();
        }
        return out;
    }

    /** 설정 저장소의 값에서 배경을 뺀 것. 다른 기기나 다른 앱으로 옮길 때: 그림은 이 기기에 있고, 확장의 것은 옮긴 우분투의 설정값에서 다시 정해진다 */
    static void forget(Map<String, ?> stored) { stored.keySet().removeAll(Set.of(PocketopSettings.PHONE_WALLPAPERS, PocketopSettings.PHONE_WALLPAPER)); }
}
