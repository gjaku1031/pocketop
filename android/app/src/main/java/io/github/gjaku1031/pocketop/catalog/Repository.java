package io.github.gjaku1031.pocketop.catalog;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 확장이 있는 GitHub 저장소. 목록에는 {@code https://github.com/<소유자>/<이름>} 으로 적는다 */
public final class Repository {
    private static final Pattern URL = Pattern.compile("https://github\\.com/([A-Za-z0-9](?:[A-Za-z0-9-]{0,38}))/([A-Za-z0-9._-]{1,100})");

    public final String owner, name;

    private Repository(String owner, String name) {
        this.owner = owner;
        this.name = name;
    }

    /** @return 꼴이 아니면 null */
    public static Repository of(String url) {
        Matcher m = url == null ? null : URL.matcher(url);
        if (m == null || !m.matches() || m.group(2).equals(".") || m.group(2).equals("..")) return null;
        return new Repository(m.group(1), m.group(2));
    }

    /** 사람이 넣은 주소. 브라우저에서 베낀 것의 꼬리(/, .git)와 빠진 https:// 는 봐준다. GitHub 저장소의 주소가 아니면 null */
    public static Repository typed(String text) {
        String s = text.trim().replaceFirst("/+$", "").replaceFirst("\\.git$", "");
        return of(s.replaceFirst("(?i)^(https://)?(www\\.)?github\\.com/", "https://github.com/"));
    }

    /**
     * 폰에서 만든 확장의 id 앞부분 (ADR-0064, 규격 3.1 "id"). GitHub 에 이 이름의 계정이 있어도 그 저장소의 확장은 받지 않는다:
     * 그래야 목록을 보지 않고도 만든 것이 남의 id 를 쓰거나 덮지 않는다. 색인 도구(tools/ci/ext-index.py)의 MADE 와 같다
     */
    public static final String MADE = "my";

    /** 폰에서 만든 확장의 id 인가 */
    public static boolean made(String id) { return id.startsWith(MADE + "."); }

    /** 이 저장소에서 온 목록 밖 확장의 id 로 맞는지: {@code <소유자>.<이름>} (규격 3.1 "id"). 공식을 사칭하지 못하게 */
    public boolean mayOwn(String id) { return id.startsWith(owner.toLowerCase(Locale.ROOT) + ".") && !made(id); }

    /** GitHub 은 대소문자를 가리지 않는다 */
    @Override public boolean equals(Object o) {
        return o instanceof Repository && ((Repository) o).owner.equalsIgnoreCase(owner) && ((Repository) o).name.equalsIgnoreCase(name);
    }
    @Override public int hashCode() { return (owner + "/" + name).toLowerCase(Locale.ROOT).hashCode(); }
    @Override public String toString() { return "https://github.com/" + owner + "/" + name; }
}
