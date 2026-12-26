package io.github.gjaku1031.pocketop.screen.phone;

/**
 * 폰 화면의 갱신을 언제 돌리는가: 화면이 보이고(onStart~onStop) 어두운 덮개가 없을 때만.
 * 폰 화면 끄기(ADR-0080)는 안드로이드가 폰이 켜진 줄 알게 두므로 onStop 이 오지 않는다. 그래서 덮개를 따로 듣는다.
 * 소리 페이지의 음량 듣기도 여기서 같이 정한다: 앱 Context 에 걸리는 것이라 화면이 사라질 때 스스로 떼어지지 않는다.
 * 안드로이드 클래스를 쓰지 않는다. 메인 스레드 전용
 */
final class PhoneAwake {
    /** 시킬 일. 바뀔 때만 부른다 */
    interface Port {
        /** 위젯을 돌린다 */
        void wake();
        /** 위젯을 멈춘다 */
        void rest();
        /** 음량 듣기를 켜고 끈다 */
        void volume(boolean on);
    }

    private final Port port;
    private boolean started, dark, audio, awake, listening;

    PhoneAwake(Port port) { this.port = port; }

    /** 화면이 보이거나(onStart) 사라졌다(onStop) */
    void started(boolean on) { started = on; settle(); }

    /** 어두운 덮개가 얹혔거나 걷혔다 */
    void dark(boolean on) { dark = on; settle(); }

    /** 지금 페이지가 소리 페이지인지 */
    void audio(boolean on) { audio = on; settle(); }

    boolean started() { return started; }
    boolean dark() { return dark; }
    /** 보이고 밝다 */
    boolean awake() { return awake; }

    private void settle() {
        boolean now = started && !dark;
        if (now != awake) {
            awake = now;
            if (now) port.wake(); else port.rest();
        }
        boolean hear = awake && audio;
        if (hear == listening) return;
        listening = hear;
        port.volume(hear);
    }
}
