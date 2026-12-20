package io.github.gjaku1031.pocketop.text;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 사용자에게 보이지 않는 한국어 글: 로그에 모아 쓰는 줄, 디버그 인텐트의 답, 프로그램이 읽는 값. 옮기지 않고 한국어로 둔다.
 * 붙인 선언 안의 한글 리터럴은 tools/ci/hangul-check.py 가 지나간다. 매개변수에 붙이면 같은 파일에서 그 자리에 넣는 글이 지나간다.
 * <p>
 * 화면·알림·명령 답에 조금이라도 나가면 붙이지 않는다. Log 호출 안과 {@code ShownFailure}·{@code BadArgs} 아닌 예외의 글은 붙이지 않아도 지나간다.
 */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD, ElementType.LOCAL_VARIABLE, ElementType.PARAMETER})
public @interface NotShown {
    /**
     * 어디로 나가는 글인지 (로그·디버그 답 따위). 검사기가 읽지는 않고 읽는 사람을 위해 적는다.
     *
     * @return 글이 나가는 곳의 짧은 설명
     */
    String value();
}
