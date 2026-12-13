package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.widget.BuiltinWidgets;
import io.github.gjaku1031.pocketop.widget.Widget;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** 화면 없는 폰 덱: 설정 저장소와 배경 그림의 이름뿐이다 */
final class FakeDeck implements Themes.Phone {
    final Map<String, String> saved = new TreeMap<>();
    final Set<String> pictures = new TreeSet<>();
    final List<Widget> widgets = new ArrayList<>(BuiltinWidgets.ALL);

    @Override public String get(String key) { return saved.get(key); }
    @Override public void put(Map<String, String> values) { values.forEach((k, v) -> { if (v == null) saved.remove(k); else saved.put(k, v); }); }

    @Override public String wallpaper(File image) throws IOException {
        if (image.getName().startsWith("broken")) throw new IOException("그림이 아님");
        pictures.add("kept-" + image.getName());
        return "kept-" + image.getName();
    }

    @Override public void sweep(Set<String> wallpapers) { pictures.retainAll(wallpapers); }
    @Override public Collection<Widget> widgets() { return widgets; }
}
