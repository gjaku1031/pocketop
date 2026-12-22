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
 * @param no    거절하는 버튼의 글. null 이면 종류의 기본 글
 * @param quiet 저절로 창을 띄우지 않는다: 알림 타일과 시스템 알림에서 기다리고, 사람이 그것을 누르면 폰 모달로 뜬다. 모니터에는 뜨지 않는다 ({@link #offer})
 */
public record PocketopRequest(Kind kind, String key, String title, String body, String big, String yes, String no, boolean quiet) {
    /** 새 종류의 일은 이 가운데 하나로 묻는다 */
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

    /**
     * 위험한 일의 허용 요청. 허용에는 생체 확인이나 화면 잠금이 있어야 한다.
     *
     * @param title 한 줄 제목 (비밀값을 적지 않는다)
     * @param body  모달의 글
     * @return 요청
     */
    public static PocketopRequest approve(String title, String body) { return new PocketopRequest(Kind.APPROVE, null, title, body, null, null, null, false); }
    /**
     * 비밀값 입력 요청. 값은 묻는 쪽에만 간다.
     *
     * @param title 한 줄 제목
     * @param body  모달의 글
     * @param hint  입력칸의 안내, 없으면 null
     * @return 요청
     */
    public static PocketopRequest secret(String title, String body, String hint) { return new PocketopRequest(Kind.SECRET, null, title, body, hint, null, null, false); }
    /**
     * 코드를 크게 보이는 안내. 일이 끝나면 묻는 쪽이 {@link Notices#withdraw} 로 거둔다.
     *
     * @param key   묶는 열쇠, 없으면 null
     * @param title 한 줄 제목 (코드를 적지 않는다)
     * @param body  모달의 글
     * @param code  크게 보일 코드
     * @return 요청
     */
    public static PocketopRequest show(String key, String title, String body, String code) { return new PocketopRequest(Kind.SHOW, key, title, body, code, null, null, false); }
    /**
     * 하기 / 나중에 요청 (거절 버튼은 기본 글).
     *
     * @param key   묶는 열쇠, 없으면 null
     * @param title 한 줄 제목
     * @param body  모달의 글
     * @param yes   하기 버튼의 글, null 이면 기본 글
     * @return 요청
     */
    public static PocketopRequest act(String key, String title, String body, String yes) { return act(key, title, body, yes, null); }
    /**
     * 하기 / 나중에 요청. 생체 확인이 없고 모니터 모달에서도 끝낼 수 있다.
     *
     * @param key   묶는 열쇠, 없으면 null
     * @param title 한 줄 제목
     * @param body  모달의 글
     * @param yes   하기 버튼의 글, null 이면 기본 글
     * @param no    나중에 버튼의 글, null 이면 기본 글
     * @return 요청
     */
    public static PocketopRequest act(String key, String title, String body, String yes, String no) { return new PocketopRequest(Kind.ACT, key, title, body, null, yes, no, false); }

    /**
     * 급하지 않은 권유: 앱이 스스로 꺼낸 말이라 지금 답하지 않아도 잃을 것이 없다. 창으로 띄우면 하던 일의 키를 가져간다.
     * 사람이 방금 시킨 일의 확인, 허락을 기다리는 일, 고장을 알리는 부탁에는 쓰지 않는다
     *
     * @param key   묶는 열쇠, 없으면 null
     * @param title 한 줄 제목
     * @param body  모달의 글
     * @param yes   하기 버튼의 글, null 이면 기본 글
     * @param no    나중에 버튼의 글, null 이면 기본 글
     * @return 조용한 요청
     */
    public static PocketopRequest offer(String key, String title, String body, String yes, String no) { return new PocketopRequest(Kind.ACT, key, title, body, null, yes, no, true); }
}
