package io.github.gjaku1031.pocketop.search;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 검색창의 규칙 (#160, ADR-0061): 친 글, 보일 줄들, 고른 자리. 그리는 것은 {@link SearchBox}, 찾을 것과 고른 뒤의 일은 {@link Source}.
 * <p>
 * 클립보드 기록은 다른 것과 섞어 찾지 않는다: 앱 이름을 치다가 복사해 둔 글이 모니터에 펼쳐지면 안 된다. '클립보드 기록' 을 골라 들어간다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class SearchModel {
    /** 한 번에 보이는 줄 */
    public static final int ROWS = 8;
    private static final int MAX_TYPED = 200, MAX_FOUND = 50;

    /** 무엇을 찾을지와 고르면 할 일 */
    public interface Source {
        /** 앱 동작, 앱, 열린 창(최근에 쓴 것부터). 설정에서 끈 것은 빠져 있다. 똑같이 맞으면 이 차례로 보인다 */
        List<SearchItem> items();
        /** 계산도 한다 */
        boolean calc();
        /** 담긴 클립보드 글과, 지우는 줄 */
        List<SearchItem> clips();
        /** 골랐다. 클립보드 기록으로 들어가는 줄은 {@link #CLIPS} 라 여기 오지 않는다 */
        void run(SearchItem it);
        /** 계산의 답 옆에 보일 글 */
        String calcHint();
    }

    /** 이 id 의 줄을 고르면 클립보드 기록으로 들어간다 */
    public static final String CLIPS = "clips";

    /** 키 하나가 한 일 */
    public enum Reply { NONE, CHANGED, CLOSE }

    public enum Key { UP, DOWN, PAGE_UP, PAGE_DOWN, ENTER, ESC, BACKSPACE, BACKSPACE_WORD }

    private final Source source;
    /** 보이는 글과, 같은 것을 영문 자판 그대로 친 글 */
    private final StringBuilder shown = new StringBuilder(), raw = new StringBuilder();
    private String composing = "";
    /** raw 가 친 것과 맞다. 한글을 지우면 자판 몇 번을 지운 것인지 몰라 어긋나고, 다 지우면 다시 맞다 */
    private boolean rawKnown = true;
    private boolean inClips;
    private List<SearchItem> rows = List.of();
    private int at;

    public SearchModel(Source source) { this.source = source; }

    /** 새로 열었다 */
    public void open() {
        inClips = false;
        wipe();
        find();
    }

    private void wipe() {
        shown.setLength(0);
        raw.setLength(0);
        composing = "";
        rawKnown = true;
    }

    public String text() { return shown + composing; }
    public List<SearchItem> rows() { return rows; }
    public int at() { return at; }
    public boolean inClips() { return inClips; }

    /** 보이는 첫 줄 */
    public int first() { return Math.max(0, Math.min(at - ROWS / 2, rows.size() - ROWS)); }

    /** 확정된 글자 */
    public void type(String text) {
        if (shown.length() + text.length() > MAX_TYPED) return;
        shown.append(text);
        changed();
    }

    /** 조합 중인 글자 ("" = 끝) */
    public void compose(String text) {
        if (composing.equals(text)) return;
        composing = text;
        changed();
    }

    /** 친 자판의 글자 하나. {@link #type}·{@link #compose} 보다 먼저 알린다 */
    public void pressed(char latin) { if (raw.length() < MAX_TYPED) raw.append(latin); }

    /** 조합 중인 글자에서 자모 하나를 지웠다. {@link #compose} 뒤에 부른다 */
    public void unpressed() {
        rawKnown = text().isEmpty();
        raw.setLength(0);
        changed();
    }

    /** 찾을 것이 달라졌다 (앱 목록이 왔다): 고른 줄은 그대로 둔다 */
    public void refresh() {
        SearchItem was = at < rows.size() ? rows.get(at) : null;
        find();
        for (int i = 0; was != null && i < rows.size(); i++)
            if (rows.get(i).kind() == was.kind() && rows.get(i).id().equals(was.id())) at = i;
    }

    /** @param first 반복이 아닌 첫 누름 */
    public Reply key(Key k, boolean first) {
        switch (k) {
            case UP: return move(-1, first);
            case DOWN: return move(1, first);
            case PAGE_UP: return jump(-ROWS);
            case PAGE_DOWN: return jump(ROWS);
            case ENTER: return first ? choose(at) : Reply.NONE;
            case ESC:
                if (!first) return Reply.NONE;
                if (!inClips) return Reply.CLOSE;
                open();
                return Reply.CHANGED;
            case BACKSPACE: case BACKSPACE_WORD:
                if (shown.length() == 0) return Reply.NONE;
                cut(k == Key.BACKSPACE_WORD);
                changed();
                return Reply.CHANGED;
            default: return Reply.NONE;
        }
    }

    /** 끝에서 처음으로 도는 것은 새로 눌렀을 때만: 누르고 있으면 끝에서 선다 */
    private Reply move(int by, boolean first) {
        if (rows.isEmpty()) return Reply.NONE;
        int to = at + by;
        if (to < 0 || to >= rows.size()) {
            if (!first) return Reply.NONE;
            to = to < 0 ? rows.size() - 1 : 0;
        }
        at = to;
        return Reply.CHANGED;
    }

    private Reply jump(int by) {
        if (rows.isEmpty()) return Reply.NONE;
        at = Math.max(0, Math.min(rows.size() - 1, at + by));
        return Reply.CHANGED;
    }

    private void cut(boolean word) {
        int to = shown.length() - 1;
        if (word) {
            while (to > 0 && shown.charAt(to) == ' ') to--;
            while (to > 0 && shown.charAt(to - 1) != ' ') to--;
        }
        shown.setLength(to);
        rawKnown = latin(shown);
        raw.setLength(0);
        if (rawKnown) raw.append(shown);
    }

    private static boolean latin(CharSequence s) { return s.chars().allMatch(c -> c < 0x80); }

    /** 그 줄을 골랐다 (Enter, 마우스) */
    public Reply choose(int row) {
        if (row < 0 || row >= rows.size()) return Reply.NONE;
        SearchItem it = rows.get(row);
        if (it.kind() == SearchItem.Kind.ACTION && it.id().equals(CLIPS)) {
            inClips = true;
            wipe();
            find();
            return Reply.CHANGED;
        }
        source.run(it);
        return Reply.CLOSE;
    }

    private void changed() {
        find();
        at = 0;
    }

    private void find() {
        String typed = text();
        List<SearchItem> out = new ArrayList<>();
        if (inClips) {
            String q = SearchText.plain(typed);
            for (SearchItem it : source.clips()) if (q.isEmpty() || SearchText.plain(it.words()).contains(q)) out.add(it);
        } else if (typed.isBlank()) {
            // 아무것도 치지 않았을 때는 할 수 있는 일과 열린 창을 보인다. 앱은 너무 많다. 창은 늦게 오므로 아래에: 보던 줄이 밀리지 않는다
            for (SearchItem it : source.items()) if (it.kind() != SearchItem.Kind.APP) out.add(it);
        } else {
            String answer = source.calc() ? Calc.of(typed) : null;
            if (answer != null) out.add(new SearchItem(SearchItem.Kind.CALC, answer, "= " + answer, source.calcHint(), ""));
            out.addAll(match(typed));
        }
        rows = out.size() > MAX_FOUND && !inClips ? out.subList(0, MAX_FOUND) : out;
        at = Math.max(0, Math.min(at, rows.size() - 1));
    }

    private List<SearchItem> match(String typed) {
        String q = SearchText.plain(typed), latin = rawKnown ? raw.toString() : "", keys = SearchText.plain(latin), korean = SearchText.plain(SearchText.hangul(latin));
        Map<SearchItem, Integer> scores = new HashMap<>();
        List<SearchItem> found = new ArrayList<>();
        for (SearchItem it : source.items()) {
            int s = Math.max(SearchText.score(q, it), Math.max(SearchText.score(keys, it), SearchText.score(korean, it)));
            if (s == SearchText.NONE) continue;
            if (scores.put(it, s) == null) found.add(it);
        }
        found.sort(Comparator.comparing((SearchItem it) -> -scores.get(it)));
        return found;
    }

    @Override @NotShown("로그") public String toString() { return "SearchModel[" + rows.size() + "줄" + (inClips ? ", 클립보드" : "") + "]"; }
}
