package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.extension.Theme;
import io.github.gjaku1031.pocketop.extension.ThemeWork;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 테마 화면에 무엇을 보이는지 (#43). 그리는 쪽은 {@link ThemePage}. 안드로이드 클래스를 쓰지 않는다 (단위 시험) */
final class ThemeRows {
    private ThemeRows() { }

    /** @param empty 고를 테마가 없을 때의 글. 있으면 null */
    record Shown(List<Row> rows, String empty) { }

    /**
     * 줄 하나.
     *
     * @param key   {@link Theme#key}. 앱의 처음 모습이면 {@link ThemeWork#NONE}: 고르면 입은 테마를 벗긴다
     * @param owner 낸 확장. 앱의 것이면 null
     * @param state 오른쪽에 보일 글. 없으면 null
     * @param on    지금 이 모습이다
     */
    record Row(String key, String name, String owner, String sub, String state, boolean on) { }

    /**
     * @param worn    입은 테마 ({@link Theme#key}). 없으면 null
     * @param doing   {@link ThemeWork#doing}
     * @param desktop 우분투 데스크탑이 깔려 있다
     * @param owners  확장의 id → 보일 이름
     */
    static Shown of(List<Theme> themes, String worn, String doing, boolean desktop, Map<String, String> owners) {
        List<Row> rows = new ArrayList<>();
        rows.add(row(ThemeWork.NONE, Texts.get(R.string.themes_none), null, Texts.get(worn == null ? R.string.themes_none_sub : R.string.themes_off_sub), worn == null, doing));
        for (Theme t : themes) rows.add(row(t.key(), t.label(), owner(t.ext(), owners), parts(t, desktop), t.key().equals(worn), doing));
        // 입은 채로 확장만 없어졌다 (우분투를 다시 깐 뒤). 무엇을 벗기는지는 보여야 한다
        if (worn != null && themes.stream().noneMatch(t -> t.key().equals(worn)))
            rows.add(row(worn, worn.substring(worn.indexOf('/') + 1), owner(worn.substring(0, worn.indexOf('/')), owners), Texts.get(R.string.themes_gone), true, doing));
        return new Shown(rows, rows.size() == 1 ? Texts.get(R.string.themes_empty) : null);
    }

    private static Row row(String key, String name, String owner, String sub, boolean on, String doing) {
        boolean busy = key.equals(doing);
        String state = busy ? Texts.get(key.equals(ThemeWork.NONE) ? R.string.themes_taking_off : R.string.themes_putting_on) : on ? Texts.get(R.string.themes_on) : null;
        return new Row(key, name, owner, sub, state, on);
    }

    /** 설정 › 모양의 줄에 보일 지금 테마 */
    static String now(List<Theme> themes, String worn) {
        if (worn == null) return Texts.get(R.string.themes_none);
        for (Theme t : themes) if (t.key().equals(worn)) return t.label();
        return worn.substring(worn.indexOf('/') + 1);
    }

    private static String owner(String ext, Map<String, String> owners) { return Texts.get(R.string.widgets_owner, owners.getOrDefault(ext, ext)); }

    /** 무엇을 바꾸는 테마인가 */
    private static String parts(Theme t, boolean desktop) {
        if (!t.desktop()) return Texts.get(R.string.themes_phone);
        return Texts.get(t.pocketop() ? desktop ? R.string.themes_both : R.string.themes_both_no_desktop : desktop ? R.string.themes_desktop : R.string.themes_desktop_missing);
    }
}
