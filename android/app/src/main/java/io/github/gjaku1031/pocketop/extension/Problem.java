package io.github.gjaku1031.pocketop.extension;

/**
 * manifest 에서 틀린 곳 하나.
 *
 * @param at   JSON 포인터. 전체면 "/"
 * @param rule 어긴 규칙의 이름. 검사 도구(tools/ci/ext-manifest-check.py)의 RULES 와 같다
 * @param text 로그에 남길 글
 */
record Problem(String at, String rule, String text) {
    @Override public String toString() { return at + ": " + text + " [" + rule + "]"; }
}
