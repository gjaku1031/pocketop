package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.input.HangulInput;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 데스크탑에서 친 한글이 입력란·앱 메뉴·그 밖의 화면에서 가는 길 (F-171) */
class DesktopTextTest {
    private static final String FIELD = "pocketop-ime.active", MENU = "pocketop-ime.menu";

    /** pocketop-ime 의 표시와, 게스트로 보낸 것 */
    private final Map<String, String> marks = new HashMap<>();
    private final List<String> sent = new ArrayList<>();
    private final HangulInput hangul = new HangulInput(on -> { });
    private final DesktopText out = new DesktopText(hangul, new DesktopText.Guest() {
        @Override public String mark(String name) { return marks.getOrDefault(name, ""); }
        @Override public void commit(String t) { sent.add("C" + t); }
        @Override public void preedit(String t) { sent.add("P" + t); }
        /** 앱은 단축키를 보내기 전에 조합을 확정한다 (DesktopApp.strike) */
        @Override public void searchMenu() {
            sent.add("검색칸");
            flushText();
        }
    });
    private final HangulInput.Composition text = out.composition;

    private void flushText() { text.flush(); }

    @BeforeEach
    void korean() { hangul.setHangul(true); }

    /** 글자를 치고, 키 그대로 흘린 것을 돌려준다 */
    private String type(String keys) {
        StringBuilder raw = new StringBuilder();
        for (char c : keys.toCharArray()) if (!text.key(HangulInput.Key.letter(c))) raw.append(c);
        return raw.toString();
    }

    @Test
    void 막_열린_앱_메뉴에서는_검색칸을_한_번_청하고_첫_글자부터_한글이다() {
        marks.put(MENU, "1");
        assertEquals("", type("r"));
        marks.put(FIELD, "7");
        assertEquals("", type("ks"));
        assertEquals(List.of("검색칸", "Pㄱ", "P가", "P간"), sent);
    }

    @Test
    void 조합하던_채로_연_메뉴에_앞_창의_글자를_넣지_않는다() {
        marks.put(FIELD, "7");
        type("sk");
        text.key(HangulInput.Key.MODIFIER.meta());   // ⌘ 만 눌러 연다: 수식키는 조합을 확정하지 않는다
        marks.remove(FIELD);
        marks.put(MENU, "1");
        sent.clear();
        type("rk");
        assertEquals(List.of("검색칸", "Pㄱ", "P가"), sent);
    }

    @Test
    void 검색칸이_생기기_전에_빨리_쳐도_한_번만_청한다() {
        marks.put(MENU, "1");
        assertEquals("", type("rk"));
        assertEquals(List.of("검색칸", "Pㄱ", "P가"), sent);
    }

    @Test
    void 다시_연_메뉴에서는_다시_청한다() {
        marks.put(MENU, "1");
        type("r");
        text.flush();
        marks.put(MENU, "2");
        sent.clear();
        type("r");
        assertEquals(List.of("검색칸", "Pㄱ"), sent);
    }

    private static final int KEY_A = 30, ARROW_DOWN = 108, TAB = 15;

    @Test
    void 글이_들었을_수_있는_메뉴에서는_검색칸을_청하지_않는다() {
        marks.put(MENU, "1");
        out.pressed(KEY_A);
        assertEquals("r", type("r"), "영문을 친 뒤 Tab 으로 떠났다: 검색칸을 청하면 그 글이 지워진다");
        marks.put(MENU, "2");
        out.clicked();
        assertEquals("r", type("r"), "마우스로 눌렀다");
        marks.put(MENU, "3");
        type("r");
        marks.put(FIELD, "7");
        type("k");
        marks.remove(FIELD);
        sent.clear();
        out.pressed(TAB);
        assertEquals("r", type("r"), "한글을 친 뒤 Tab 으로 떠났다");
        assertEquals(List.of("C가", "P"), sent);
    }

    @Test
    void 화살표로_둘러본_메뉴에서는_검색칸을_청한다() {
        marks.put(MENU, "1");
        out.pressed(ARROW_DOWN);
        assertEquals("", type("r"));
        assertEquals(List.of("검색칸", "Pㄱ"), sent);
    }

    @Test
    void 메뉴가_아니고_입력란도_없으면_키_그대로_간다() {
        assertEquals("rk", type("rk"));
        assertEquals(List.of(), sent);
    }

    @Test
    void 메뉴가_열리며_잠깐_준_포커스는_믿지_않고_청한다() {
        marks.put(FIELD, "7");
        marks.put(MENU, "1");
        type("r");
        marks.remove(FIELD);
        type("k");
        marks.put(FIELD, "8");
        type("s");
        assertEquals(List.of("검색칸", "Pㄱ", "P가", "P간"), sent);
    }

    @Test
    void 쌍자음의_Shift_는_조합을_끊지_않는다() {
        marks.put(MENU, "1");
        type("r");
        out.pressed(42);
        type("k");
        assertEquals(List.of("검색칸", "Pㄱ", "P가"), sent);
    }

    @Test
    void 영문_모드와_단축키는_메뉴에서도_키_그대로다() {
        marks.put(MENU, "1");
        assertFalse(text.key(HangulInput.Key.letter('s').alt()));
        hangul.setHangul(false);
        assertEquals("r", type("r"));
        assertEquals(List.of(), sent);
    }

    @Test
    void 프로그램의_메뉴에서_친_글자는_돌아온_입력란의_글을_건드리지_않는다() {
        marks.put(FIELD, "7");
        text.key(HangulInput.Key.letter('f').alt());   // 파일 메뉴
        marks.remove(FIELD);
        assertEquals("s", type("s"), "저장");
        marks.put(FIELD, "8");
        assertEquals(List.of(), sent);
        type("k");
        assertEquals(List.of("Pㅏ"), sent);
    }

    @Test
    void 입력란이_바뀌면_조합_중이던_글자를_잇지_않는다() {
        marks.put(FIELD, "7");
        type("r");
        marks.put(FIELD, "8");
        type("k");
        assertEquals(List.of("Pㄱ", "Pㅏ"), sent);
        assertTrue(text.isComposing());
    }
}
