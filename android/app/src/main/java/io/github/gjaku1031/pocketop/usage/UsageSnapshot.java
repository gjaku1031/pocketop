package io.github.gjaku1031.pocketop.usage;

/**
 * 폰 사용량 패널(#283)의 한 표본: 폰 쪽 수 ({@link UsageSampler} 가 2초마다 만든다). 모르는 값은 NaN·-1·null.
 * 배터리는 패널이 아니라 시계 줄 끝의 배터리 아이콘이 그린다 ({@link BatteryBadge}, #464).
 */
public final class UsageSnapshot {
    /**
     * 충전 상태. PLUGGED_IDLE = 꽂혀 있는데 충전되지 않음 (12-01: 모니터에 꽂힌 채 충전 안 된 구간이 있었다),
     * PROTECTED = 꽂혀 있는데 삼성 배터리 보호 한도에서 일부러 멈춤 (#464 결정 10: 빨간 경고가 아니라 회색)
     */
    public enum Charge { CHARGING, FULL, PLUGGED_IDLE, PROTECTED, BATTERY, UNKNOWN }

    /**
     * 삼성 배터리 보호 설정 키 ({@code Settings.Global}): 켬(1 이상)·끔, 멈추는 한도 %. 12-09 05시 실측 (밤새 모니터 USB 에 꽂힌 S24U):
     * protect_battery=1, battery_protection_threshold=90, battery_protection_recharge_level=95, {@code dumpsys battery} 는
     * USB powered true · status 4(NOT_CHARGING) · level 89. 한도(90)에서 멈춘 뒤 한도보다 1% 아래까지 떨어져 머물렀다
     */
    public static final String PROTECT_BATTERY_KEY = "protect_battery", PROTECT_THRESHOLD_KEY = "battery_protection_threshold";
    /** 한도 키가 없는 One UI 에서 쓸 한도 % (삼성 '최대' 보호의 기본 80%) */
    public static final int DEFAULT_PROTECT_THRESHOLD = 80;
    /** 멈춘 뒤 한도 아래로 떨어져 머무는 폭 %: 실측은 1% 아래(89/90), 한 칸 더 여유를 둔다 */
    static final int PROTECT_SLACK_PCT = 2;

    /**
     * BatteryManager 값으로 충전 상태. 꽂혔는데 충전 안 됨(NOT_CHARGING)이고 배터리 보호가 켜져 있고 한도 − {@value #PROTECT_SLACK_PCT} 이상이면
     * 보호로 멈춤 (회색, 사용자 12-08 '가려지면'). 그 밖에 꽂혔는데 충전·꽉 참이 아니면 충전 안 됨 (빨강).
     * threshold 는 설정 값, 키가 없으면(-1 등) {@value #DEFAULT_PROTECT_THRESHOLD}
     */
    public static Charge charge(boolean charging, boolean full, boolean plugged, boolean notCharging, boolean unknown,
                                int protectBattery, int threshold, int pct) {
        if (charging) return Charge.CHARGING;
        if (full) return Charge.FULL;
        if (plugged) {
            int limit = threshold > 0 ? threshold : DEFAULT_PROTECT_THRESHOLD;
            return notCharging && protectBattery > 0 && pct >= limit - PROTECT_SLACK_PCT ? Charge.PROTECTED : Charge.PLUGGED_IDLE;
        }
        return unknown ? Charge.UNKNOWN : Charge.BATTERY;
    }

    /** CPU 사용률 %: 폰 전체(셸 /proc/stat), Deck+우분투(Deck uid 의 프로세스 모두, 폰 전체 용량 기준) */
    public float phoneCpu = Float.NaN, deckCpu = Float.NaN;
    /** GPU 사용률 %: 폰 전체(KGSL gpubusy), Deck+우분투(셸 dumpsys gpu --gpuwork 의 Deck uid) */
    public float phoneGpu = Float.NaN, deckGpu = Float.NaN;
    /** 메모리 kB: 폰 전체와 쓰는 양(MemTotal − MemAvailable), 우분투(게스트 프로세스의 상주 합) */
    public long memTotalKb = -1, memUsedKb = -1, ubuntuKb = -1;
    /** 온도 °C: AP(셸이면 안드로이드 HAL 값, 아니면 삼성 AP 서미스터), 표면(HAL SKIN, 셸에서만) */
    public float apC = Float.NaN, skinC = Float.NaN;
    /** PowerManager.getCurrentThermalStatus (0 없음 ~ 6 꺼짐), 못 읽으면 -1 */
    public int thermalStatus = -1;
    public int batteryPct = -1;
    public Charge charge = Charge.UNKNOWN;
    /** 배터리로 드는 전류 mA (+ 충전, − 방전). 모르면 null */
    public Integer currentMa;
    /** 삼성 배터리 보호 설정 원값 ({@link #PROTECT_BATTERY_KEY}·{@link #PROTECT_THRESHOLD_KEY}), 없으면 -1 */
    public int protectBattery = -1, protectThreshold = -1;
    /** 셸 권한 쪽이 돌지 않는 까닭 (null = 붙어 돈다) */
    public String shellNote;
}
