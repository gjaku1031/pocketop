package io.github.gjaku1031.pocketop.screen.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.Pairing;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Group;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Kind;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Row;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Values;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.terminal.TermTheme;
import io.github.gjaku1031.pocketop.text.TestTexts;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** 설정 검색: 화면이 그리는 줄에서 색인이 나와 빠지는 줄이 없고, 두 언어의 제목·설명으로 찾는다 */
class SettingsSearchTest {
    private static final SettingsPage.Connection PAIRED = new SettingsPage.Connection(true, Pairing.PAIRED, PacesetterStatus.APPLIED);

    private static Values values(Map<String, ?> stored, boolean dev) {
        return new Values(stored, TermTheme.BUILT_IN, dev, true, "0.1", "", PAIRED, SettingsUbuntu.Ubuntu.NONE, SettingsPage.Token.NONE);
    }

    private static List<String> ids(String q, Values v) { return SettingsSearch.find(q, v).stream().map(SettingsSearch.Hit::id).toList(); }

    /** 줄을 더해도 검색에 저절로 잡히는지: 보이는 모든 줄(묶음 설명 글 빼고)이 제목으로 찾아지고 그 묶음으로 간다 */
    @Test void 보이는_줄은_모두_제목으로_찾아진다() {
        for (String lang : List.of("ko", "en")) {
            TestTexts.use(lang);
            for (Values v : List.of(values(Map.of(), false), values(Map.of(PocketopSettings.DEVELOPER, true), true))) {
                int count = 0;
                for (Group g : SettingsPage.groups(v)) for (Row r : SettingsPage.rows(g, v)) {
                    if (r.kind() == Kind.NOTE) continue;
                    count++;
                    List<SettingsSearch.Hit> hits = SettingsSearch.find(r.label(), v);
                    assertTrue(hits.stream().anyMatch(h -> h.id().equals(r.id()) && h.group() == g && h.place().equals(g.title())), lang + " " + g + " " + r.id() + " 「" + r.label() + "」");
                }
                assertEquals(count, SettingsSearch.index(v).size(), "색인과 화면의 줄 수가 같다");
            }
        }
    }

    @Test void 묶음을_설명하는_글은_찾지_않는다() {
        Values v = values(Map.of(), false);
        assertTrue(SettingsSearch.index(v).stream().noneMatch(e -> e.hit().id().equals("terminal_note")));
    }

    @Test void 지금_언어가_아닌_이름으로도_찾는다() {
        Values v = values(Map.of(), false);
        TestTexts.use("ko");
        String english = Texts.inLanguage("en", () -> Texts.get(R.string.settings_developer));
        assertTrue(ids(english, v).contains(PocketopSettings.DEVELOPER), "한국어 화면에서 영어 이름 " + english);
        List<SettingsSearch.Hit> hits = SettingsSearch.find(english, v);
        assertEquals(Texts.get(R.string.settings_developer), hits.get(0).label(), "보이는 제목은 지금 언어");
        TestTexts.use("en");
        String korean = Texts.inLanguage("ko", () -> Texts.get(R.string.settings_developer));
        assertTrue(ids(korean, v).contains(PocketopSettings.DEVELOPER), "영어 화면에서 한국어 이름 " + korean);
    }

    @Test void 설명으로도_찾고_제목에_든_줄이_먼저다() {
        Values v = values(Map.of(), false);
        String info = Texts.get(R.string.settings_update_sub);
        String part = info.substring(info.length() / 3, info.length() / 3 + 4);
        assertTrue(ids(part, v).contains("update"), "설명의 가운데 「" + part + "」");
        // "업데이트" 는 제목('업데이트 확인' 등)에도 설명에도 있다: 제목에 든 줄이 앞
        List<SettingsSearch.Hit> hits = SettingsSearch.find("업데이트", v);
        assertFalse(hits.isEmpty());
        assertTrue(SettingsSearch.fold(hits.get(0).label()).contains("업데이트"), hits.toString());
    }

    @Test void 대소문자와_빈칸과_한글의_부분을_가리지_않는다() {
        Values v = values(Map.of(), false);
        TestTexts.use("en");
        String name = Texts.get(R.string.settings_developer);   // "Developer options"
        assertTrue(ids(name.toUpperCase(java.util.Locale.ROOT), v).contains(PocketopSettings.DEVELOPER));
        assertTrue(ids(name.replace(" ", ""), v).contains(PocketopSettings.DEVELOPER));
        TestTexts.use("ko");
        String ko = Texts.get(R.string.settings_developer);   // "개발자 옵션"
        assertTrue(ids(ko.substring(1, 3), v).contains(PocketopSettings.DEVELOPER), "한글 부분 「" + ko.substring(1, 3) + "」");
        assertTrue(ids(" " + ko.replace(" ", "") + " ", v).contains(PocketopSettings.DEVELOPER), "빈칸을 빼거나 앞뒤에 더해도");
    }

    @Test void 개발자_옵션이_꺼져_있으면_그_안의_줄은_찾지_않는다() {
        String label = PocketopSettings.item(PocketopSettings.WIRELESS_AUTO_OFF).label();
        assertFalse(ids(label, values(Map.of(), false)).contains(PocketopSettings.WIRELESS_AUTO_OFF));
        assertTrue(ids(label, values(Map.of(PocketopSettings.DEVELOPER, true), false)).contains(PocketopSettings.WIRELESS_AUTO_OFF));
        String skip = Texts.get(R.string.settings_skip);
        assertFalse(ids(skip, values(Map.of(PocketopSettings.DEVELOPER, true), false)).contains("skip"), "개발판이 아니면");
        assertTrue(ids(skip, values(Map.of(PocketopSettings.DEVELOPER, true), true)).contains("skip"));
    }

    @Test void 비었거나_맞는_것이_없으면_빈_목록() {
        Values v = values(Map.of(), false);
        assertEquals(List.of(), SettingsSearch.find("", v));
        assertEquals(List.of(), SettingsSearch.find("   ", v));
        assertEquals(List.of(), SettingsSearch.find(null, v));
        assertEquals(List.of(), SettingsSearch.find("zzqx없는설정", v));
    }

    @Test void 언어를_고른_일이_끝나면_원래_언어로() {
        TestTexts.use("ko");
        String before = Texts.get(R.string.settings_developer);
        assertEquals(Texts.inLanguage("en", () -> Texts.get(R.string.settings_developer)), "Developer options");
        assertEquals(before, Texts.get(R.string.settings_developer));
    }
}
