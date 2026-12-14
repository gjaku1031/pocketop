package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 한/영 입력을 키보드처럼 두드려, 내보낼 곳(터미널·컴포지터·텍스트 상자)이 받는 글자를 본다.
 * 내보낼 곳은 받은 글자를 적어 두는 {@link Recorder} 하나로 대신한다: 네 경로 모두 같은 규칙을 거치므로.
 */
class HangulInputTest {
    private final List<Boolean> changes = new ArrayList<>();
    private final HangulInput input = new HangulInput(changes::add);
    private final Recorder out = new Recorder();
    private final HangulInput.Composition comp = input.open(out);

    /** 받은 글자를 적어 둔다: 확정된 글자는 이어 붙이고, 조합 중 글자는 마지막 것만 */
    static class Recorder implements HangulInput.Output {
        final StringBuilder committed = new StringBuilder();
        String preedit = "";
        boolean acceptsText = true, sameField = true, newField;
        @Override public boolean acceptsText() { return acceptsText; }
        @Override public boolean sameField() {
            if (!newField) return sameField;
            newField = false;
            return false;
        }
        /** 새로 생긴 입력란의 글, 흘렸다고 알린 글자들 */
        String field = "", sent = "";
        @Override public void commit(String text) { committed.append(text); }
        @Override public void preedit(String composing) { preedit = composing; }
        @Override public void sentLatin(String typed) { sent = typed; }
        @Override public boolean eraseLatin(String typed) {
            if (!typed.equals(field)) return false;
            field = "";
            return true;
        }
    }

    /** qwerty 키를 차례로 누른다 (누름만, 대문자는 Shift) */
    private void type(String keys) {
        for (char k : keys.toCharArray()) {
            HangulInput.Key key = HangulInput.Key.letter(Character.toLowerCase(k));
            comp.key(Character.isUpperCase(k) ? key.shift() : key);
        }
    }

    @Test
    void 한글_모드에서_친_글자가_음절로_확정되어_나간다() {
        input.setHangul(true);
        type("dkssud");
        assertEquals("안", out.committed.toString());
        assertEquals("녕", out.preedit);
    }

    @Test
    void Shift_와_함께_친_자음은_된소리가_된다() {
        input.setHangul(true);
        type("RkTl");
        assertEquals("까", out.committed.toString());
        assertEquals("씨", out.preedit);
    }

    @Test
    void 영문_모드에서는_글자를_먹지_않는다() {
        assertFalse(comp.key(HangulInput.Key.letter('d')));
        assertEquals("", out.committed.toString());
    }

    @Test
    void Ctrl_Space_를_누르면_조합_중_글자를_확정하고_한영이_바뀐다() {
        input.setHangul(true);
        type("dk");
        assertTrue(comp.key(HangulInput.Key.SPACE.ctrl()));
        assertEquals("아", out.committed.toString());
        assertEquals("", out.preedit);
        assertFalse(input.isHangul());
        assertEquals(List.of(true, false), changes);
    }

    @Test
    void Ctrl_Space_를_떼거나_누른_채_반복돼도_먹기만_하고_바꾸지_않는다() {
        assertTrue(comp.key(HangulInput.Key.SPACE.ctrl().up()));
        assertTrue(comp.key(HangulInput.Key.SPACE.ctrl().repeat(1)));
        assertFalse(input.isHangul());
        assertEquals(List.of(), changes);
    }

    /** 키 이름 → 그 수식키를 붙인 d */
    private static HangulInput.Key dWith(String mod) {
        HangulInput.Key d = HangulInput.Key.letter('d');
        switch (mod) {
            case "ctrl": return d.ctrl();
            case "alt": return d.alt();
            case "meta": return d.meta();
            case "ctrlLatched": return d.ctrlLatched();
            case "altLatched": return d.altLatched();
            default: throw new IllegalArgumentException(mod);
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"ctrl", "alt", "meta", "ctrlLatched", "altLatched"})
    void 수식키를_누르거나_래치해_둔_글자는_조합하지_않고_흘린다(String mod) {
        input.setHangul(true);
        assertFalse(comp.key(dWith(mod)));
        assertEquals("", out.committed.toString());
        assertEquals("", out.preedit);
    }

    @Test
    void 다른_키를_누르면_조합_중_글자를_확정하고_그_키는_흘린다() {
        input.setHangul(true);
        type("dk");
        assertFalse(comp.key(HangulInput.Key.OTHER));
        assertEquals("아", out.committed.toString());
        assertEquals("", out.preedit);
    }

