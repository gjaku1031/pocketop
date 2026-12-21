package io.github.gjaku1031.pocketop.failure;

import java.io.IOException;

/**
 * 던질 때부터 사용자 말(한국어, 할 수 있으면 할 일까지)로 쓴 실패. {@link FailureText} 는 이 예외의 글만 화면에 그대로 보인다:
 * 그 밖의 예외 글(시스템·라이브러리가 만든 영어, 경로·코드가 든 우리 글)은 로그에만 간다.
 * 글에 예외 원문·도구 출력(ssh·tar·adb 의 stderr)을 붙이지 않는다: 그것은 로그로.
 * IOException 이라 막히는 일(파일·망·게스트 프로그램)의 throws 그대로 던질 수 있다.
 */
public class ShownFailure extends IOException {
    /**
     * 까닭 없이 사용자 글만으로 만든다.
     *
     * @param userText 화면에 그대로 보일 글 ({@code Texts.get} 로 꺼낸 앱의 언어)
     */
    public ShownFailure(String userText) { super(userText); }

    /**
     * 원래 예외를 감싸 만든다.
     *
     * @param userText 화면에 그대로 보일 글
     * @param cause    로그에 남길 원래 예외
     */
    public ShownFailure(String userText, Throwable cause) { super(userText, cause); }
}
