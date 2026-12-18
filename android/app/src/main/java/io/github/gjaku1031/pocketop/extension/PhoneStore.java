package io.github.gjaku1031.pocketop.extension;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 확장의 일({@link WidgetPresets})과 확장의 설정({@link WallpaperTurns})이 바꾸는 폰 화면의 것: 설정 저장소와 배경 그림의 폴더.
 * 운영은 {@link AndroidPhoneStore} 하나다
 */
public interface PhoneStore {
    /** 설정 저장소의 글. 저장된 적이 없으면 null */
    String get(String key);
    /** 한 번에 적고 화면에 알린다. 값이 null 이면 지운다 */
    void put(Map<String, String> values) throws IOException;
    /** 배경 그림을 앱의 폴더에 넣는다. 설정에 둘 이름을 돌려준다 */
    String wallpaper(File image) throws IOException;
    /** 그 이름들 밖의 배경 그림을 치운다 */
    void sweep(Set<String> wallpapers);

    /** 설정 저장소의 값에서 이 기기에만 맞는 것(배경의 차례, 켜 둔 위젯 묶음)을 뺀 것. 다른 기기나 다른 앱으로 옮길 때 */
    static Map<String, Object> portable(Map<String, ?> stored) {
        Map<String, Object> out = new TreeMap<>(stored);
        WallpaperTurns.forget(out);
        WidgetPresets.forget(out);
        return out;
    }
}
