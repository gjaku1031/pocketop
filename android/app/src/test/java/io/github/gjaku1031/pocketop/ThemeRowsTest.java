package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.gjaku1031.pocketop.extension.Theme;
import io.github.gjaku1031.pocketop.extension.ThemeWork;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 테마 화면에 보일 것 */
class ThemeRowsTest {
    private static Theme theme(String id, String font, boolean desktop) { return new Theme("look", id, "1.0.0", id, Map.of(), font, null, Map.of(), desktop); }
    private static final List<Theme> ALL = List.of(theme("both", "mono", true), theme("phone", "mono", false), theme("desk", null, true));

    private static ThemeRows.Shown shown(List<Theme> all, String worn, String doing, boolean desktop) { return ThemeRows.of(all, worn, doing, desktop, Map.of("look", "Look")); }
    private static List<String> states(ThemeRows.Shown s) { return s.rows().stream().map(ThemeRows.Row::state).toList(); }

    @Test void 테마가_없으면_기본만_보이고_어떻게_생기는지_알린다() {
        ThemeRows.Shown s = shown(List.of(), null, null, true);
        assertEquals(List.of("기본"), s.rows().stream().map(ThemeRows.Row::name).toList());
        assertEquals(ThemeWork.NONE, s.rows().get(0).key());
        assertNotNull(s.empty());
        assertNull(shown(ALL, null, null, true).empty());
    }

    @Test void 지금_모습과_하는_일을_보인다() {
        assertEquals(Arrays.asList("쓰는 중", null, null, null), states(shown(ALL, null, null, true)));
        assertEquals(Arrays.asList(null, null, "쓰는 중", null), states(shown(ALL, "look/phone", null, true)));
        assertEquals(Arrays.asList("쓰는 중", "입히는 중…", null, null), states(shown(ALL, null, "look/both", true)));
        assertEquals(Arrays.asList("해제하는 중…", null, "쓰는 중", null), states(shown(ALL, "look/phone", ThemeWork.NONE, true)));
        assertEquals("테마를 해제하고 입히기 전 모습으로 돌아가요", shown(ALL, "look/phone", null, true).rows().get(0).sub());
    }

    @Test void 무엇이_바뀌는지_데스크탑이_있는지에_맞춰_알린다() {
        assertEquals(List.of("폰 화면과 데스크탑을 바꿔요", "폰 화면을 바꿔요", "데스크탑을 바꿔요"), subs(true));
        assertEquals(List.of("폰 화면을 바꿔요. 데스크탑을 설치하면 데스크탑도 바꿔요", "폰 화면을 바꿔요", "데스크탑을 바꿔요. 먼저 데스크탑을 설치해야 해요"), subs(false));
        assertEquals("확장 Look", shown(ALL, null, null, true).rows().get(1).owner());
    }

    private static List<String> subs(boolean desktop) { return shown(ALL, null, null, desktop).rows().stream().skip(1).map(ThemeRows.Row::sub).toList(); }

    @Test void 입은_채로_확장만_없어져도_무엇을_입었는지_보인다() {
        ThemeRows.Shown s = shown(ALL, "gone/night", null, true);
        ThemeRows.Row last = s.rows().get(4);
        assertEquals(List.of("night", "확장 gone", "쓰는 중"), List.of(last.name(), last.owner(), last.state()));
        assertEquals("night", ThemeRows.now(ALL, "gone/night"));
        assertEquals("phone", ThemeRows.now(ALL, "look/phone"));
        assertEquals("기본", ThemeRows.now(ALL, null));
    }
}
