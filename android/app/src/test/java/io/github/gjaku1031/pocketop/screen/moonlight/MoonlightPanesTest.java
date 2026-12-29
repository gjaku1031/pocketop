package io.github.gjaku1031.pocketop.screen.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * 문라이트 페이지의 배치를 여러 번 오가도 죽지 않는지 ({@link MoonlightPage.Panes}).
 * 단위 시험의 뷰는 껍데기라 붙이고 떼는 것을 기억하지 않는다. 안드로이드의 규칙(부모가 있는 뷰는 붙일 수 없다, 굴리는 칸의 아이는 하나)만 흉내 낸 칸을 쓴다
 */
class MoonlightPanesTest {
    /** 누가 누구에게 붙어 있나 */
    private final Map<View, List<View>> children = new IdentityHashMap<>();
    private final Map<View, String> names = new IdentityHashMap<>();

    private void add(ViewGroup to, View v, int at) {
        for (List<View> c : children.values()) if (c.contains(v)) throw new IllegalStateException("The specified child already has a parent: " + names.get(v));
        List<View> c = children.computeIfAbsent(to, k -> new ArrayList<>());
        if (to instanceof ScrollView && !c.isEmpty()) throw new IllegalStateException("ScrollView can host only one direct child");
        c.add(at < 0 ? c.size() : at, v);
    }

    private void remove(ViewGroup from, View v) { children.getOrDefault(from, new ArrayList<>()).remove(v); }

    private final class Frame extends FrameLayout {
        Frame() { super(null); }
        @Override public void addView(View v) { add(this, v, -1); }
        @Override public void addView(View v, int at) { add(this, v, at); }
        @Override public void addView(View v, ViewGroup.LayoutParams p) { add(this, v, -1); }
        @Override public void removeView(View v) { remove(this, v); }
        @Override public void removeAllViews() { children.remove(this); }
    }

    private final class Line extends LinearLayout {
        Line() { super(null); }
        @Override public void addView(View v) { add(this, v, -1); }
        @Override public void addView(View v, int at) { add(this, v, at); }
        @Override public void addView(View v, ViewGroup.LayoutParams p) { add(this, v, -1); }
        @Override public void removeView(View v) { remove(this, v); }
        @Override public void removeAllViews() { children.remove(this); }
    }

    private final class Scroll extends ScrollView {
        Scroll() { super(null); }
        @Override public void addView(View v) { add(this, v, -1); }
        @Override public void addView(View v, int at) { add(this, v, at); }
        @Override public void addView(View v, ViewGroup.LayoutParams p) { add(this, v, -1); }
        @Override public void removeView(View v) { remove(this, v); }
        @Override public void removeAllViews() { children.remove(this); }
    }

    private <V extends View> V named(String name, V v) {
        names.put(v, name);
        return v;
    }

    /** 붙어 있는 꼴: 이름(아이 아이 …) */
    private String tree(View v) {
        StringBuilder b = new StringBuilder(names.get(v));
        List<View> c = children.getOrDefault(v, List.of());
        if (c.isEmpty()) return b.toString();
        List<String> in = new ArrayList<>();
        for (View x : c) in.add(tree(x));
        return b + "(" + String.join(" ", in) + ")";
    }

    @Test
    void 한_쪽과_두_쪽을_여러_번_오가도_칸이_제자리에_붙는다() {
        FrameLayout view = named("페이지", new Frame());
        MoonlightPage.Panes panes = new MoonlightPage.Panes(view, named("두쪽", new Line()), named("왼쪽", new Line()),
                named("목록굴림", new Scroll()), named("오른쪽굴림", new Scroll()), named("전체굴림", new Scroll()), named("한쪽", new Line()), 16);
        View top = named("위", new Line()), list = named("목록", new Line()), right = named("오른쪽", new Line());
        for (int i = 0; i < 4; i++) {
            panes.one(top, list, right, null);
            assertEquals("페이지(전체굴림(한쪽(위 목록 오른쪽)))", tree(view));
            panes.two(top, list, right);
            assertEquals("페이지(두쪽(왼쪽(위 목록굴림(목록)) 오른쪽굴림(오른쪽)))", tree(view));
        }
    }

    @Test
    void 흉내_낸_칸은_부모가_있는_뷰를_거절한다() {
        View child = named("아이", new Line());
        new Line().addView(child);
        assertThrows(IllegalStateException.class, () -> new Line().addView(child));
    }
}
