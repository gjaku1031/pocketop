package io.github.gjaku1031.pocketop.usage;

/**
 * 폰 사용량 패널의 한 표본: 폰 쪽 수 ({@link UsageSampler} 가 2초마다 만든다). 모르는 값은 NaN·-1·null.
 * 배터리는 여기 없다 ({@link Battery}).
 */
public final class UsageSnapshot {
    /** CPU 사용률 %: 폰 전체(셸 /proc/stat), Pocketop(앱이 읽을 수 있는 제 프로세스, 폰 전체 용량 기준. 가상 머신은 들지 않는다) */
    public float phoneCpu = Float.NaN, pocketopCpu = Float.NaN;
    /** GPU 사용률 %: 폰 전체(퀄컴 KGSL gpubusy, 엑시노스는 셸 gpu_busy), Pocketop+우분투(셸 dumpsys gpu --gpuwork 의 Pocketop uid) */
    public float phoneGpu = Float.NaN, pocketopGpu = Float.NaN;
    /** 메모리 kB: 폰 전체와 쓰는 양(MemTotal − MemAvailable), 우분투(가상 머신에 준 메모리와 담은 스왑. 꺼져 있으면 0) */
    public long memTotalKb = -1, memUsedKb = -1, ubuntuKb = -1;
    /** 온도 °C: AP(셸이면 안드로이드 HAL 값, 아니면 삼성 AP 서미스터), 표면(HAL SKIN, 셸에서만) */
    public float apC = Float.NaN, skinC = Float.NaN;
    /** PowerManager.getCurrentThermalStatus (0 없음 ~ 6 꺼짐), 못 읽으면 -1 */
    public int thermalStatus = -1;
    /** 셸 권한 쪽이 돌지 않는 까닭 (null = 붙어 돈다) */
    public String shellNote;
}
