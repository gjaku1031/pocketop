package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.report.Masked;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.regex.Pattern;

/**
 * 명령 {@code pocketop log read} 가 답하는 로그 줄에서 토큰과 주소의 비밀 값을 지운다. 이 폰의 우분투 안에서 진단하는 사람과 에이전트가 읽는 답이라
 * 나머지는 둔다. 폰 밖으로 나갈 파일은 여기가 아니라 {@code report.Redactor} 를 지난다 (ADR-0047).
 */
final class LogRedact {
    @NotShown("로그의 비밀 값 자리")
    static final String HIDDEN = "<가림>";
    /** GitHub 토큰 (fine-grained, classic·OAuth 등) */
    private static final Pattern TOKEN = Pattern.compile("github_pat_[A-Za-z0-9_]{20,}|\\bgh[pousr]_[A-Za-z0-9]{20,}");
    /** 주소 query 의 비밀 값 (로그에 찍힌 주소 등) */
    private static final Pattern SECRET_PARAM = Pattern.compile("([?&](?:token|access_token|key|password|secret)=)[^&\\s#]+", Pattern.CASE_INSENSITIVE);

    private LogRedact() { }

    static String redact(String line) {
        String s = TOKEN.matcher(Masked.hide(line)).replaceAll(HIDDEN);
        return SECRET_PARAM.matcher(s).replaceAll("$1" + HIDDEN);
    }
}
