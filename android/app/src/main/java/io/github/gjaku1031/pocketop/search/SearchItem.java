package io.github.gjaku1031.pocketop.search;

/**
 * 검색창의 한 줄 (#160).
 * @param id    고르면 할 일을 가르는 글. 뜻은 {@link SearchModel.Source} 를 채우는 쪽이 정한다
 * @param sub   제목 옆의 흐린 글 (없으면 빈 글). 열린 창은 앱 이름이고 이것으로도 찾는다
 * @param words 제목 말고도 찾을 말들 (보이지 않는다)
 */
public record SearchItem(Kind kind, String id, String title, String sub, String words) {
    public enum Kind { CALC, APP, ACTION, WINDOW, CLIP }

    /** 클립보드의 글과 계산, 창의 제목은 남이 볼 곳(로그, 예외)에 나가지 않는다 */
    @Override public String toString() { return kind + (kind == Kind.APP || kind == Kind.ACTION ? " " + id : ""); }
}
