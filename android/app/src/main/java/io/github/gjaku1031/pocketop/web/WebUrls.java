package io.github.gjaku1031.pocketop.web;

import java.util.Locale;

/**
 * 게스트 브라우저에 넘기는 주소 규칙. 안드로이드 타입을 쓰지 않아 JVM 시험으로 본다.
 * 주소는 믿지 않는 곳에서도 온다: 게스트 프로그램(@pocketop-open, 터미널 링크 포함). 그래서 열기 전에 {@link #allowed} 를 거친다.
 */
public final class WebUrls {
    private WebUrls() {}

    /**
     * 브라우저에 넘길 수 있는 주소: http·https 뿐.
     * file://·chrome://·javascript: 는 넘기지 않는다 (게스트 파일·Chrome 내부 페이지를 남이 연 주소로 열게 두지 않는다).
     * 주소는 셸을 거치지 않고 인자 하나로 넘기지만, '-' 로 시작하는 글은 http(s) 가 아니라 여기서 걸린다 (Chrome 플래그로 읽히지 않게)
     *
     * @param url 게스트에게서 받은 주소 (null 이면 거짓)
     * @return http·https 주소면 참
     */
    public static boolean allowed(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(Locale.ROOT);
        return u.startsWith("http://") || u.startsWith("https://");
    }

    /**
     * 로그(logcat)에 남길 꼴: 사용자 정보(user:pass@)·query·fragment 를 지운다 (토큰·세션 값이 주소에 실릴 수 있다).
     *
     * @param url 주소 (null 이면 "null")
     * @return 로그에 남길 꼴 (지운 것이 있으면 끝에 "?…")
     */
    public static String forLog(String url) {
        if (url == null) return "null";
        String u = url;
        int cut = u.length();
        for (char c : new char[]{'?', '#'}) { int i = u.indexOf(c); if (i >= 0 && i < cut) cut = i; }
        boolean dropped = cut < u.length();
        u = u.substring(0, cut);
        int s = u.indexOf("://");
        if (s >= 0) {
            int slash = u.indexOf('/', s + 3);
            String auth = slash < 0 ? u.substring(s + 3) : u.substring(s + 3, slash);
            int at = auth.lastIndexOf('@');
            if (at >= 0) u = u.substring(0, s + 3) + auth.substring(at + 1) + (slash < 0 ? "" : u.substring(slash));
        }
        return dropped ? u + "?…" : u;
    }

    /**
     * 안내 한 줄에 보일 짧은 이름: 호스트(포트 포함). 모르면 주소 그대로
     *
     * @param url 주소 (null·빈 글이면 빈 글)
     * @return 호스트(포트 포함, 사용자 정보 뺌)
     */
    public static String host(String url) {
        if (url == null || url.isEmpty()) return "";
        int s = url.indexOf("://");
        if (s < 0) return url;
        String rest = url.substring(s + 3);
        int end = rest.length();
        for (char c : new char[]{'/', '?', '#'}) { int i = rest.indexOf(c); if (i >= 0 && i < end) end = i; }
        String h = rest.substring(0, end);
        int at = h.lastIndexOf('@');   // 사용자 정보(user:pass@)는 보이지 않는다
        return at >= 0 ? h.substring(at + 1) : h;
    }
}