    @Test
    void 수식키만_누르거나_키를_뗄_때는_조합이_이어진다() {
        input.setHangul(true);
        type("dk");
        assertFalse(comp.key(HangulInput.Key.MODIFIER));
        assertFalse(comp.key(HangulInput.Key.OTHER.up()));
        assertTrue(comp.isComposing());
        type("s");
        assertEquals("", out.committed.toString());
        assertEquals("안", out.preedit);
    }

    @Test
    void 조합_중_DEL_은_자모_하나만_지우고_먹는다() {
        input.setHangul(true);
        type("dks");
        assertTrue(comp.key(HangulInput.Key.DEL));
        assertEquals("아", out.preedit);
        assertTrue(comp.key(HangulInput.Key.DEL.up()));
        assertEquals("", out.committed.toString());
    }

    @Test
    void 조합_중이_아니면_DEL_은_흘린다() {
        input.setHangul(true);
        assertFalse(comp.key(HangulInput.Key.DEL));
    }

    @Test
    void Ctrl_DEL_은_조합을_확정하고_흘린다() {
        input.setHangul(true);
        type("dk");
        assertFalse(comp.key(HangulInput.Key.DEL.ctrl()));
        assertEquals("아", out.committed.toString());
    }

    @Test
    void 한영이_바뀌면_다른_곳에서_조합_중이던_글자도_확정된다() {
        Recorder other = new Recorder();
        HangulInput.Composition otherComp = input.open(other);
        input.setHangul(true);
        otherComp.key(HangulInput.Key.letter('r'));
        input.toggle();   // 폰 덱 한/영 타일
        assertEquals("ㄱ", other.committed.toString());
        assertEquals("", other.preedit);
    }

    @Test
    void 글자를_받을_입력란이_없으면_글자를_그대로_흘린다() {
        input.setHangul(true);
        type("dk");
        out.acceptsText = false;
        assertFalse(comp.key(HangulInput.Key.letter('s')));
        assertEquals("아", out.committed.toString());
    }

    @Test
    void 입력란이_바뀌었으면_조합_중이던_글자는_버리고_새로_조합한다() {
        input.setHangul(true);
        type("dk");
        out.sameField = false;   // 데스크탑 deck-ime 가 이전 입력란에서 이미 확정했다
        assertTrue(comp.key(HangulInput.Key.letter('r')));
        assertEquals("", out.committed.toString());
        assertEquals("ㄱ", out.preedit);
    }

    @Test
    void 한영_바꾸기_키는_설정을_따르고_auto_는_폰_언어로() {
        assertEquals(HangulInput.ToggleKey.CTRL_SPACE, HangulInput.ToggleKey.of("auto", "ko"));
        assertEquals(HangulInput.ToggleKey.LANG_KEY, HangulInput.ToggleKey.of("auto", "en"));
        assertEquals(HangulInput.ToggleKey.OFF, HangulInput.ToggleKey.of("off", "ko"));
        HangulInput.Key ctrlSpace = HangulInput.Key.SPACE.ctrl(), shiftSpace = HangulInput.Key.SPACE.shift();
        try {
            HangulInput.setToggleKey(HangulInput.ToggleKey.SHIFT_SPACE);
            assertTrue(shiftSpace.isToggle());
            assertFalse(ctrlSpace.isToggle(), "Ctrl+Space 는 터미널로");
            assertTrue(HangulInput.Key.LANG.isToggle(), "한/영 키는 늘");
            HangulInput.setToggleKey(HangulInput.ToggleKey.OFF);
            assertFalse(HangulInput.Key.LANG.isToggle());
            assertFalse(ctrlSpace.isToggle());
        } finally {
            HangulInput.setToggleKey(HangulInput.ToggleKey.CTRL_SPACE);
        }
        assertTrue(ctrlSpace.isToggle());
        assertFalse(shiftSpace.isToggle());
    }

    @Test
    void 수식키_조합_다음_글자_하나는_한글_모드에서도_영문으로_흘린다() {
        input.setHangul(true);
        HangulInput.Key ctrlB = HangulInput.Key.letter('b').ctrl();
        assertFalse(comp.key(ctrlB));
        assertFalse(comp.key(ctrlB.up()));
        assertFalse(comp.key(HangulInput.Key.MODIFIER.up()), "Ctrl 을 뗀 것은 접두키 뒤 상태를 바꾸지 않는다");
        assertFalse(comp.key(HangulInput.Key.letter('q')), "herdr 접두키 다음 q 는 ㅂ 이 아니라 q 로");
        comp.key(HangulInput.Key.letter('q').up());
        type("gks");
        assertEquals("", out.committed.toString());
        assertEquals("한", out.preedit, "그다음부터는 다시 한글");
    }

