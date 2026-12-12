package io.github.gjaku1031.pocketop.usage;

/**
 * 폰 덱 시계 줄 끝의 배터리 (#464, 사용자 12-08·12-09): 맥 배터리처럼 배터리 모양 안에 퍼센트 숫자, 그 옆에 충전 아이콘 하나.
 * 사용량 패널의 배터리 줄은 없앴다. 그리기({@code ui.BatteryView})는 이 값을 그대로 그린다. 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 * <ul>
 * <li>안 꽂힘 → 아이콘 옆에 아무것도 없음. 꽂혀서 충전됨 → 회색 번개. 꽂혔는데 충전 안 됨 → 빨간 빗금 콘센트.</li>
 * <li>삼성 배터리 보호 한도에서 멈춤 → 회색 콘센트 (빗금 없음: 일부러 멈춘 것). 꽉 참 → 아이콘만.</li>
 * <li>값 모름 → 숨김. {@value #LOW_PCT}% 이하 → 숫자 빨강.</li>
 * </ul>
 *
 * @param visible 그릴지 (배터리 값을 모르면 false)
 * @param number  배터리 안의 숫자 ('82', % 없이)
 * @param level   채움 0~1
 * @param low     숫자를 빨강으로
 * @param glyph   옆 아이콘
 */
public record BatteryBadge(boolean visible, String number, float level, boolean low, Glyph glyph) {
    /** 배터리 옆 아이콘: 내장 Nerd 글리프 (메인 기술 결정 #464) */
    public enum Glyph {
        NONE(""),
        /** 충전 중: nf-md-lightning_bolt, 회색 */
        BOLT("\udb85\udc0b"),
        /** 꽂혔는데 충전 안 됨: nf-md-power_plug_off, 빨강 */
        PLUG_OFF("\udb81\udea6"),
        /** 삼성 배터리 보호 한도에서 멈춤: nf-md-power_plug, 회색 */
        PLUG("\udb81\udea5");

        public final String text;
        Glyph(String text) { this.text = text; }

        /** 빨강으로 그릴 아이콘 (아니면 회색) */
        public boolean alarm() { return this == PLUG_OFF; }
    }

    /** 이 % 이하면 숫자를 빨강으로 (사용자 12-08 결정 10) */
    public static final int LOW_PCT = 15;

    public static final BatteryBadge HIDDEN = new BatteryBadge(false, "", 0, false, Glyph.NONE);

    /** 배터리 % (모르면 음수)와 충전 상태로 */
    public static BatteryBadge of(int pct, UsageSnapshot.Charge charge) {
        if (pct < 0) return HIDDEN;
        int p = Math.min(100, pct);
        return new BatteryBadge(true, String.valueOf(p), p / 100f, p <= LOW_PCT, glyph(charge));
    }

    static Glyph glyph(UsageSnapshot.Charge c) {
        switch (c) {
            case CHARGING: return Glyph.BOLT;
            case PLUGGED_IDLE: return Glyph.PLUG_OFF;
            case PROTECTED: return Glyph.PLUG;
            default: return Glyph.NONE;   // 안 꽂힘·꽉 참(아이콘만)·모름
        }
    }
}
