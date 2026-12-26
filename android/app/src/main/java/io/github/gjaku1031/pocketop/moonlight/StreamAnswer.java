package io.github.gjaku1031.pocketop.moonlight;

import java.util.function.Supplier;

/**
 * 스트림에 시킨 일의 답: 됐는지와 보일 글. 글로만 주면 명령이 실패를 가르지 못해 끝 코드 0 으로 답한다 (ADR-0070).
 *
 * @param kind 됐는지, 안 됐으면 무엇 탓인지
 * @param text 보일 글. 읽는 쪽의 언어로 꺼내게 일로 준다 (터미널은 영어, 폰 화면은 폰의 언어)
 */
public record StreamAnswer(Kind kind, Supplier<String> text) {
    /** 답의 갈래 */
    public enum Kind {
        /** 됐다 */
        DONE,
        /** 준 주소가 맞지 않는다 (읽을 수 없음, 더하지 않은 주소) */
        BAD_ADDRESS,
        /** 지금은 할 수 없다 (PC 가 없음, 이미 있음, 연결 중) */
        NOT_NOW
    }

    static StreamAnswer done(Supplier<String> text) { return new StreamAnswer(Kind.DONE, text); }
    static StreamAnswer badAddress(Supplier<String> text) { return new StreamAnswer(Kind.BAD_ADDRESS, text); }
    static StreamAnswer notNow(Supplier<String> text) { return new StreamAnswer(Kind.NOT_NOW, text); }
}
