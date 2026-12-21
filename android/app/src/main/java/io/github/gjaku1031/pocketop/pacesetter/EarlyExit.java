package io.github.gjaku1031.pocketop.pacesetter;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 셸로 띄운 상주가 띄운 직후 끝났는지 (ADR-0076). 상주의 출력은 버리고({@code /dev/null}) 셸은 기다리지 않아, 뜨자마자 죽으면 "답 없음" 만 남고 까닭이 없었다.
 * 띄운 셸이 잠깐 쉰 뒤 상주가 없으면 끝 코드를 한 줄로 낸다. 안드로이드 API 를 쓰지 않는다.
 */
@NotShown("셸 명령과 로그")
public final class EarlyExit {
    private static final String HEAD = "pocketop-exit ";

    private EarlyExit() { }

    /**
     * 뒤로 띄우는 명령 줄 뒤에 붙인다: 쉬고, 그 사이 끝났으면 끝 코드를 낸다.
     *
     * @param seconds 상주가 뜨기를 기다리는 동안
     * @return {@code &} 까지 든 셸 조각
     */
    public static String watch(int seconds) {
        return " & p=$!; sleep " + seconds + "; kill -0 $p 2>/dev/null || { wait $p; echo \"" + HEAD + "$?\"; }";
    }

    /**
     * 띄운 셸의 출력에서 읽는다.
     *
     * @param out 셸 출력
     * @return 로그에 남길 글. 살아 있거나, 0 으로 끝났으면(같은 상주가 이미 떠 있어 물러남) null
     */
    public static String of(String out) {
        for (String line : out.split("\n")) {
            if (!line.startsWith(HEAD)) continue;
            try {
                int code = Integer.parseInt(line.substring(HEAD.length()).trim());
                if (code == 0) return null;
                return code > 128 ? "띄운 직후 신호 " + (code - 128) + " 로 죽음" : "띄운 직후 끝남 (끝 코드 " + code + ")";
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
