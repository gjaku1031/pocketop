package io.github.gjaku1031.pocketop.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.search.SearchItem.Kind;
import io.github.gjaku1031.pocketop.search.SearchModel.Key;
import io.github.gjaku1031.pocketop.search.SearchModel.Reply;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 검색창의 규칙 (#160) */
class SearchModelTest {
    private static SearchItem app(String name, String words) { return new SearchItem(Kind.APP, name, name, "", words); }

    private final List<SearchItem> items = new ArrayList<>(List.of(
            new SearchItem(Kind.ACTION, SearchModel.CLIPS, "클립보드 기록", "", "clipboard"),
            new SearchItem(Kind.ACTION, "pc:1", "스트리밍 열기: 거실 PC", "", "streaming moonlight"),
            app("Google Chrome", "google chrome"), app("크롬 원격", ""), app("Kate", "org kde kate"), app("KCalc", "")));
    private final List<String> did = new ArrayList<>();
    private boolean calc = true;
    private final SearchModel m = new SearchModel(new SearchModel.Source() {
        @Override public List<SearchItem> items() { return items; }
        @Override public boolean calc() { return calc; }
        @Override public List<SearchItem> clips() { return List.of(new SearchItem(Kind.CLIP, "clip:2", "한 줄", "", "한 줄\n둘째 줄 secret"), new SearchItem(Kind.CLIP, "clip:1", "다른 글", "", "다른 글")); }
        @Override public void run(SearchItem it) { did.add(it.id()); }
        @Override public String calcHint() { return ""; }
    });
    { m.open(); }

    private List<String> titles() { return m.rows().stream().map(SearchItem::title).toList(); }
    private void press(String latin) { for (char c : latin.toCharArray()) { m.pressed(c); m.type("" + c); } }

    @Test void 아무것도_치지_않으면_할_일을_보인다() {
        assertEquals(List.of("클립보드 기록", "스트리밍 열기: 거실 PC"), titles());
    }

    @Test void 앞에서_맞는_것이_먼저다() {
        press("ka");
        assertEquals("Kate", titles().get(0));
        m.open();
        press("chrome");
        assertEquals(List.of("Google Chrome"), titles());
    }

    @Test void 한영을_바꾸지_않고_쳐도_찾는다() {
        press("zmfha");
        assertEquals(List.of("크롬 원격"), titles());
        m.open();
        // 한글로 된 채 chrome 을 쳤다: 보이는 글은 조합된 한글이고 자판은 그대로다
        for (char c : "chrome".toCharArray()) m.pressed(c);
        m.type("촏ㅡ");
        m.compose("ㄷ");
        assertEquals(List.of("Google Chrome"), titles());
    }

    @Test void 첫소리로도_찾는다() {
        m.type("ㅅㅌㄹㅁ");
        assertEquals(List.of("스트리밍 열기: 거실 PC"), titles());
    }

    @Test void 한글을_지운_뒤에는_보이는_글로만_찾는다() {
        for (char c : "zmfhak".toCharArray()) m.pressed(c);
        m.type("크롬");
        m.type("ㅏ");
        m.key(Key.BACKSPACE, true);
        assertEquals("크롬", m.text());
        assertEquals(List.of("크롬 원격"), titles());
        m.key(Key.BACKSPACE_WORD, true);
        press("kate");
        assertEquals(List.of("Kate"), titles(), "다 지웠으면 자판을 다시 믿는다");
    }

    @Test void 계산의_답이_맨_위고_끄면_없다() {
        press("6*7");
        assertEquals("= 42", titles().get(0));
        assertEquals(Reply.CLOSE, m.key(Key.ENTER, true));
        assertEquals(List.of("42"), did);
        calc = false;
        m.refresh();
        assertEquals(List.of(), titles());
        assertEquals(Reply.NONE, m.key(Key.ENTER, true));
    }

    @Test void 클립보드_기록은_골라_들어가야_보이고_Esc_로_나온다() {
        press("secret");
        assertEquals(List.of(), titles(), "앱을 찾다가 복사한 글이 펼쳐지지 않는다");
        m.open();
        assertEquals(Reply.CHANGED, m.key(Key.ENTER, true));
        assertTrue(m.inClips());
        press("secret");
        assertEquals(List.of("한 줄"), titles());
        assertEquals(Reply.CHANGED, m.key(Key.ESC, true));
        assertFalse(m.inClips());
        assertEquals(Reply.CLOSE, m.key(Key.ESC, true));
    }

    @Test void 누르고_있으면_끝에서_서고_새로_누르면_돈다() {
        m.key(Key.DOWN, true);
        assertEquals(Reply.NONE, m.key(Key.DOWN, false));
        assertEquals(1, m.at());
        m.key(Key.DOWN, true);
        assertEquals(0, m.at());
        assertEquals(Reply.NONE, m.key(Key.ENTER, false), "여는 Enter 를 누르고 있다고 고르지 않는다");
    }

    @Test void 앱_목록이_늦게_와도_고른_줄은_그대로다() {
        press("k");
        m.key(Key.DOWN, true);
        String was = m.rows().get(m.at()).id();
        items.add(2, app("KAlarm", ""));
        m.refresh();
        assertEquals(was, m.rows().get(m.at()).id());
    }

    private static SearchItem window(String id, String title, String app) { return new SearchItem(Kind.WINDOW, id, title, app, ""); }

    @Test void 열린_창은_제목과_앱_이름으로_찾고_최근_차례를_지킨다() {
        items.addAll(List.of(window("w3", "장보기 목록", "Kate"), window("w2", "보고서", "크롬"), window("w1", "kate 설명서", "크롬")));
        m.refresh();
        assertEquals(List.of("클립보드 기록", "스트리밍 열기: 거실 PC", "장보기 목록", "보고서", "kate 설명서"), titles(), "치지 않으면 할 일 아래에 창");
        press("kate");
        assertEquals(List.of("Kate", "장보기 목록", "kate 설명서"), titles());
        m.open();
        m.type("ㅋㄹ");
        assertEquals(List.of("클립보드 기록", "크롬 원격", "보고서", "kate 설명서"), titles());
        m.open();
        m.type("장보기");
        m.key(Key.ENTER, true);
        assertEquals(List.of("w3"), did);
    }

    @Test void 창의_제목은_로그로_나가지_않는다() {
        assertEquals("WINDOW", window("w1", "비밀 문서", "Kate").toString());
    }

    @Test void 친_글은_로그로_나가지_않는다() {
        press("secret");
        assertFalse((m + " " + new SearchItem(Kind.CLIP, "clip:1", "내 글", "", "내 글")).matches(".*(secret|내 글).*"));
    }
}
