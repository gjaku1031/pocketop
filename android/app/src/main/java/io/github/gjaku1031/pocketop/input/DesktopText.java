package io.github.gjaku1031.pocketop.input;

import java.util.Set;

/** 데스크탑 내보낼 곳: 게스트 pocketop-ime (조합 중 = preedit, 완성 = commit, ADR-0008) */
public final class DesktopText implements HangulInput.Output {
    /** 게스트 pocketop-ime 에 닿는 길 */
    public interface Guest {
        /**
         * pocketop-ime 가 실행 폴더에 두는 표시의 번호를 읽는다 (입력란·앱 메뉴가 바뀌었는지 가른다).
         *
         * @param name 표시 파일 이름 ({@code pocketop-ime.active}·{@code pocketop-ime.menu})
         * @return 번호, 없으면 ""
         */
        String mark(String name);
        /**
         * 완성된 글을 넣는다.
         *
         * @param text 넣을 글
         */
        void commit(String text);
        /**
         * 조합 중인 글을 보인다 (빈 글이면 지운다).
         *
         * @param composing 조합 중인 글
         */
        void preedit(String composing);
        /** 앱 메뉴의 검색칸에 포커스를 달라고 한다. pocketop-ime 는 그 칸이 생길 때까지 뒤의 글자를 쥔다 */
        void searchMenu();
    }

    private final Guest guest;
    /** 데스크탑으로 내보내는 조합 */
    public final HangulInput.Composition composition;
    /** 마지막으로 조합한 입력란의 pocketop-ime 활성화 번호 */
    private String seq = "";
    /** 검색칸을 청하고 이어서 조합하고 있는 앱 메뉴의 번호 (없으면 "") */
    private String asked = "";
    /**
     * 무엇이든 친 앱 메뉴의 번호. 여기서는 검색칸을 청하지 않는다: 검색칸의 단축키(Ctrl+F)는 있던 글을 모두 골라 다음 글자가 지우게 한다
     */
    private String touched = "";

    /** 리눅스 키 번호 */
    private static final Set<Integer> MODIFIERS = Set.of(29, 42, 54, 56, 58, 97, 100, 125, 126);
    /** 포커스나 선택만 옮기고 글을 넣지 않는 키: Tab, 화살표, Home·End·PageUp·PageDown */
    private static final Set<Integer> MOVES = Set.of(15, 103, 105, 106, 108, 102, 104, 107, 109);

    /**
     * 데스크탑으로 내보낼 곳을 만든다.
     *
     * @param hangul 한글 입력 (조합 상태를 쥔다)
     * @param guest  게스트 pocketop-ime 에 닿는 길
     */
    public DesktopText(HangulInput hangul, Guest guest) {
        this.guest = guest;
        composition = hangul.open(this);
    }

    private String field() { return guest.mark("pocketop-ime.active"); }
    private String menu() { return guest.mark("pocketop-ime.menu"); }

    /**
     * 데스크탑에 키를 그대로 눌렀다: 글을 넣는 키면 앱 메뉴의 검색칸을 청할지 본다.
     *
     * @param scan 리눅스 키 번호 (수식키·움직이는 키는 보지 않는다)
     */
    public void pressed(int scan) {
        if (MODIFIERS.contains(scan)) return;
        asked = "";
        if (!MOVES.contains(scan)) touched = menu();
    }

    /** 데스크탑을 마우스로 눌렀다 */
    public void clicked() {
        asked = "";
        touched = menu();
    }

    @Override public void commit(String text) { guest.commit(text); }
    @Override public void preedit(String composing) { guest.preedit(composing); }

    /**
     * 글자는 입력란에 포커스가 있을 때만 조합해서 pocketop-ime 로 (없으면 키 그대로).
     * KDE 의 앱 메뉴는 첫 글자를 키로 받고서야 검색칸에 포커스를 준다: 막 열린 메뉴도 입력란으로 친다 (F-171, UPSTREAM.md U-72)
     */
    @Override public boolean acceptsText() {
        if (!field().isEmpty()) return true;
        String menu = menu();
        return !menu.isEmpty() && (menu.equals(asked) || !menu.equals(touched));
    }

    /** 입력란이 바뀌었으면 조합 중이던 글자는 원래 입력란에서 이미 확정됐다 (pocketop-ime 의 preedit commit 값) */
    @Override public boolean sameField() {
        String menu = menu(), before = seq;
        seq = field();
        if (!menu.isEmpty() && menu.equals(asked)) return true;
        asked = "";
        if (menu.isEmpty() || menu.equals(touched)) return seq.equals(before);
        // 지금 포커스가 있어도 청한다: 메뉴는 열리면서 검색칸에 포커스를 잠깐 주었다 거둔다
        // 앞 창에서 조합하던 글자는 그 창에서 이미 확정됐다 (⌘ 만 눌러 열면 조합이 남아 있다). 검색칸을 청하는 길이 확정해 보내기 전에 버린다
        composition.discard();
        guest.searchMenu();
        asked = touched = menu;
        return false;
    }
}
