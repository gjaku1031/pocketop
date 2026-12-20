package io.github.gjaku1031.pocketop.command;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 명령 한 번의 끝: 게스트 명령 {@code pocketop} 의 종료 코드. 스크립트가 이 수로 가른다 (docs/COMMANDS.md 의 표).
 * 수는 바꾸지 않는다: 이미 쓰는 스크립트가 있다. 새 끝은 뒤에 더한다.
 */
public enum Exit {
    /** 됨 */
    OK(0, R.string.exit_ok),
    /** 하려 했지만 안 됨 (까닭과 할 일이 답의 글에) */
    FAILED(1, R.string.exit_failed),
    /** 쓰는 법이 틀림: 모르는 명령, 빠지거나 맞지 않는 인자 */
    USAGE(2, R.string.exit_usage),
    /** 등급에 막힘: 설정의 개발자 옵션이 꺼져 있다 */
    DEVELOPER_OFF(3, R.string.exit_developer_off),
    /** 폰에서 거절했거나 답이 없었다 ('허용' 을 기다리다 시간 넘김) */
    DENIED(4, R.string.exit_denied),
    /** 앱에 닿지 못함. 게스트 명령이 스스로 낸다 (앱은 이 수를 답하지 않는다) */
    UNREACHABLE(5, R.string.exit_unreachable),
    /** 명령으로 두지 않는 일: 폰 화면에서만 된다 ({@link NotCommands}) */
    NOT_A_COMMAND(6, R.string.exit_not_a_command),
    /** 너무 잦다: 잠시 뒤 다시 (알림 쏟아짐 막기) */
    TOO_OFTEN(7, R.string.exit_too_often),
    /** 원격 통로(서버)로는 부를 수 없는 명령: 서버 허용 표시({@link Command#fromServer})가 없는 명령 (기본은 서버 거부) */
    NOT_FROM_SERVER(8, R.string.exit_not_from_server);

    /** 종료 코드 (0~8) */
    public final int code;
    @StringRes private final int label;

    Exit(int code, @StringRes int label) { this.code = code; this.label = label; }

    /** @return 이 끝의 뜻 (도움말·문서, 앱의 언어) */
    public String label() { return Texts.get(label); }
}
