package io.github.gjaku1031.pocketop.notice;

import java.util.List;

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
 * @param block 거절하고 앞으로도 받지 않는 버튼의 글 (폰 모달에만, {@link Notices#block}). 없으면 null
 * @param list  다 보고 답해야 하는 목록 ({@link Kind#APPROVE}·{@link Kind#ALLOW}, 폰 모달에만). 없으면 null
 * @param option 허용하면서 함께 고를 것 하나의 글 ({@link Kind#APPROVE}, 폰 모달에만). 처음에는 고르지 않은 채다. 없으면 null
 * @param quiet 저절로 창을 띄우지 않는다: 알림 타일과 시스템 알림에서 기다리고, 사람이 그것을 누르면 폰 모달로 뜬다. 모니터에는 뜨지 않는다 ({@link #offer})
 */
public record PocketopRequest(Kind kind, String key, String title, String body, String big, String yes, String no, String block, Checklist list, String option, boolean quiet) {
    /** 새 종류의 일은 이 가운데 하나로 묻는다. 확장 설치도 {@link #APPROVE} 다 */
    public enum Kind {
        /** 위험한 일의 허용 / 거절. 허용에는 생체 확인이나 화면 잠금이 있어야 한다 (결정 68) */
        APPROVE,
        /**
         * 허용 / 거절. 전에 생체 확인을 지나 허용한 힘 안의 일이라 본인 확인은 없다 (에이전트가 고친 확장의 새 판, ADR-0064).
         * 그래도 {@link #ACT} 와 달리 폰에서만 끝난다: 모니터의 키와 마우스는 청한 쪽이 흉내 낼 수 있다
         */
        ALLOW,
        /** 비밀값 입력. 값은 묻는 쪽에만 간다 (결정 70) */
        SECRET,
        /** 코드를 크게 보인다. 일이 끝나면 묻는 쪽이 거둔다 */
        SHOW,
        /** 하기 / 나중에. 안드로이드의 다른 화면을 여는 정도라 생체 확인이 없다 */
        ACT
    }

    /**
     * 허용하기 전에 끝까지 보아야 하는 긴 목록 (확장의 권한과 명령, 규격 3.3). 끝이 보이기 전에는 허용이 눌리지 않는다.
     *
     * @param about   제목 아래 한 줄: 무엇을 묻는지 가려 주는 것 (확장의 id 와 판). 폰 모달은 목록이 있으면 body 대신 이것을 보인다
     * @param warning 빨갛게 보일 경고 (확인 안 된 확장). 없으면 null
     * @param always  목록을 넘기는 동안에도 늘 보일 글
     */
    public record Checklist(String about, String warning, String always, List<Group> groups) { }

    /**
     * 확인 목록의 한 무리: 제목과 줄들.
     *
     * @param title 무리 제목
     * @param lines 줄들
     * @param loud  눈에 띄게 (로그인할 때 도는 것처럼, 깔고 난 뒤에도 계속 힘을 쓰는 것)
     */
    public record Group(String title, List<String> lines, boolean loud) { }

    /**
     * 위험한 일의 허용 요청 (목록·덧붙인 고르기 없이).
     *
     * @param title 한 줄 제목 (비밀값을 적지 않는다)
     * @param body  모달의 글
     * @return 요청
     */
    public static PocketopRequest approve(String title, String body) { return approve(title, body, null); }
    /**
     * 위험한 일의 허용 요청 (덧붙인 고르기 없이).
     *
     * @param title 한 줄 제목
     * @param body  모달의 글
     * @param list  다 보고 답해야 하는 목록, 없으면 null
     * @return 요청
     */
    public static PocketopRequest approve(String title, String body, Checklist list) { return approve(title, body, list, null); }
    /**
     * 위험한 일의 허용 요청. 허용에는 생체 확인이나 화면 잠금이 있어야 한다.
     *
     * @param title  한 줄 제목
     * @param body   모달의 글
     * @param list   다 보고 답해야 하는 목록, 없으면 null
     * @param option 허용하면서 함께 고를 것의 글, 없으면 null
     * @return 요청
     */
    public static PocketopRequest approve(String title, String body, Checklist list, String option) { return new PocketopRequest(Kind.APPROVE, null, title, body, null, null, null, null, list, option, false); }
    /**
     * 본인 확인 없는 허용 요청 (폰에서만 끝난다).
     *
     * @param title 한 줄 제목
     * @param body  모달의 글
     * @param list  다 보고 답해야 하는 목록, 없으면 null
     * @return 요청
     */
    public static PocketopRequest allow(String title, String body, Checklist list) { return new PocketopRequest(Kind.ALLOW, null, title, body, null, null, null, null, list, null, false); }
    /**
     * 비밀값 입력 요청. 값은 묻는 쪽에만 간다.
     *
     * @param title 한 줄 제목
     * @param body  모달의 글
     * @param hint  입력칸의 안내, 없으면 null
     * @return 요청
     */
    public static PocketopRequest secret(String title, String body, String hint) { return new PocketopRequest(Kind.SECRET, null, title, body, hint, null, null, null, null, null, false); }
    /**
     * 코드를 크게 보이는 안내. 일이 끝나면 묻는 쪽이 {@link Notices#withdraw} 로 거둔다.
     *
     * @param key   묶는 열쇠, 없으면 null
     * @param title 한 줄 제목 (코드를 적지 않는다)
     * @param body  모달의 글
     * @param code  크게 보일 코드
     * @return 요청
     */
    public static PocketopRequest show(String key, String title, String body, String code) { return new PocketopRequest(Kind.SHOW, key, title, body, code, null, null, null, null, null, false); }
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
    public static PocketopRequest act(String key, String title, String body, String yes, String no) { return new PocketopRequest(Kind.ACT, key, title, body, null, yes, no, null, null, null, false); }

    /**
     * 묻는 쪽이 앱이 아닐 때 (확장, ADR-0048): 거절하는 글을 바꾸고, 그쪽의 요청을 앞으로 받지 않는 버튼을 단다
     *
     * @param no    거절 버튼의 글
     * @param block 앞으로 받지 않는 버튼의 글
     * @return 바꾼 요청
     */
    public PocketopRequest from(String no, String block) { return new PocketopRequest(kind, key, title, body, big, yes, no, block, list, option, quiet); }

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
    public static PocketopRequest offer(String key, String title, String body, String yes, String no) { return new PocketopRequest(Kind.ACT, key, title, body, null, yes, no, null, null, null, true); }
}
