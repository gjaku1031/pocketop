package io.github.gjaku1031.pocketop.extension;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** 화면 없는 폰 화면: 설정 저장소와 배경 그림의 이름뿐이다 */
final class FakePocketop implements Themes.Phone {
    final Map<String, String> saved = new TreeMap<>();
    final Set<String> pictures = new TreeSet<>();
    /** 어떤 그림도 읽지 못한다 */
    boolean unreadable;

    @Override public String get(String key) { return saved.get(key); }
    @Override public void put(Map<String, String> values) { values.forEach((k, v) -> { if (v == null) saved.remove(k); else saved.put(k, v); }); }

    @Override public String wallpaper(File image) throws IOException {
        if (unreadable || image.getName().startsWith("broken")) throw new IOException("그림이 아님");
        pictures.add("kept-" + image.getName());
        return "kept-" + image.getName();
    }

    @Override public void sweep(Set<String> wallpapers) { pictures.retainAll(wallpapers); }
}
