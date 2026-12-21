package io.github.gjaku1031.pocketop.phonefiles;

/**
 * '우분투에서 폰 파일 쓰기' 의 켜기와 끄기. 켜짐은 저장한 값이 켬이고 <b>안드로이드의 저장소 권한도 있을 때</b>다:
 * 둘을 따로 보여 주면 권한을 거둔 뒤에도 켜진 줄로 안다.
 * <p>
 * <b>꺼짐은 권한이 하나도 없을 때다.</b> 게스트에 가린 것({@code guest.PhoneBind})은 이름만 막아, 홈에 만든 폰 링크로는 보통 프로그램도 읽고 지운다
 * (F-179). 그래서 끄면 권한을 내려놓고, 실제로 거둬질 때까지는 꺼졌다고 하지 않는다 ({@link State#ENDING}). 안드로이드 API 를 쓰지 않는다 (PhoneFilesSwitchTest).
 */
public final class PhoneFilesSwitch {
    /** 저장된 값과 안드로이드의 권한. 운영은 {@link PhoneFiles} */
    public interface Port {
        /** @return 저장한 값이 켬인가 */
        boolean stored();
        /**
         * 값을 저장하고 알린다.
         *
         * @param on 켬
         */
        void store(boolean on);
        /** @return 안드로이드의 저장소 권한이 모두 있는가 */
        boolean granted();
        /** @return 저장소 권한이 하나라도 있는가: 우분투가 링크로 폰 파일에 닿을 수 있다 */
        boolean held();
        /** 권한을 내려놓는다고 안드로이드에 말한다. Pocketop 의 프로세스가 모두 끝나야 거둬진다. 그 길이 없는 판이면 아무 일도 하지 않는다 */
        void drop();
        /** @return {@link #drop} 이 말해 두어 Pocketop 이 끝나기를 기다린다 */
        boolean dropping();
        /**
         * 안드로이드의 권한 창을 띄우고 답을 기다린다. 메인 스레드에서 부르지 않는다.
         *
         * @return 답이 왔으면 참 (허용인지는 {@link #granted} 로 본다), 기다려도 오지 않았으면 거짓
         * @throws InterruptedException 기다리다 멈췄다
         */
        boolean ask() throws InterruptedException;
    }

    /** 지금 */
    public enum State {
        /** 켜짐 */ ON,
        /** 꺼짐: 권한이 없어 우분투의 어떤 프로그램도 닿지 못한다 */ OFF,
        /** 끄는 중: 권한을 내려놓았고 Pocketop 이 종료되면 거둬진다. 그때까지 링크로는 닿는다 */ ENDING,
        /** 끔으로 두었지만 권한이 남아 있다 (안드로이드 12 이하, 또는 안드로이드 설정에서 권한만 허용함): 사람이 안드로이드 설정에서 꺼야 한다 */ ALLOWED
    }

    /** 켜기의 끝 */
    public enum Result {
        /** 켰다 */ ON, /** 이미 켜져 있다 */ ALREADY, /** 안드로이드의 권한을 허용하지 않았다 */ DENIED, /** 권한 창의 답이 오지 않았다 */ NO_ANSWER,
        /** 끄는 중이라 켜지 않았다: 켜도 Pocketop 이 끝날 때 권한이 거둬진다 */ ENDING
    }

    private final Port port;

    /**
     * 스위치를 만든다.
     *
     * @param port 저장된 값과 권한
     */
    public PhoneFilesSwitch(Port port) { this.port = port; }

    /** @return 켜져 있는가 (저장한 값과 권한 둘 다) */
    public boolean on() { return port.stored() && port.granted(); }

    /** @return 지금 상태 */
    public State state() {
        if (on()) return State.ON;
        if (!port.held()) return State.OFF;
        return port.dropping() ? State.ENDING : State.ALLOWED;
    }

    /**
     * 켠다. 권한이 없으면 묻고, 받지 못하면 꺼진 채 둔다.
     *
     * @return 끝
     * @throws InterruptedException 권한 창의 답을 기다리다 멈췄다
     */
    public Result turnOn() throws InterruptedException {
        if (on()) return Result.ALREADY;
        if (state() == State.ENDING) return Result.ENDING;
        boolean answered = port.granted() || port.ask();
        if (!port.granted()) {
            tidy();
            return answered ? Result.DENIED : Result.NO_ANSWER;
        }
        port.store(true);
        return Result.ON;
    }

    /**
     * 끄고 안드로이드의 권한을 내려놓는다.
     *
     * @return 끈 뒤의 상태 ({@link State#OFF} 가 아니면 아직 링크로 닿는다)
     */
    public State turnOff() {
        if (port.held()) port.drop();
        port.store(false);
        return state();
    }

    /**
     * 저장한 값과 권한을 맞춘다. 켬인데 권한이 없으면 끔으로: 그대로 두면 나중에 다른 까닭으로 권한을 다시 줄 때 묻지 않고 켜진다.
     * 끔인데 권한이 남아 있으면 내려놓는다: 끄다가 앱이 죽었거나, 가져온 설정·되돌리기가 값만 껐다.
     *
     * @return 켬을 끔으로 고쳤으면 참
     */
    public boolean tidy() {
        boolean stored = port.stored();
        if (stored && port.granted()) return false;
        if (stored) port.store(false);
        if (port.held()) port.drop();
        return stored;
    }
}
