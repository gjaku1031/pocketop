package io.github.gjaku1031.pocketop.pacesetter;

import java.util.function.Consumer;

/**
 * Wi-Fi 가 붙을 때 상주가 없으면 다시 띄우는 규칙 (ADR-0076). 무선 디버깅은 Wi-Fi 가 있어야 문을 연다. 폰을 켠 뒤 Wi-Fi 가 늦게 붙으면 앱 시작 때의
 * 띄우기는 이미 실패했고, 설정값이 켜진 채면 "켜짐" 소식도 오지 않아 모니터를 꽂을 때까지 상주가 없다: 그 꽂음은 60Hz 다.
 * <p>
 * Wi-Fi 가 붙은 뒤 정해 둔 때({@link #TRIES_MS})에만 보고 끝낸다. 문이 Wi-Fi 보다 조금 늦게 열려서 세 번이다. 늘 도는 고리는 없다.
 * 상주가 다 답하면 아무것도 하지 않는다. 안드로이드 클래스를 쓰지 않는다 (단위 시험, 운영은 {@link AndroidWirelessReturn}). 메인 스레드에서.
 */
final class WifiArrival {
    interface Phone {
        /** 무선 디버깅을 쓰기로 했고 페어링했다 */
        boolean use();
        Known wireless();
        void later(long ms, Runnable r);
        /** 답하지 않는 상주의 이름을 뒷 스레드에서 알아내 메인 스레드에서 준다 (다 답하면 null) */
        void missing(Consumer<String> then);
        /** 없는 상주를 띄운다 */
        void launch(String missing);
    }

    /** 앞의 것이 끝나고 다음에 볼 때까지 (ms) */
    static final long[] TRIES_MS = {4_000, 11_000, 30_000};

    private final Phone phone;
    /** 붙을 때마다 는다: 그 사이 다시 붙었으면 앞의 것은 그만둔다 */
    private int arrivals;

    WifiArrival(Phone phone) { this.phone = phone; }

    /** Wi-Fi 가 붙었다 */
    void arrived() { look(++arrivals, 0); }

    private void look(int arrival, int n) {
        if (n == TRIES_MS.length) return;
        phone.later(TRIES_MS[n], () -> {
            if (arrival != arrivals || !phone.use() || phone.wireless() == Known.OFF) return;
            phone.missing(missing -> {
                if (missing == null || arrival != arrivals || !phone.use()) return;
                phone.launch(missing);
                look(arrival, n + 1);
            });
        });
    }
}
