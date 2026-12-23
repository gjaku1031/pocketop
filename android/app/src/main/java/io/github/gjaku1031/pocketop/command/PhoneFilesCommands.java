package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.phonefiles.PhoneFilesSwitch;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 우분투에서 폰 파일 쓰기의 명령 (ADR-0078). 설정 화면의 스위치도 같은 명령을 부른다.
 * 켜기는 폰 허용(지문·화면 잠금)을 지나고, 셋 다 서버에서는 되지 않는다: 우분투의 프로그램이 사용자 모르게 켤 수 없다.
 * {@code settings set}·가져오기·복원으로 켜는 옆길은 {@link io.github.gjaku1031.pocketop.settings.AskToTurnOn} 이 막는다.
 */
public final class PhoneFilesCommands {
    private PhoneFilesCommands() { }

    /**
     * 켜기·끄기·상태를 넣는다.
     *
     * @param cs     채울 명령 코어
     * @param toggle 스위치 (문서를 만들 때는 null)
     */
    public static void add(Commands cs, PhoneFilesSwitch toggle) {
        cs.add(Command.of("phone_files_status", Texts.get(R.string.cmd_phone_files_status_title)).cli("phone-files status").grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_phone_files_status_desc))
                .body(call -> Reply.ok(said(toggle.state()))));
        cs.add(Command.of("phone_files_on", Texts.get(R.string.cmd_phone_files_on_title)).cli("phone-files on")
                .desc(Texts.get(R.string.cmd_phone_files_on_desc))
                .dangerous().freeByHand()
                .warn(call -> Texts.get(R.string.cmd_phone_files_on_warn))
                // inTurn 이 아니다: 안드로이드의 권한 창을 기다리는 동안 다른 설정이 막히지 않게
                .body(call -> {
                    switch (toggle.turnOn()) {
                        case ON: return Reply.ok(Texts.get(R.string.phone_files_turned_on));
                        case ALREADY: return Reply.ok(Texts.get(R.string.phone_files_is_on));
                        case ENDING: return Reply.fail(Texts.get(R.string.phone_files_still_ending));
                        case DENIED: return Reply.fail(Texts.get(R.string.phone_files_denied));
                        default: return Reply.fail(Texts.get(R.string.phone_files_no_answer));
                    }
                }));
        cs.add(Command.of("phone_files_off", Texts.get(R.string.cmd_phone_files_off_title)).cli("phone-files off").grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_phone_files_off_desc))
                .inTurn()
                .body(call -> Reply.ok(said(toggle.turnOff()))));
    }

    /** 상태의 글. 권한이 남아 있으면 꺼졌다고 하지 않는다 */
    private static String said(PhoneFilesSwitch.State s) {
        switch (s) {
            case ON: return Texts.get(R.string.phone_files_is_on);
            case ENDING: return Texts.get(R.string.phone_files_is_ending);
            case ALLOWED: return Texts.get(R.string.phone_files_is_allowed);
            default: return Texts.get(R.string.phone_files_is_off);
        }
    }
}
