package io.github.gjaku1031.pocketop.vm;

/**
 * 우분투가 도는 동안 폰을 깨워 둘지. 폰이 자면 가상 머신도 함께 선다. 깨워 두는 것은 가상 머신을 쥔 프로세스다: 앱의 화면 쪽이 죽어도 우분투는 돌고,
 * 가상 머신이 없어지면 깨워 둘 까닭도 없어진다.
 * <p>
 * 켜고 끄는 동안은 늘 깨워 둔다. 켜진 뒤에는 모니터가 꽂혀 있거나 설정 '화면 꺼져도 세션 유지' 가 켜져 있을 때다. 한 스레드에서만 부른다.
 */
final class VmAwake {
    /** 폰을 깨워 두는 것 */
    interface Lock {
        void on();

        /** 조금 더 깨워 두었다가 놓는다: 가상 머신이 죽은 것이면 화면 쪽이 다시 켤 틈이 있어야 한다 */
        void offSoon();
    }

    private final Lock lock;
    private VmClient.State state = VmClient.State.OFF;
    private boolean monitor, setting = true, on;

    VmAwake(Lock lock) { this.lock = lock; }

    void state(VmClient.State now) {
        state = now;
        apply();
    }

    /** @param attached 모니터가 꽂혀 있는지 */
    void monitor(boolean attached) {
        monitor = attached;
        apply();
    }

    /** @param keep 모니터가 없어도 깨워 둘지 */
    void setting(boolean keep) {
        setting = keep;
        apply();
    }

    private void apply() {
        boolean want = switch (state) {
            case OFF, DIED -> false;
            case STARTING, STOPPING -> true;
            case UP -> monitor || setting;
        };
        if (want == on) return;
        on = want;
        if (want) lock.on();
        else lock.offSoon();
    }
}
