package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.text.NotShown;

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

    /** 디버그 인텐트의 답 한 줄. 못 한 것은 앱의 언어와 상관없이 {@code 실패:} 로 시작한다: tools/debug/gui.sh 가 이 말로 가른다 (docs/DEBUGGING.md) */
    @NotShown("디버그 인텐트의 답")
    public String line() { return (error ? "실패: " : "") + text.replace('\n', ' ').trim(); }
}
