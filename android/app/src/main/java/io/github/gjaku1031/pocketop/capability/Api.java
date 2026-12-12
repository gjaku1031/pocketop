package io.github.gjaku1031.pocketop.capability;

import android.os.Build;

import androidx.annotation.ChecksSdkIntAtLeast;

/**
 * 안드로이드 판 검사 (결정 55). 공개 API 가 있는지는 판으로만 알 수 있어, 그런 API 를 부르기 바로 앞에서 묻는다.
 * 기능이 되는지는 여기가 아니라 {@link Capabilities} 에 묻는다. 어느 프로세스에서나 부른다.
 */
public final class Api {
    private Api() { }

    /** 판마다 규칙이 다른 순수 함수에 값으로 넘길 때 (예: {@code childlimit.ChildProcessLimit}). API 를 불러도 되는지는 아래로 묻는다 */
    public static int level() { return Build.VERSION.SDK_INT; }

    /** 31: 대체 주사율, 모니터의 제품 정보, SoC 이름, 통신 장치 고르기, {@code FLAG_MUTABLE} */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    public static boolean android12() { return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S; }

    /** 33: 레이어에 버퍼 올리기, 박자 소식(프레임 타임라인), 경로의 종류, 키의 자리로 키보드 배열 묻기 */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
    public static boolean android13() { return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU; }

    /** 34: 입력 사건의 ns 시각 */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    public static boolean android14() { return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE; }

    /** 35: 트랜잭션 완료 소식 */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.VANILLA_ICE_CREAM)
    public static boolean android15() { return Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM; }

    /** 36: 안드로이드가 마우스의 고해상도 휠 값을 쓴다 */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.BAKLAVA)
    public static boolean android16() { return Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA; }

    /** 37: 로컬 네트워크 권한 */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.CINNAMON_BUN)
    public static boolean android17() { return Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN; }
}
