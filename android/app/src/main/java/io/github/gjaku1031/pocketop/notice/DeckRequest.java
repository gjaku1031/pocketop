package io.github.gjaku1031.pocketop.notice;

/**
 * 사람의 답을 기다리는 요청 하나.
 *
 * @param kind  무엇을 묻고 어떻게 답하는지
 * @param key   같은 일의 요청을 하나로 묶는 열쇠 (새 것이 앞의 것을 갈아 끼우고, {@link Notices#withdraw} 로 거둔다). 묶지 않으면 null
 * @param title 한 줄 제목. 지난 알림과 시스템 알림에는 이것만 보인다: 비밀값이나 코드를 적지 않는다
 * @param body  모달에만 보이는 글
 * @param big   크게 보일 코드 ({@link Kind#SHOW}), 입력칸의 안내 ({@link Kind#SECRET}). 없으면 null
 * @param yes   답하는 버튼의 글. null 이면 종류의 기본 글
 * @param no    답하지 않는 버튼의 글. null 이면 종류의 기본 글
 */
public record DeckRequest(Kind kind, String key, String title, String body, String big, String yes, String no) {
    /** 새 종류의 일은 이 가운데 하나로 묻는다. 확장 설치도 {@link #APPROVE} 다 */
    public enum Kind {
        /** 위험한 일의 허용 / 거절. 허용에는 생체 확인이나 화면 잠금이 있어야 한다 (결정 68) */
        APPROVE,
        /** 비밀값 입력. 값은 묻는 쪽에만 간다 (결정 70) */
        SECRET,
        /** 코드를 크게 보인다. 일이 끝나면 묻는 쪽이 거둔다 */
        SHOW,
        /** 하기 / 나중에. 안드로이드의 다른 화면을 여는 정도라 생체 확인이 없다 */
        ACT
    }

    public static DeckRequest approve(String title, String body) { return new DeckRequest(Kind.APPROVE, null, title, body, null, null, null); }
    public static DeckRequest secret(String title, String body, String hint) { return new DeckRequest(Kind.SECRET, null, title, body, hint, null, null); }
    public static DeckRequest show(String key, String title, String body, String code) { return new DeckRequest(Kind.SHOW, key, title, body, code, null, null); }
    public static DeckRequest act(String key, String title, String body, String yes) { return act(key, title, body, yes, null); }
    public static DeckRequest act(String key, String title, String body, String yes, String no) { return new DeckRequest(Kind.ACT, key, title, body, null, yes, no); }
}
