package io.github.gjaku1031.pocketop.usage;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;

import java.util.function.Consumer;

/**
 * 폰 배터리의 지금 값. 시스템이 알릴 때만 읽는다 ({@link #watch}). 사용량 표본({@link UsageSampler})과 나눈 까닭은, 처음 설치는
 * 배터리만 보이는데 표본을 돌리면 2초마다 /proc 를 훑고 셸 권한을 쓰기 때문이다.
 *
 * @param pct       % (모르면 -1)
 * @param charge    충전 상태 ({@link Charge})
 * @param protect   삼성 배터리 보호 설정 원값 ({@link #PROTECT_KEY}), 없으면 -1
 * @param threshold 그 한도 원값 ({@link #PROTECT_THRESHOLD_KEY}), 없으면 -1
 * @param currentMa 배터리로 드는 전류 mA (+ 충전, − 방전). 모르면 null
 */
public record Battery(int pct, Charge charge, int protect, int threshold, Integer currentMa) {
    /**
     * 충전 상태. PLUGGED_IDLE = 꽂혀 있는데 충전되지 않음 (12-01: 모니터에 꽂힌 채 충전 안 된 구간이 있었다),
     * PROTECTED = 꽂혀 있는데 삼성 배터리 보호 한도에서 일부러 멈춤 (고장이 아니라 사용자가 고른 것이라 빨간 경고가 아니라 회색)
     */
    public enum Charge { CHARGING, FULL, PLUGGED_IDLE, PROTECTED, BATTERY, UNKNOWN }

    /**
     * 삼성 배터리 보호 설정 키 ({@code Settings.Global}): 켬(1 이상)·끔, 멈추는 한도 %. 12-09 05시 실측 (밤새 모니터 USB 에 꽂힌 S24U):
     * protect_battery=1, battery_protection_threshold=90, battery_protection_recharge_level=95, {@code dumpsys battery} 는
     * USB powered true · status 4(NOT_CHARGING) · level 89. 한도(90)에서 멈춘 뒤 한도보다 1% 아래까지 떨어져 머물렀다
     */
    private static final String PROTECT_KEY = "protect_battery", PROTECT_THRESHOLD_KEY = "battery_protection_threshold";
    /** 한도 키가 없는 One UI 에서 쓸 한도 % (삼성 '최대' 보호의 기본 80%) */
    private static final int DEFAULT_THRESHOLD = 80;
    /** 멈춘 뒤 한도 아래로 떨어져 머무는 폭 %: 실측은 1% 아래(89/90), 한 칸 더 여유를 둔다 */
    private static final int SLACK_PCT = 2;

    /**
     * BatteryManager 값으로 충전 상태. 꽂혔는데 충전 안 됨(NOT_CHARGING)이고 배터리 보호가 켜져 있고 한도 − {@value #SLACK_PCT} 이상이면
     * 보호로 멈춤 (회색, 사용자 12-08 '가려지면'). 그 밖에 꽂혔는데 충전·꽉 참이 아니면 충전 안 됨 (빨강).
     * threshold 는 설정 값, 키가 없으면(-1 등) {@value #DEFAULT_THRESHOLD}
     */
    static Charge charge(boolean charging, boolean full, boolean plugged, boolean notCharging, boolean unknown, int protect, int threshold, int pct) {
        if (charging) return Charge.CHARGING;
        if (full) return Charge.FULL;
        if (plugged) {
            int limit = threshold > 0 ? threshold : DEFAULT_THRESHOLD;
            return notCharging && protect > 0 && pct >= limit - SLACK_PCT ? Charge.PROTECTED : Charge.PLUGGED_IDLE;
        }
        return unknown ? Charge.UNKNOWN : Charge.BATTERY;
    }

    /**
     * 배터리를 듣기 시작한다: 지금 값을 곧바로 한 번, 그 뒤 시스템이 알릴 때마다 메인 스레드에서 out 에 준다.
     * 폰 화면 위젯({@code widget.WidgetSources})이 보이는 동안 쓴다.
     *
     * @param c   아무 Context. 그 앱 Context 에 receiver 를 건다
     * @param out 값을 받을 곳 (메인 스레드)
     * @return 부르면 그만 듣는다 (한 번만 부른다: 두 번 부르면 unregisterReceiver 가 던진다)
     */
    public static Runnable watch(Context c, Consumer<Battery> out) {
        Context app = c.getApplicationContext();
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent i) { out.accept(of(app, i)); }
        };
        Intent now = app.registerReceiver(r, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));   // 마지막 방송이 남아 있어 바로 온다
        if (now != null) out.accept(of(app, now));
        return () -> app.unregisterReceiver(r);
    }

    private static Battery of(Context app, Intent b) {
        int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int pct = level >= 0 && scale > 0 ? Math.round(level * 100f / scale) : -1;
        int status = b.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
        boolean plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        android.content.ContentResolver cr = app.getContentResolver();
        int protect = android.provider.Settings.Global.getInt(cr, PROTECT_KEY, -1);
        int threshold = android.provider.Settings.Global.getInt(cr, PROTECT_THRESHOLD_KEY, -1);
        Charge charge = charge(status == BatteryManager.BATTERY_STATUS_CHARGING, status == BatteryManager.BATTERY_STATUS_FULL,
                plugged, status == BatteryManager.BATTERY_STATUS_NOT_CHARGING, status == BatteryManager.BATTERY_STATUS_UNKNOWN, protect, threshold, pct);
        BatteryManager bm = app.getSystemService(BatteryManager.class);
        int ua = bm == null ? 0 : bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        // 모르면 Integer.MIN_VALUE (또는 0). 단위는 µA (+ 충전)
        return new Battery(pct, charge, protect, threshold, ua != Integer.MIN_VALUE && ua != 0 ? Math.round(ua / 1000f) : null);
    }
}
