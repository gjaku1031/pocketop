package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 명령의 답: 사람과 모델이 읽는 글 하나. 실패는 {@link #fail} — 예외 원문이 아니라 "무엇이 안 됐는지: 까닭과 할 일".
 * 한 줄("글자 크기: 30 → 28")을 공들여 쓴다. 기계가 읽을 꼴은 명령줄의 {@code --json} 이 이 글과 끝 코드를 싸서 낸다.
 */
public final class Reply {
    public final String text;
    public final boolean error;
    /** 끝 (게스트 명령의 종료 코드). {@link #ok} 면 {@link Exit#OK}, {@link #fail} 은 따로 주지 않으면 {@link Exit#FAILED} */
    public final Exit exit;

    private Reply(String text, Exit exit) { this.text = text; this.exit = exit; this.error = exit != Exit.OK; }

    /**
     * 된 답.
     *
     * @param text 부른 쪽에 보일 글 (부른 쪽의 언어, 여러 줄 가능)
     * @return 끝 {@link Exit#OK} 인 답
     */
    public static Reply ok(String text) { return new Reply(text, Exit.OK); }
    /**
     * 못 한 답.
     *
     * @param text 까닭 (부른 쪽의 언어). 예외 원문은 넣지 않는다 (FailureText)
     * @return 끝 {@link Exit#FAILED} 인 답
     */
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

    /**
     * 디버그 인텐트의 답 한 줄. 못 한 것은 앱의 언어와 상관없이 {@code 실패:} 로 시작한다: tools/debug/gui.sh 가 이 말로 가른다 (docs/DEBUGGING.md).
     *
     * @return 줄바꿈을 빈칸으로 바꾼 한 줄
     */
    @NotShown("디버그 인텐트의 답")
    public String line() { return (error ? "실패: " : "") + text.replace('\n', ' ').trim(); }
}
