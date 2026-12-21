package io.github.gjaku1031.pocketop.phonefiles;

/**
 * '우분투에서 폰 파일 쓰기' 의 켜기와 끄기. 켜짐은 저장한 값이 켬이고 <b>안드로이드의 저장소 권한도 있을 때</b>다:
 * 둘을 따로 보여 주면 권한을 거둔 뒤에도 켜진 줄로 안다. 안드로이드 API 를 쓰지 않는다 (PhoneFilesSwitchTest).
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
        /** @return 안드로이드의 저장소 권한이 있는가 */
        boolean granted();
        /**
         * 안드로이드의 권한 창을 띄우고 답을 기다린다. 메인 스레드에서 부르지 않는다.
         *
         * @return 답이 왔으면 참 (허용인지는 {@link #granted} 로 본다), 기다려도 오지 않았으면 거짓
         * @throws InterruptedException 기다리다 멈췄다
         */
        boolean ask() throws InterruptedException;
    }

    /** 켜기의 끝 */
    public enum Result { /** 켰다 */ ON, /** 이미 켜져 있다 */ ALREADY, /** 안드로이드의 권한을 허용하지 않았다 */ DENIED, /** 권한 창의 답이 오지 않았다 */ NO_ANSWER }

    private final Port port;

    /**
     * 스위치를 만든다.
     *
     * @param port 저장된 값과 권한
     */
    public PhoneFilesSwitch(Port port) { this.port = port; }

    /** @return 켜져 있는가 (저장한 값과 권한 둘 다) */
    public boolean on() { return port.stored() && port.granted(); }

    /** @return 안드로이드의 저장소 권한이 있는가 (꺼도 권한은 남는다) */
    public boolean granted() { return port.granted(); }

    /**
     * 켠다. 권한이 없으면 묻고, 받지 못하면 꺼진 채 둔다.
     *
     * @return 끝
     * @throws InterruptedException 권한 창의 답을 기다리다 멈췄다
     */
    public Result turnOn() throws InterruptedException {
        if (on()) return Result.ALREADY;
        boolean answered = port.granted() || port.ask();
        if (!port.granted()) {
            tidy();
            return answered ? Result.DENIED : Result.NO_ANSWER;
        }
        port.store(true);
        return Result.ON;
    }

    /** 끈다. 안드로이드의 권한은 그대로 남는다 */
    public void turnOff() { port.store(false); }

    /**
     * 켬인데 권한이 없으면 끔으로 고친다. 그대로 두면 나중에 다른 까닭으로 권한을 다시 줄 때 묻지 않고 켜진다.
     *
     * @return 고쳤으면 참
     */
    public boolean tidy() {
        if (!port.stored() || port.granted()) return false;
        port.store(false);
        return true;
    }
}
