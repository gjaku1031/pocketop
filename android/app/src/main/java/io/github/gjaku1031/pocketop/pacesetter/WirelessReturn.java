package io.github.gjaku1031.pocketop.pacesetter;

/**
 * 꺼진 무선 디버깅을 앱이 다시 켜는 규칙 (결정 50·69). 안드로이드는 폰을 다시 켜면 무선 디버깅을 끈다.
 * <ul>
 * <li>설정 '무선 디버깅 쓰기' 가 켜져 있고 페어링한 폰에서만. 꺼 두었으면 켜지도, 켜 달라고 알리지도 않는다.</li>
 * <li>폰을 켤 때마다 한 번: 그 뒤에 사람이 끈 것은 그대로 둔다 (은행 앱이 막아서 끈다, 사용자 12-09).</li>
 * <li>와이파이가 붙기를 기다린다: 없으면 안드로이드가 켜자마자 도로 끈다.</li>
 * <li>켜지 못했으면(권한 없음, 처음 보는 와이파이) 켜 달라고 한 번 알린다.</li>
 * <li>무선 디버깅 스스로 끄기가 꺼 둔 것이면(상주가 산다) 켜지도 알리지도 않는다 ({@link WirelessAutoOff#keepsOff}).</li>
 * </ul>
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 운영은 {@link AndroidWirelessReturn}. 메인 스레드에서 부른다
 */
final class WirelessReturn {
    interface Phone {
        /** 설정 '무선 디버깅 쓰기' */
        boolean use();
        boolean paired();
        /** 폰의 무선 디버깅이 켜져 있다 */
        boolean on();
        /** 켠다. 쓰지 못했으면 false */
        boolean turnOn();
        /** 이번에 폰을 켠 뒤로 이미 했다 */
        boolean done();
        void markDone();
        /** 와이파이가 붙으면 (붙어 있으면 바로) 한 번 r. 앞에 건 것은 지운다. null 이면 지우기만 */
        void whenWifi(Runnable r);
        void later(long ms, Runnable r);
        /** 켜 달라는 알림 */
        void ask();
        /** 무선 디버깅 스스로 끄기가 꺼 두었고 상주가 산다: 켤 까닭이 없다 */
        boolean keptOff();
    }

    /** 켠 뒤 안드로이드가 도로 끄지 않았는지 볼 때까지. 끄는 것은 시스템의 한 메시지 안이라 넉넉하다 */
    static final long CHECK_MS = 5_000;

    private final Phone phone;

    WirelessReturn(Phone phone) { this.phone = phone; }

    /** Pocketop 이 떴다 */
    void start() { if (!phone.done()) wait(phone.use()); }

    /** 설정이 바뀌었다: 쓰겠다고 한 것은 지금 켜 달라는 뜻이기도 하다 */
    void useChanged() { wait(phone.use()); }

    private void wait(boolean use) { phone.whenWifi(use && phone.paired() ? this::bringBack : null); }

    private void bringBack() {
        if (!phone.use()) return;
        phone.markDone();
        if (phone.on() || phone.keptOff()) return;
        if (!phone.turnOn()) { phone.ask(); return; }
        phone.later(CHECK_MS, () -> { if (phone.use() && !phone.on() && !phone.keptOff()) phone.ask(); });
    }
}
