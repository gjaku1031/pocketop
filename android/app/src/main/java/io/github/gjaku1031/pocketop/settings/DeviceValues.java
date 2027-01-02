package io.github.gjaku1031.pocketop.settings;

import java.util.Map;
import java.util.Set;

/**
 * 이 폰의 값: 백업에 담지도, 백업에서 넣지도 않는 설정 저장소(SharedPreferences)와 열쇠. 한 곳의 목록이다.
 * 이 폰에서 얻은 것(무선 디버깅 페어링, 물어본 권한, 이번 부팅에 한 일), 이 폰의 열쇠로 묶인 비밀값, 사람이 이 폰의 화면에서 켠 것이라서
 * 다른 폰의 백업에서 옮겨 오면 뜻이 없거나, 사람이 꺼 둔 것을 돌아서 켠다. 예: {@code pocketop-pacesetter} 의 {@code paired}·
 * {@code wirelessReturnBoot} 를 넣으면 다시 뜬 앱이 꺼 둔 무선 디버깅을 켠다 (리뷰 B1). 옛 백업에 들어 있어도 넣지 않는다.
 * 화면에서 사람이 한 복원과 명령으로 시작한 복원이 같다.
 * <p>
 * 앱이 쓰는 저장소는 모두 {@link #STORES}(이 폰) 아니면 {@link #CARRIED}(옮김) 에 있어야 한다: 단위 시험 DeviceValuesTest 가
 * 소스의 저장소 이름을 모아 견준다. 새 저장소를 만들면 어느 쪽인지 여기 적는다.
 * 안드로이드 API 를 쓰지 않는다.
 */
public final class DeviceValues {
    /**
     * 통째로 이 폰의 것인 저장소.
     * <ul>
     * <li>{@code pocketop-update}: 앞 판(0.5.x)의 업데이트 토큰 자리. 0.6.0 은 쓰지 않고 앱이 뜰 때 지운다 ({@code update.RetiredUpdateToken}, 결정 132). 옛 백업에 들어 있어도 넣지 않게 남긴다</li>
     * <li>{@code pocketop-backup}: 마지막 백업 (guest.LastBackup)</li>
     * <li>{@code pocketop-later}: 종료 때 하기로 한 일</li>
     * <li>{@code pocketop-guide}: 설치 가이드를 어디까지 했는지</li>
     * <li>{@code pocketop-pacesetter}: 무선 디버깅 페어링({@code paired}·{@code pairedOnce}), 이번 부팅에 무선 디버깅을 다시 켰는지({@code wirelessReturnBoot}), adb 포트</li>
     * <li>{@code setup}: 이 폰에서 물어본 권한</li>
     * <li>{@code pocketop-off}: 종료 타일로 꺼 두었는지</li>
     * <li>{@code pocketop-connect-race}: 모니터 연결 경주의 시험 값 (앞 판의 클립보드 토큰은 ADR-0074 로 지운다)</li>
     * <li>{@code pocketop-capability}: 이 폰의 기기 능력 검사 결과</li>
     * <li>{@code pocketop-shell-input}: 입력 상주를 띄운 표시 (앞 판의 토큰은 앞 판 상주를 끝낼 때까지만)</li>
     * <li>{@code pocketop-shell-worker}: 앞 판 일꾼 상주의 토큰 (앞 판 상주를 끝낼 때까지만, ADR-0074)</li>
     * <li>{@code gui-pace}: 컴포지터 박자 시험 값 (디버그)</li>
     * <li>{@code gui-phone-output}: 폰 출력의 크기 (이 폰의 화면과 모니터에서 나온다). 있으면 데스크탑을 출력 둘로 띄운다</li>
     * <li>{@code pocketop-opened}: 화면 켜 두기의 이번 부팅·설치 표시</li>
     * <li>{@code wine-finish}: 이 판의 Wine 설치 마저 하기를 몇 번 했는지</li>
     * <li>{@code kwin-update}: 이 판에서 고친 KWin 을 몇 번 깔아 보았는지 (ADR-0084)</li>
     * <li>{@code pocketop-ports}: 사람이 이 폰에서 바깥에 열도록 허용한 우분투의 포트 (avf 판)</li>
     * <li>{@code pocketop-only}: 데스크탑 전용 모드. 이 폰의 앱 이름과, 막아 두어 풀어야 할 앱</li>
     * <li>{@code pocketop-cpu}: CPU 성능. 이 폰의 절전 모드를 되돌려야 하는지</li>
     * </ul>
     */
    public static final Set<String> STORES = Set.of("pocketop-update", "pocketop-backup", "pocketop-later", "pocketop-guide",
            "pocketop-pacesetter", "setup", "pocketop-off", "pocketop-connect-race", "pocketop-capability", "pocketop-shell-input", "pocketop-shell-worker",
            "gui-pace", "gui-phone-output", "pocketop-opened", "wine-finish", "kwin-update", "pocketop-ports", "pocketop-only", "pocketop-cpu");

    /** 옮기는 저장소의 이 폰 열쇠: 개발자 옵션 (사람이 이 폰의 화면에서 켠다). 옛 크래시 보고의 동의는 물러난 열쇠다 ({@code PocketopSettings.RETIRED}) */
    public static final Map<String, Set<String>> KEYS = Map.of("pocketop", Set.of(PocketopSettings.DEVELOPER));

    /** 백업이 옮기는 저장소: Pocketop 설정({@link #KEYS} 빼고), 문라이트(PC 목록·페어링·기기 ID: 새 폰에서도 같은 PC 에 붙게) */
    public static final Set<String> CARRIED = Set.of("pocketop", "moonlight");

    private DeviceValues() { }

    /**
     * @param store 저장소 이름
     * @return 통째로 이 폰의 것이면 true
     */
    public static boolean store(String store) { return STORES.contains(store); }

    /**
     * @param store 저장소 이름
     * @param key   열쇠
     * @return 이 폰의 값이면 true (저장소가 통째로 이 폰의 것이어도)
     */
    public static boolean value(String store, String key) { return store(store) || KEYS.getOrDefault(store, Set.of()).contains(key); }
}
