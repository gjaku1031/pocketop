package io.github.gjaku1031.pocketop.search;

import io.github.gjaku1031.pocketop.favourite.Shortcut;

import java.util.List;
import java.util.Set;

/** 검색창을 여닫는 키가 될 수 있는 것 (#160). 안드로이드 클래스를 쓰지 않는다 (단위 시험) */
public final class SearchKey {
    private SearchKey() { }

    public static final String DEFAULT = "Meta+Space";
    /** 폰에서 먼저 보이는 것. 다른 것은 적어서 고른다 */
    public static final List<String> OFFERED = List.of(DEFAULT, "Alt+Space", "Ctrl+Alt+Space", "F12");
    /** 입력 잡기와 모니터 앱 전환이 쥔 키 ({@code KeyRoute}) */
    private static final Set<String> TAKEN = Set.of("Ctrl+Shift+Alt+Q", "Ctrl+Shift+Alt+K", "Ctrl+Shift+Alt+M");

    /** 저장할 글. 여는 키로 쓸 수 없으면 null: 글자만이면 글을 칠 수 없게 되고, Pocketop 이 이미 쓰는 키는 거기까지 오지 않는다 */
    public static String read(String typed) {
        Shortcut s = Shortcut.parse(typed);
        return s == null || !s.command() || TAKEN.contains(s.text()) ? null : s.text();
    }
}
