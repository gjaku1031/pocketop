package io.github.gjaku1031.pocketop.mcp;

/**
 * 명령의 답: 사람과 모델이 읽는 글 하나. 실패는 {@link #fail} — 예외 원문이 아니라 "무엇이 안 됐는지: 까닭과 할 일".
 * 구조화한 값(MCP structuredContent)은 내지 않는다: Claude Code 는 그것이 있으면 글 대신 그 JSON 만 모델에 보여, 공들여 쓴 한 줄
 * ("글자 크기: 30 → 28")이 사라진다 (12-02 실측).
 */
public final class Reply {
    public final String text;
    public final boolean error;

    private Reply(String text, boolean error) { this.text = text; this.error = error; }

    public static Reply ok(String text) { return new Reply(text, false); }
    public static Reply fail(String text) { return new Reply(text, true); }

    /** 디버그 인텐트의 답 한 줄 (실패는 {@code 실패:} 로 시작, docs/DEBUGGING.md) */
    public String line() {
        String one = text.replace('\n', ' ').trim();
        return error && !one.startsWith("실패:") && !one.startsWith("쓰는 법:") && !one.startsWith("모르는") ? "실패: " + one : one;
    }
}
