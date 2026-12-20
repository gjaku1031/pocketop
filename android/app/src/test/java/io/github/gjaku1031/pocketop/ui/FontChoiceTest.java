package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** 터미널 글꼴 설정 → 터미널 글꼴과 아이콘 글꼴 (#462) */
class FontChoiceTest {
    @Test void 터미널_글꼴이_mono_여도_아이콘은_내장_Nerd() {
        FontChoice c = FontChoice.of("mono");
        assertEquals(FontChoice.Term.MONO, c.terminal());
        assertNull(c.terminalAsset(), "터미널 글자는 시스템 고정폭 (사용자 설정을 따른다)");
        assertEquals("OpenMonoNerd-Regular.ttf", c.iconAsset(), "아이콘은 설정과 무관하게 Nerd (12-08 실기: mono 에서 빈 네모)");
    }

    @Test void 어떤_설정이든_아이콘은_같은_Nerd_글꼴() {
        for (String f : new String[]{"openmono", "d2coding", "mono", "file", "모름", null})
            assertEquals(FontChoice.ICON_ASSET, FontChoice.of(f).iconAsset(), String.valueOf(f));
    }

    @Test void 터미널_글꼴_종류() {
        assertEquals(FontChoice.Term.D2CODING, FontChoice.of("d2coding").terminal());
        assertEquals("D2Coding-Regular.ttf", FontChoice.of("d2coding").terminalAsset());
        assertEquals(FontChoice.Term.OPENMONO, FontChoice.of("file").terminal(), "옛 판의 가져온 글꼴은 기본으로");
        assertEquals(FontChoice.Term.OPENMONO, FontChoice.of("모름").terminal(), "모르는 값은 기본으로");
        assertEquals(FontChoice.Term.OPENMONO, FontChoice.of(null).terminal());
        assertNull(FontChoice.of("openmono").terminalAsset(), "OpenMono 는 스타일 넷 짝이라 Fonts.terminal 이 읽는다");
    }
}
