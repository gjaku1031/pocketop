package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.command.Exit;
import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 명령의 답: 사람과 모델이 읽는 글 하나. 실패는 {@link #fail} — 예외 원문이 아니라 "무엇이 안 됐는지: 까닭과 할 일".
 * 구조화한 값(MCP structuredContent)은 내지 않는다: Claude Code 는 그것이 있으면 글 대신 그 JSON 만 모델에 보여, 공들여 쓴 한 줄
 * ("글자 크기: 30 → 28")이 사라진다 (12-02 실측).
 */
public final class Reply {
    public final String text;
    public final boolean error;
    /** 끝 (게스트 명령의 종료 코드). {@link #ok} 면 {@link Exit#OK}, {@link #fail} 은 따로 주지 않으면 {@link Exit#FAILED} */
    public final Exit exit;

    private Reply(String text, Exit exit) { this.text = text; this.exit = exit; this.error = exit != Exit.OK; }

    public static Reply ok(String text) { return new Reply(text, Exit.OK); }
    public static Reply fail(String text) { return new Reply(text, Exit.FAILED); }

    /**
     * 끝을 가려 실패한다 (등급에 막힘, 쓰는 법, 폰에서 거절 …).
     * @param text 사용자에게 보일 한 줄: 무엇이 안 됐는지와 할 일 (앱의 언어)
     * @param exit {@link Exit#OK} 가 아닌 끝
     * @return 실패한 답
     */
    public static Reply fail(String text, Exit exit) {
        if (exit == Exit.OK) throw new IllegalArgumentException("실패의 끝이 OK");
        return new Reply(text, exit);
    }

    /** 디버그 인텐트의 답 한 줄. 못 한 것은 앱의 언어와 상관없이 {@code 실패:} 로 시작한다: tools/debug/gui.sh 가 이 말로 가른다 (docs/DEBUGGING.md) */
    @NotShown("디버그 인텐트의 답")
    public String line() { return (error ? "실패: " : "") + text.replace('\n', ' ').trim(); }
}
