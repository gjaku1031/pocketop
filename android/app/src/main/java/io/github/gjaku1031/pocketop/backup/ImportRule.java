package io.github.gjaku1031.pocketop.backup;

import io.github.gjaku1031.pocketop.favourite.Favourites;
import io.github.gjaku1031.pocketop.gui.AudioOut;
import io.github.gjaku1031.pocketop.moonlight.StreamPc;
import io.github.gjaku1031.pocketop.moonlight.StreamSettings;
import io.github.gjaku1031.pocketop.settings.HomeSlots;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.SettingsFile;
import io.github.gjaku1031.pocketop.settings.TermTheme;
import io.github.gjaku1031.pocketop.settings.TileIcons;

import java.util.Arrays;

/**
 * 설정 가져오기의 규칙 ({@link SettingsFile#check}): pocketop 은 ITEMS(범위·고를 값)와 ITEMS 밖 키의 꼴,
 * moonlight 는 모두 글이고 PC 기록·화질 값이 읽히는 것만. 화면 상태(옛 판의 pcCursorHidden 등)는 옮기지 않는다.
 * 저장된 글의 뜻을 아는 기능들(즐겨찾기·문라이트·소리)을 부르므로 {@code settings} 가 아니라 여기에 둔다: 설정은 기능을 모른다
 */
public final class ImportRule implements SettingsFile.Rule {
    /** 상태가 없어 하나를 같이 쓴다 */
    public static final ImportRule RULE = new ImportRule();

    private ImportRule() { }

    @Override public Class<?> type(String store, String key) {
        if (store.equals("moonlight")) return key.equals("pc") || key.equals("pcs") || key.startsWith("set.") ? String.class : null;
        for (PocketopSettings.Item i : PocketopSettings.ITEMS) {
            if (!i.key.equals(key)) continue;
            if (i instanceof PocketopSettings.Slider) return ((PocketopSettings.Slider) i).integer ? Integer.class : Float.class;
            return String.class;
        }
        switch (key) {
            case PocketopSettings.TERM_THEME: case PocketopSettings.HOME_TILES: case PocketopSettings.DESKTOP_PAGE_TILES:
            case PocketopSettings.HOME_TILES_WIDE: case PocketopSettings.DESKTOP_PAGE_TILES_WIDE:
            case PocketopSettings.SIDE_COLUMN: case PocketopSettings.FAVOURITES: case PocketopSettings.TILE_ICONS:
            case AudioOut.PREF_TARGET:
                return String.class;
            default: return null;
        }
    }

    @Override public boolean valid(String store, String key, Object v) {
        if (store.equals("moonlight")) {
            String s = (String) v;
            if (key.equals("pc")) return StreamPc.fromJson(s) != null;
            if (key.equals("pcs")) return !StreamPc.decodeList(s).isEmpty() || s.equals("[]");
            return StreamSettings.valid(key.substring(4), s);
        }
        for (HomeSlots.Area a : HomeSlots.Area.values()) if (key.equals(a.key)) return HomeSlots.valid((String) v);
        if (key.equals(PocketopSettings.FAVOURITES)) return Favourites.valid((String) v);
        if (key.equals(PocketopSettings.TILE_ICONS)) return TileIcons.valid((String) v);
        if (key.equals(PocketopSettings.SIDE_COLUMN)) return v.equals("on") || v.equals("off");
        if (key.equals(PocketopSettings.TERM_THEME)) return TermTheme.builtIn((String) v);
        if (key.equals(PocketopSettings.PHONE_COLOR) && ((String) v).matches(PocketopSettings.HEX_COLOR)) return true;
        for (PocketopSettings.Item i : PocketopSettings.ITEMS) {
            if (!i.key.equals(key)) continue;
            if (i instanceof PocketopSettings.Slider) {
                PocketopSettings.Slider sl = (PocketopSettings.Slider) i;
                float f = v instanceof Integer ? (Integer) v : (Float) v;
                return f >= sl.min && f <= sl.max;
            }
            PocketopSettings.Choice c = (PocketopSettings.Choice) i;
            if (key.equals(PocketopSettings.CAMERA_FACING)) return PocketopSettings.cameraKey((String) v);
            if (key.equals(PocketopSettings.MIC_DEVICE)) return PocketopSettings.micKey((String) v);
            return Arrays.asList(c.values).contains(v) || (c.custom() && v.equals(c.pick((String) v)));
        }
        return true;
    }
}
