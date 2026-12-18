package io.github.gjaku1031.pocketop.extension;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.SettingEffects;
import io.github.gjaku1031.pocketop.ui.Wallpaper;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** {@link PhoneStore} 의 운영. {@link WidgetPresets} 와 {@link WallpaperTurns} 가 같은 것을 써야 한다: 배경의 차례를 고치는 잠금이 이것이다. {@code PocketopApp} 이 쥔다 */
public final class AndroidPhoneStore implements PhoneStore {
    private final Context app;
    private final SharedPreferences settings;

    public AndroidPhoneStore(Context app) {
        this.app = app.getApplicationContext();
        settings = app.getSharedPreferences("pocketop", Context.MODE_PRIVATE);
    }

    @Override public String get(String key) { return settings.getString(key, null); }

    /** commit 이다: 끊긴 뒤에도 차례와 그 그림이 함께 남는다 */
    @SuppressLint("ApplySharedPref")
    @Override public void put(Map<String, String> values) throws IOException {
        SharedPreferences.Editor e = settings.edit();
        values.forEach((k, v) -> { if (v == null) e.remove(k); else e.putString(k, v); });
        if (!e.commit()) throw new IOException("설정을 적지 못함");
        List<String> keys = List.copyOf(values.keySet());
        new Handler(Looper.getMainLooper()).post(() -> keys.forEach(SettingEffects.of(app)::changed));
    }

    @Override public String wallpaper(File image) throws IOException { return Wallpaper.keep(PocketopSettings.wallpapers(app), image); }
    @Override public void sweep(Set<String> wallpapers) { Wallpaper.keepOnly(PocketopSettings.wallpapers(app), wallpapers); }
}
