package io.github.gjaku1031.pocketop.failure;

import java.io.IOException;
import java.util.function.Supplier;

/**
 * 던질 때부터 사용자 말(한국어, 할 수 있으면 할 일까지)로 쓴 실패. {@link FailureText} 는 이 예외의 글만 화면에 그대로 보인다:
 * 그 밖의 예외 글(시스템·라이브러리가 만든 영어, 경로·코드가 든 우리 글)은 로그에만 간다.
 * 글에 예외 원문·도구 출력(ssh·tar·adb 의 stderr)을 붙이지 않는다: 그것은 로그로.
 * IOException 이라 막히는 일(파일·망·게스트 프로그램)의 throws 그대로 던질 수 있다.
 */
public class ShownFailure extends IOException {
    /** 읽을 때마다 글을 꺼내는 것. 던질 때 굳힌 글이면 null */
    private final transient Supplier<String> text;

    /**
     * 까닭 없이 사용자 글만으로 만든다.
     *
     * @param userText 화면에 그대로 보일 글 ({@code Texts.get} 로 꺼낸 앱의 언어)
     */
    public ShownFailure(String userText) { super(userText); text = null; }

    /**
     * 원래 예외를 감싸 만든다.
     *
     * @param userText 화면에 그대로 보일 글
     * @param cause    로그에 남길 원래 예외
     */
    public ShownFailure(String userText, Throwable cause) { super(userText, cause); text = null; }

    /**
     * 읽는 쪽의 언어로 다시 꺼낼 수 있게 만든다. 던지는 스레드와 읽는 쪽의 언어가 다를 때 쓴다: 설치·복원은 뒷 스레드(폰의 언어)에서
     * 안 되고, 그 까닭은 폰 화면과 터미널(영어)이 같이 본다.
     *
     * @param userText 화면에 보일 글을 꺼내는 것
     */
    public ShownFailure(Supplier<String> userText) { this(userText, null); }

    /**
     * {@link #ShownFailure(Supplier)} 에 원래 예외를 감싼다.
     *
     * @param userText 화면에 보일 글을 꺼내는 것
     * @param cause    로그에 남길 원래 예외
     */
    public ShownFailure(Supplier<String> userText, Throwable cause) { super(userText.get(), cause); text = userText; }

    /**
     * 보일 글. 꺼내는 것으로 만들었으면 지금 스레드의 언어로 ({@link #getMessage} 는 던질 때의 언어).
     *
     * @return 사용자 글
     */
    public String text() { return text == null ? getMessage() : text.get(); }
}
