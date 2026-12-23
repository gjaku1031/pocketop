package io.github.gjaku1031.pocketop.screen.settings;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.pacesetter.Known;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.Pairing;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 설정 › 연결과 권한의 '무선 디버깅' 줄 하나: 쓸지의 스위치와 페어링을 한 줄에 둔다.
 * 줄의 작은 글이 지금 상태와 다음 할 일을 말하고, 줄을 누르면 그 할 일이 시작된다.
 * <p>
 * 상태는 새로 가르지 않는다: 홈 머리줄·알림이 이미 읽는 값(페어링 기록, 기준 화면 상태, 폰의 무선 디버깅 스위치)을 그대로 쓴다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class WirelessRow {
    private WirelessRow() { }

    /** 줄이 보이는 상태 여덟 */
    public enum State {
        /** Pocketop 이 무선 디버깅을 쓰지 않는다 */ OFF,
        /** 쓰기로 했으나 페어링한 적이 없다 */ NEED_PAIR,
        /** 페어링을 시작해 알림의 코드를 기다린다 */ PAIRING,
        /** 페어링은 됐으나 폰의 무선 디버깅이 꺼져 있다 */ WIRELESS_OFF,
        /** 페어링은 됐으나 폰의 무선 디버깅이 켜졌는지 모르고 대신할 상주도 없다 (ADR-0076) */ WIRELESS_UNKNOWN,
        /** 무선 디버깅 스스로 끄기가 꺼 두었고 셸 상주가 대신한다: 준비됨과 같다 */ KEPT_OFF,
        /** 페어링했던 키를 폰이 더 받지 않는다 */ LOST,
        /** 페어링됐고 무선 디버깅도 켜져 있다 */ READY
    }

    /** 줄을 누르면 하는 일 */
    public enum Tap {
        /** 스위치를 켠다 (페어링이 안 돼 있으면 이어서 페어링) */ SWITCH_ON,
        /** 페어링을 시작한다 (코드 입력 알림 + 개발자 옵션) */ PAIR,
        /** 개발자 옵션의 무선 디버깅 줄을 연다 */ DEVELOPER,
        /** 할 일이 없다 */ NONE
    }

    /**
     * 줄의 모습.
     * @param state     상태
     * @param text      줄의 작은 글 (지금 상태와 다음 할 일)
     * @param tap       줄을 누르면 하는 일
     * @param pairAgain '다시 페어링' 단추를 보인다 (연결됐을 때만)
     * @param pairOnSwitch 스위치를 켜면 이어서 페어링한다 (페어링된 폰은 다시 하지 않는다)
     */
    public record Look(State state, String text, Tap tap, boolean pairAgain, boolean pairOnSwitch) { }

    /** 글의 첫 글자를 대문자로: 머리줄에서 빌린 영어 상태 글(`pairing needed`)은 소문자로 시작한다. 한국어는 그대로 */
    private static String first(int id) {
        String s = Texts.get(id);
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /**
     * 읽은 값으로 상태를 가른다. 차례는 먼저 풀 것이 먼저다: 쓰기 → 페어링 중 → 페어링 → 폰의 스위치.
     * 폰의 스위치가 꺼져 있어도 스스로 끄기가 꺼 둔 것이면 할 일이 아니다: 설정의 스위치는 '쓰기' 라 켜진 채로 남으므로, 줄의 글이 폰의 실제 상태를 말한다.
     * @param use       설정의 '무선 디버깅' 스위치가 켜져 있다
     * @param pairing   페어링 기록 ({@code MonitorPacesetter#pairing})
     * @param pacesetter 기준 화면 상태: 페어링 중인지는 이것만 안다 ({@link PacesetterStatus#PAIRING})
     * @param wireless  폰의 무선 디버깅을 아는 만큼
     * @param keptOff   무선 디버깅이 꺼진 것을 스스로 끄기가 맡고 있다 (설정이 켜져 있고 일꾼 상주가 산다)
     * @return 줄의 상태
     */
    public static State state(boolean use, Pairing pairing, PacesetterStatus pacesetter, Known wireless, boolean keptOff) {
        if (!use) return State.OFF;
        if (pacesetter == PacesetterStatus.PAIRING) return State.PAIRING;
        if (pairing == Pairing.LOST) return State.LOST;
        if (pairing != Pairing.PAIRED) return State.NEED_PAIR;
        if (wireless == Known.OFF) return keptOff ? State.KEPT_OFF : State.WIRELESS_OFF;
        // 상주가 살아 있으면 무선 디버깅이 어느 쪽이든 할 일이 없다
        if (wireless == Known.UNKNOWN && !keptOff) return State.WIRELESS_UNKNOWN;
        return State.READY;
    }

    /**
     * 상태마다의 글과 누름.
     * @param use       설정의 '무선 디버깅' 스위치가 켜져 있다
     * @param pairing   페어링 기록
     * @param pacesetter 기준 화면 상태
     * @param wireless  폰의 무선 디버깅을 아는 만큼
     * @param keptOff   무선 디버깅이 꺼진 것을 스스로 끄기가 맡고 있다
     * @return 줄의 모습
     */
    public static Look of(boolean use, Pairing pairing, PacesetterStatus pacesetter, Known wireless, boolean keptOff) {
        State s = state(use, pairing, pacesetter, wireless, keptOff);
        boolean pairOnSwitch = pairing != Pairing.PAIRED;
        switch (s) {
            case OFF: return new Look(s, first(R.string.settings_wireless_not_used), Tap.SWITCH_ON, false, pairOnSwitch);
            case NEED_PAIR: return new Look(s, first(R.string.pacer_not_paired), Tap.PAIR, false, pairOnSwitch);
            case PAIRING: return new Look(s, first(R.string.settings_wireless_enter_code), Tap.DEVELOPER, false, pairOnSwitch);
            case WIRELESS_OFF: return new Look(s, first(R.string.pacer_todo_wireless), Tap.DEVELOPER, false, pairOnSwitch);
            case WIRELESS_UNKNOWN: return new Look(s, first(R.string.pacer_todo_wireless_check), Tap.DEVELOPER, false, pairOnSwitch);
            // 상주가 대신하니 할 일이 없다: 준비됨과 같다 (결정 131)
            case KEPT_OFF: return new Look(s, first(R.string.settings_wireless_kept_off), Tap.NONE, true, pairOnSwitch);
            case LOST: return new Look(s, first(R.string.shell_unpaired), Tap.PAIR, false, pairOnSwitch);
            default: return new Look(s, first(R.string.settings_wireless_ready), Tap.NONE, true, pairOnSwitch);
        }
    }
}
