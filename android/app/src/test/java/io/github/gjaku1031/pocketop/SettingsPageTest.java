package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.SettingsPage.Group;
import io.github.gjaku1031.pocketop.SettingsPage.Row;
import io.github.gjaku1031.pocketop.SettingsPage.Values;
import io.github.gjaku1031.pocketop.settings.DeckSettings;
import io.github.gjaku1031.pocketop.terminal.TermTheme;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** 설정 화면의 항목과 누름 (#15) */
class SettingsPageTest {
    private static Values values(Map<String, ?> stored, boolean dev, boolean skip) { return new Values(stored, TermTheme.BUILT_IN, dev, skip, "0.1"); }

    private static Row row(String id, Values v) {
        for (Group g : Group.values()) for (Row r : SettingsPage.rows(g, v)) if (r.id().equals(id)) return r;
        return null;
    }

    @Test void 줄이_있는_묶음만_보인다() {
        assertEquals(List.of(Group.LOOK, Group.ABOUT), SettingsPage.groups(values(Map.of(), false, false)));
    }

    @Test void 저장된_값을_보이고_없으면_기본값() {
        Values v = values(Map.of(), false, false);
        assertEquals("남색", row(DeckSettings.DECK_COLOR, v).value());
        assertEquals("기기 따라", row(DeckSettings.LANGUAGE, v).value());
        assertEquals(TermTheme.BUILT_IN.get(0).label(), row(DeckSettings.TERM_THEME, v).value());
        v = values(Map.of(DeckSettings.DECK_COLOR, "plum", DeckSettings.LANGUAGE, "en", DeckSettings.PHONE_TEXT_SIZE, 28, DeckSettings.TERM_THEME, "지운 테마"), false, false);
        assertEquals("짙은 자주", row(DeckSettings.DECK_COLOR, v).value());
        assertEquals("English", row(DeckSettings.LANGUAGE, v).value());
        assertEquals("28px", row(DeckSettings.PHONE_TEXT_SIZE, v).value());
        assertEquals(TermTheme.BUILT_IN.get(0).label(), row(DeckSettings.TERM_THEME, v).value(), "없는 테마면 실제로 쓰는 것");
        assertEquals(List.of("plum"), SettingsPage.options(DeckSettings.DECK_COLOR, v).stream().filter(SettingsPage.Option::on).map(SettingsPage.Option::value).toList());
    }

    @Test void 글자_크기는_범위_끝에서_멈춘다() {
        DeckSettings.Slider s = (DeckSettings.Slider) DeckSettings.item(DeckSettings.PHONE_TEXT_SIZE);
        Values top = values(Map.of(DeckSettings.PHONE_TEXT_SIZE, (int) s.max), false, false);
        assertEquals(String.valueOf((int) s.max), SettingsPage.step(DeckSettings.PHONE_TEXT_SIZE, 1, top).get("value"));
        assertEquals(String.valueOf((int) (s.max - s.step)), SettingsPage.step(DeckSettings.PHONE_TEXT_SIZE, -1, top).get("value"));
    }

    @Test void 건너뛰기는_개발판에서_개발자_옵션을_켰을_때만() {
        assertEquals(null, row("skip", values(Map.of(), true, false)));
        assertEquals(null, row("skip", values(Map.of(DeckSettings.DEVELOPER, true), false, false)));
        Row r = row("skip", values(Map.of(DeckSettings.DEVELOPER, true), true, true));
        assertTrue(r.on());
        assertEquals(SettingsPage.Press.What.SKIP, SettingsPage.press(r).what());
    }

    @Test void 개발자_옵션은_켜고_끄는_명령을_부른다() {
        assertEquals("developer_on", SettingsPage.press(row(DeckSettings.DEVELOPER, values(Map.of(), false, false))).command());
        assertEquals("developer_off", SettingsPage.press(row(DeckSettings.DEVELOPER, values(Map.of(DeckSettings.DEVELOPER, true), false, false))).command());
        assertEquals("log_export", SettingsPage.press(row("export", values(Map.of(), false, false))).command());
    }

    @Test void 영어면_한글이_없다() {
        TestTexts.use("en");
        Values v = values(Map.of(DeckSettings.DEVELOPER, true), true, false);
        for (Group g : Group.values()) {
            assertFalse(g.title().matches(".*[가-힣].*"), g.title());
            for (Row r : SettingsPage.rows(g, v))
                for (String s : new String[]{r.label(), r.sub(), r.value()})
                    assertFalse(s != null && s.matches("(?s).*[가-힣].*"), s);
        }
    }

    @Test void 라이선스_목록은_우리_것이_먼저_이름이_같은_것은_폴더로() {
        List<Legal.Doc> d = Legal.parse("LICENSE\nNOTICE\nandroid/x/enet/LICENSE\nandroid/x/opus/COPYING\nlicenses/wayland.txt\n");
        assertEquals(List.of("LICENSE", "NOTICE", "enet", "opus", "wayland"), d.stream().map(Legal.Doc::name).toList());
        assertEquals("android/x/enet/LICENSE", d.get(2).path());
    }
}
