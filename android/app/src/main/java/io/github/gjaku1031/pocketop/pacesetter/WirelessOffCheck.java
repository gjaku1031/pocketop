package io.github.gjaku1031.pocketop.pacesetter;

import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.function.Consumer;

/**
 * 앱이 무선 디버깅을 스스로 끈 뒤 일꾼 상주가 살아 있는지 두 번 보고, 죽었으면 되돌리는 규칙 ({@link WirelessAutoOff}, ADR-0073 결정 9).
 * 죽었다는 표시는 그 폰에서 스스로 끄기를 멈추므로 근거가 확실할 때만 남긴다: 듣는 것이 없음을 {@value #AGAIN_MS}ms 사이로 두 번 보았고, 그사이 사람이
 * USB 디버깅을 끄지 않았다 (둘 다 꺼지면 어느 폰이든 adbd 와 상주가 함께 죽는다).
 * 보는 동안 사람이 무선 디버깅을 쓰지 않기로 했거나 Pocketop 이 끝나면 확인을 그만둔다: 상주를 일부러 내린 것이고, 켜면 사람이 끈 것을 되돌리는 것이다.
 * 안드로이드 클래스를 쓰지 않는다 (JVM 시험). 모두 메인 스레드에서.
 */
@NotShown("로그")
final class WirelessOffCheck {
    /** 끈 뒤 묻는 두 때 (ms) */
    static final long CHECK1_MS = 5_000, CHECK2_MS = 30_000;
    /** 죽은 것으로 보이거나 마지막까지 모르면 이만큼 뒤 한 번 더 묻는다 (ms) */
    static final long AGAIN_MS = 3_000;

    /** 일꾼 상주를 본 결과 */
    enum Seen {
        /** 문이 답했다 (일을 했든, 바쁘든, 횟수를 넘었든: 살아 있다) */
        ALIVE,
        /** 물어보지 못했거나(앱의 서명 키) 답이 끊겼다: 상주가 죽었는지 모른다 */
        UNKNOWN,
        /** 앱이 상주를 쓰지 않는 중이라 묻지 않았다: 볼 까닭이 없어졌다 */
        NOT_ASKED,
        /** 그 포트에서 듣는 것이 없다: 죽었다 */
        DEAD
    }

    /** 규칙이 쓰는 폰 쪽 */
    interface Phone {
        /**
         * 뒷 스레드에서 일꾼 상주에게 묻고, 메인 스레드에서 답을 준다.
         *
         * @param then 결과를 받을 쪽
         */
        void ask(Consumer<Seen> then);

        /**
         * 메인 스레드에서 나중에 부른다.
         *
         * @param ms 기다릴 시간
         * @param r  부를 것
         */
        void later(long ms, Runnable r);

        /** @return 앱이 무선 디버깅을 켜도 된다: 쓰기가 켜져 있고 Pocketop 이 끝나는 중이 아니다 */
        boolean mayTurnOn();

        /** @return USB 디버깅을 아는 만큼 */
        Known usb();

        /**
         * 무선 디버깅을 다시 켜고 상주를 다시 띄운다.
         *
         * @param kills 끄면 상주가 죽는 폰이라고 표시한다
         */
        void restore(boolean kills);

        /** @param line 로그 한 줄 */
        void log(String line);
    }

    private final Phone phone;
    /** 지금 도는 확인의 번호, 돌지 않으면 0. 거둔 확인의 늦은 답이 다음 확인에 끼지 않게 */
    private int round;
    private int rounds;
    /** 끈 뒤 USB 디버깅이 켜져 있지 않은 때가 있었다: 상주가 죽었어도 무선 디버깅 탓이라 할 수 없다 */
    private boolean usbWent;

    WirelessOffCheck(Phone phone) { this.phone = phone; }

    /**
     * 끈 뒤 상주를 본 결과 (리뷰 R4: 바쁨을 죽음으로 보지 않는다).
     *
     * @param who 일꾼 상주에게 물은 답
     * @return 결과
     */
    static Seen seen(WorkerDoor.Reply who) {
        if (who.reached()) return Seen.ALIVE;
        if (who.withheld()) return Seen.NOT_ASKED;
        return WorkerDoor.GONE.equals(who.why()) ? Seen.DEAD : Seen.UNKNOWN;
    }

    /** @return 끈 뒤 확인하는 중이다 */
    boolean running() { return round != 0; }

    /** 방금 껐다: 두 번 본다 */
    void begin() {
        int mine = round = ++rounds;
        usbWent = false;
        phone.later(CHECK1_MS, () -> look(mine, false, false));
        phone.later(CHECK2_MS, () -> look(mine, true, false));
    }

    /** 폰의 USB 디버깅 설정이 바뀌었다는 소식. 안드로이드 17 은 값을 가려도 바뀐 것은 알린다: 켜졌다고 확실히 알지 못하면 꺼진 때가 있었다고 본다 */
    void usbChanged() { if (phone.usb() != Known.ON) usbWent = true; }

    /**
     * 확인을 그만둔다. 도는 것이 없으면 아무 일도 없다.
     *
     * @param why 로그에 적는 까닭
     */
    void cancel(String why) {
        if (!running()) return;
        round = 0;
        phone.log("끈 뒤의 확인을 그만둠 (" + why + ")");
    }

    private void look(int mine, boolean last, boolean again) {
        if (mine != round) return;
        phone.ask(s -> { if (mine == round) judge(s, last, again); });
    }

    /**
     * @param last  두 때 가운데 마지막이다
     * @param again 앞의 답을 믿지 못해 한 번 더 물은 것이다
     */
    private void judge(Seen s, boolean last, boolean again) {
        if (s == Seen.NOT_ASKED || !phone.mayTurnOn()) { cancel("무선 디버깅을 쓰지 않거나 Pocketop 종료 중"); return; }
        if (s == Seen.ALIVE) {
            phone.log("끈 뒤 일꾼 상주 답함" + (last ? " (확인 끝)" : ""));
            if (last) round = 0;
            return;
        }
        if (!again && (s == Seen.DEAD || last)) {
            phone.log("끈 뒤 일꾼 상주 " + (s == Seen.DEAD ? "없음" : "모름") + ", " + AGAIN_MS + "ms 뒤 한 번 더");
            int mine = round;
            phone.later(AGAIN_MS, () -> look(mine, last, true));
            return;
        }
        if (s == Seen.UNKNOWN && !last) { phone.log("끈 뒤 일꾼 상주 모름 (물어보지 못했거나 답이 끊김), 다음에 다시"); return; }
        round = 0;
        // USB 디버깅까지 꺼졌으면 켜지 않는다: 켜면 다시 끌 수 없다 (WirelessAutoOff.relaunch 와 같다)
        if (usbWent && phone.usb() != Known.ON || phone.usb() == Known.OFF) {
            phone.log("끈 뒤 일꾼 상주 답하지 않으나 그사이 USB 디버깅이 꺼짐 → 표시하지 않고 켜지도 않음");
            return;
        }
        phone.restore(s == Seen.DEAD && !usbWent);
    }
}
