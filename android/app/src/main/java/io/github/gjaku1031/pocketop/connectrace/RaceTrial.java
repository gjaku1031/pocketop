package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 연결 순간 경주의 이 기기 시험 값 (#270): 상주의 목표 주사율과 폴링 간격. 디버그 인텐트 {@code race "on [목표Hz] [폴링us]"} 로만
 * 바꾸고, Pocketop 설정 {@code monitorHz} 가 바뀌면(MCP {@code settings set}·전체 설정) 지워 기본값으로 돌린다 (#270 리뷰: 시험 값이
 * 남으면 설정으로 다시 켜도 예전 목표로 돈다). 목표의 기본값은 그 설정의 주사율이다 (#389: 60·120·144·커스텀). #270 전의 켬·끔 키({@value #OLD_ON})는 이제 Pocketop 설정이라 열 때 지운다 — 일부러다:
 * 예전에 꺼 둔 기기도 새 기본(120 = 켬)으로 간다 (ADR-0030).
 * <p>
 * 안드로이드 클래스를 쓰지 않는다 (단위 테스트). 운영의 저장소는 SharedPreferences {@value ConnectRace#PREFS}
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
final class RaceTrial {
    static final String OLD_ON = "on", HZ = "hz", POLL_US = "pollUs";

    /** 값을 두는 곳 */
    interface Store {
        boolean has(String key);
        int getInt(String key, int fallback);
        void putInt(String key, int value);
        void remove(String key);
    }

    private final Store store;
    /** Pocketop 설정의 모니터 주사율 (목표의 기본값) */
    private final java.util.function.IntSupplier settingHz;

    RaceTrial(Store store, java.util.function.IntSupplier settingHz) {
        this.store = store;
        this.settingHz = settingHz;
        if (store.has(OLD_ON)) store.remove(OLD_ON);
    }

    /** 목표 주사율: 디버그로 정한 값, 없으면 Pocketop 설정의 것 */
    int hz() { return store.getInt(HZ, settingHz.getAsInt()); }
    int pollUs() { return store.getInt(POLL_US, RaceShell.DEFAULT_POLL_US); }

    /** 디버그 인텐트로 정한 값이 남아 있다 */
    boolean chosen() { return store.has(HZ) || store.has(POLL_US); }

    /** 디버그 인텐트 {@code race "on …"} 의 값. hz 가 0 이면 목표는 정하지 않는다 (Pocketop 설정의 것) */
    void choose(int hz, int pollUs) {
        if (hz > 0) store.putInt(HZ, hz);
        else store.remove(HZ);
        store.putInt(POLL_US, pollUs);
    }

    /** Pocketop 설정이 바뀜: 정한 값을 지운다. 지운 것이 있었으면 true */
    boolean settingChanged() {
        if (!chosen()) return false;
        store.remove(HZ);
        store.remove(POLL_US);
        return true;
    }

    /** "목표 120Hz, 폴링 1000us" (디버그로 정한 값이면 " (디버그 값)") */
    String text() {
        return "목표 " + hz() + "Hz, 폴링 " + pollUs() + "us" + (chosen() ? " (디버그 값)" : "");
    }
}
