package io.github.gjaku1031.pocketop.screen.settings;

import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Group;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Kind;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Row;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Values;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 설정 검색: 친 글이 든 설정 줄을 모든 묶음에서 찾는다.
 * <p>
 * 찾을 줄을 따로 적어 두지 않는다. 화면이 그리는 줄({@link SettingsPage#groups}·{@link SettingsPage#rows})을 그대로 읽어 색인을 만들어서,
 * 줄을 더하면 검색에도 저절로 잡히고 개발자 옵션처럼 지금 보이지 않는 줄은 찾지 않는다.
 * 찾는 글은 줄 제목과 ⓘ 설명이고, 앱이 가진 모든 언어({@link Texts#LANGUAGES})의 글이다: 한국어로 쓰면서 영어 이름으로도 찾는다.
 * 대소문자와 빈칸은 가리지 않고, 글의 어느 부분이든 맞으면 된다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 그리는 쪽은 {@link SettingsView}.
 */
public final class SettingsSearch {
    private SettingsSearch() { }

    /**
     * 찾은 줄 하나.
     *
     * @param group 줄이 있는 묶음
     * @param id    줄 id ({@link Row#id})
     * @param label 줄 제목 (지금 언어)
     * @param place 어느 묶음인지 (지금 언어의 묶음 이름)
     */
    public record Hit(Group group, String id, String label, String place) { }

    /**
     * 색인의 줄 하나: 찾을 글을 모두 다듬어(소문자, 빈칸 없앰) 담는다.
     *
     * @param hit    찾으면 보일 것
     * @param titles 모든 언어의 줄 제목 (다듬은 것)
     * @param infos  모든 언어의 ⓘ 설명 (다듬은 것)
     */
    record Entry(Hit hit, List<String> titles, List<String> infos) { }

    /**
     * 친 글이 든 줄들. 제목에 든 줄이 먼저, 설명에만 든 줄이 뒤다. 그 안에서는 묶음과 줄의 차례 그대로.
     *
     * @param query 친 글 (비거나 빈칸뿐이면 찾지 않는다)
     * @param v     설정 화면의 값 (보이는 줄을 정한다)
     * @return 찾은 줄들 (없으면 빈 목록)
     */
    public static List<Hit> find(String query, Values v) {
        String q = fold(query == null ? "" : query);
        if (q.isEmpty()) return List.of();
        List<Hit> byTitle = new ArrayList<>(), byInfo = new ArrayList<>();
        for (Entry e : index(v)) {
            if (any(e.titles, q)) byTitle.add(e.hit);
            else if (any(e.infos, q)) byInfo.add(e.hit);
        }
        byTitle.addAll(byInfo);
        return byTitle;
    }

    /**
     * 지금 보이는 모든 줄의 색인. 묶음을 설명하는 글({@link Kind#NOTE})은 누를 줄이 아니라 뺀다.
     *
     * @param v 설정 화면의 값
     * @return 묶음·줄 차례의 색인
     */
    static List<Entry> index(Values v) {
        List<Entry> out = new ArrayList<>();
        for (Group g : SettingsPage.groups(v)) {
            // 같은 줄을 언어마다 다시 만든다: 줄은 언어와 상관없이 같고 글만 다르다. 이어 붙이는 열쇠는 id
            Map<String, List<String>> titles = new LinkedHashMap<>(), infos = new LinkedHashMap<>();
            for (String tag : Texts.LANGUAGES) {
                for (Row r : Texts.inLanguage(tag, () -> SettingsPage.rows(g, v))) {
                    titles.computeIfAbsent(r.id(), k -> new ArrayList<>()).add(fold(r.label()));
                    if (r.info() != null) infos.computeIfAbsent(r.id(), k -> new ArrayList<>()).add(fold(r.info()));
                }
            }
            String place = g.title();
            for (Row r : SettingsPage.rows(g, v)) {
                if (r.kind() == Kind.NOTE) continue;
                List<String> t = new ArrayList<>(titles.getOrDefault(r.id(), List.of()));
                t.add(fold(r.label()));   // 지금 언어 (언어의 원천이 없을 때도)
                List<String> i = new ArrayList<>(infos.getOrDefault(r.id(), List.of()));
                if (r.info() != null) i.add(fold(r.info()));
                out.add(new Entry(new Hit(g, r.id(), r.label(), place), t, i));
            }
        }
        return out;
    }

    private static boolean any(List<String> texts, String q) {
        for (String t : texts) if (t.contains(q)) return true;
        return false;
    }

    /**
     * 견줄 꼴로 다듬는다: 소문자, 빈칸 없앰 ("Wireless debugging" 을 "wirelessdeb" 로도, "무선디버깅" 을 "무선 디버깅" 으로도 찾게).
     *
     * @param s 글
     * @return 다듬은 글
     */
    static String fold(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("\\s+", ""); }
}
