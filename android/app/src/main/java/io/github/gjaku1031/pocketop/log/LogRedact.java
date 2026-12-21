package io.github.gjaku1031.pocketop.log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.regex.Pattern;

/**
 * 명령 {@code pocketop log read} 가 답하는 로그 줄에서 토큰과 주소의 비밀 값을 지운다. 이 폰의 우분투 안에서 진단하는 사람과 에이전트가 읽는 답이라
 * 나머지는 둔다. 폰 밖으로 나갈 파일은 여기가 아니라 {@code report.Redactor} 를 지난다 (ADR-0047).
 */
public final class LogRedact {
    @NotShown("로그의 비밀 값 자리")
    static final String HIDDEN = "<가림>";
    /** GitHub 토큰 (fine-grained, classic·OAuth 등) */
    private static final Pattern TOKEN = Pattern.compile("github_pat_[A-Za-z0-9_]{20,}|\\bgh[pousr]_[A-Za-z0-9]{20,}");
    /** 주소 query 의 비밀 값 (로그에 찍힌 주소 등) */
    private static final Pattern SECRET_PARAM = Pattern.compile("([?&](?:token|access_token|key|password|secret)=)[^&\\s#]+", Pattern.CASE_INSENSITIVE);

    private LogRedact() { }

    /**
     * 한 줄에서 두른 개인 값({@link Masked}), GitHub 토큰, 주소의 비밀 query 값을 {@code <가림>} 으로 바꾼다.
     * {@code pocketop log read} 의 답 줄마다 부른다.
     *
     * @param line 앱 로그 한 줄 (null 아님)
     * @return 가린 줄. 가릴 것이 없으면 같은 글
     */
    public static String redact(String line) {
        String s = TOKEN.matcher(Masked.hide(line)).replaceAll(HIDDEN);
        return SECRET_PARAM.matcher(s).replaceAll("$1" + HIDDEN);
    }
}