    @Test
    void 래치해_둔_Ctrl_B_다음도_한_글자는_영문() {
        input.setHangul(true);
        assertFalse(comp.key(HangulInput.Key.letter('b').ctrlLatched()));
        assertFalse(comp.key(HangulInput.Key.letter('d')));
        type("r");
        assertEquals("ㄱ", out.preedit);
    }

    @Test
    void 접두키_다음_글자가_아닌_키를_치면_영문_한_글자는_없어진다() {
        input.setHangul(true);
        comp.key(HangulInput.Key.letter('b').ctrl());
        comp.key(HangulInput.Key.OTHER);
        type("r");
        assertEquals("ㄱ", out.preedit);
    }

    @Test
    void 조합_중에_수식키_조합을_치면_조합을_확정한다() {
        input.setHangul(true);
        type("gk");
        assertFalse(comp.key(HangulInput.Key.letter('b').ctrl()));
        assertEquals("하", out.committed.toString());
        assertEquals("", out.preedit);
    }

    @Test
    void 영문으로_흘린_글자의_반복과_뗌도_흘린다() {
        input.setHangul(true);
        comp.key(HangulInput.Key.letter('b').ctrl());
        assertFalse(comp.key(HangulInput.Key.letter('q')));
        assertFalse(comp.key(HangulInput.Key.letter('q').repeat(1)), "누른 채 반복도 q");
        assertFalse(comp.key(HangulInput.Key.letter('q').up()), "뗌을 먹으면 데스크탑에서 q 가 눌린 채 남는다");
        type("q");
        assertEquals("ㅂ", out.preedit, "뗀 뒤에는 다시 한글");
    }

    /** 앱 메뉴처럼 글자를 받고서야 입력란에 포커스를 주는 화면 (F-171) */
    private void fieldAppearsWith(String text) { out.acceptsText = true; out.newField = true; out.field = text; }

    @Test
    void 친_글자로_생긴_입력란에서는_첫_글자부터_한글이다() {
        input.setHangul(true);
        out.acceptsText = false;
        assertFalse(comp.key(HangulInput.Key.letter('r')), "입력란이 없으면 키 그대로");
        assertEquals("r", out.sent);
        assertFalse(comp.takeBack(), "아직 입력란이 없다");
        fieldAppearsWith("r");
        type("k");
        assertEquals("", out.field, "영문 r 은 지운다");
        type("sk");
        assertEquals("가", out.committed.toString());
        assertEquals("나", out.preedit);
    }

    @Test
    void 다음_키를_치지_않아도_바꾸고_그_조합을_이어_간다() {
        input.setHangul(true);
        out.acceptsText = false;
        type("Rks");
        fieldAppearsWith("Rks");
        assertTrue(comp.takeBack());
        assertEquals("깐", out.preedit);
        type("k");
        assertEquals("까", out.committed.toString());
        assertEquals("나", out.preedit);
    }

    @Test
    void 입력란의_글이_친_글자와_다르면_건드리지_않는다() {
        input.setHangul(true);
        out.acceptsText = false;
        type("r");
        fieldAppearsWith("later");
        type("k");
        assertEquals("later", out.field);
        assertEquals("ㅏ", out.preedit);
        assertEquals("", out.sent, "잊었다고 알린다");
        out.field = "r";
        assertTrue(comp.takeBack());
        assertEquals("r", out.field, "잊은 뒤에는 바꾸지 않는다");
    }

    @Test
    void 다른_키나_한영_전환이나_조합_비우기_뒤에는_앞의_영문을_잊는다() {
        input.setHangul(true);
        out.acceptsText = false;
        List<Runnable> breaks = List.of(() -> comp.key(HangulInput.Key.OTHER), () -> comp.key(HangulInput.Key.letter('a').ctrl()),
                comp::flush, comp::discard, input::toggle);
        for (Runnable b : breaks) {
            type("r");
            assertEquals("r", out.sent);
            b.run();
            assertEquals("", out.sent);
        }
        type("r");
        assertEquals("", out.sent, "영문 모드에서 친 글자는 세지 않는다");
    }

    @Test
    void 입력란이_없는_화면에서_길게_치면_더_세지_않는다() {
        input.setHangul(true);
        out.acceptsText = false;
        type("abcdefgh");
        assertEquals("abcdefgh", out.sent);
        type("i");
        assertEquals("", out.sent);
    }

    @Test
    void Ctrl_B_가_아닌_Ctrl_조합_다음은_그대로_한글() {
        input.setHangul(true);
        comp.key(HangulInput.Key.letter('v').ctrl());
        type("r");
        assertEquals("ㄱ", out.preedit, "Ctrl+V 로 붙여 넣은 뒤 첫 자모가 영문으로 나가면 안 된다");
    }
}
