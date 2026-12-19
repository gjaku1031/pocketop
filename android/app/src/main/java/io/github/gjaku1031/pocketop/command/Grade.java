package io.github.gjaku1031.pocketop.command;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 명령의 등급: 누가 어떤 조건에서 부를 수 있는가. 명령마다 하나를 선언하고({@code Command.grade}) {@link Gate} 가 입구마다 강제한다.
 * 스프링에 견주면 컨트롤러 메서드의 {@code @PreAuthorize} 와 같은 자리다: 몸통은 등급을 모르고, 부르기 전에 문이 막는다.
 */
public enum Grade {
    /** 늘 된다: 읽기·알림·도움말. 개발자 옵션과 상관없다 */
    ALWAYS(R.string.grade_always),
    /** 설정의 개발자 옵션이 켜져 있어야 한다: 설정 바꾸기·로그·동작·시험 */
    DEVELOPER(R.string.grade_developer),
    /** 개발자 옵션 + 폰 모달의 '허용'(지문·화면 잠금): 지우기·다시 설치·복원처럼 되돌릴 수 없는 일 */
    PHONE(R.string.grade_phone),
    /**
     * 명령 없음: 폰 화면에서 사람이 누를 때만 돈다 (개발자 옵션 켜기 등, {@link NotCommands}). 명령줄·adb·MCP 에는 보이지도 않는다.
     * 화면이 같은 명령 코어를 부르므로 선언은 있지만, 화면 밖의 입구는 이 선언을 모르는 것처럼 답한다
     */
    SCREEN(R.string.grade_screen);

    @StringRes private final int label;

    Grade(@StringRes int label) { this.label = label; }

    /** @return 도움말·문서에 보일 등급 이름 (앱의 언어). 빈 글이 아니다 */
    public String label() { return Texts.get(label); }

    /** @return 명령줄·adb 에서 부를 수 있는 등급인가 ({@link #SCREEN} 만 아니다) */
    public boolean onCommandLine() { return this != SCREEN; }

    /** @return 개발자 옵션이 켜져 있어야 하는가 */
    public boolean needsDeveloper() { return this == DEVELOPER || this == PHONE; }
}
