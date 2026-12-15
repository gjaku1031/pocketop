package io.github.gjaku1031.pocketop.pacesetter;

import android.content.SharedPreferences;

/** 페어링 기록({@link PairingRecord})의 저장소 adapter: 앱 저장소 {@code pocketop-pacesetter} (마지막 포트 {@link AdbPorts} 와 같은 곳) */
final class PairingPrefs implements PairingRecord.Store {
    static final String PAIRED = "paired";
    /** 이 폰에서 페어링된 적이 있다 (#456). '페어링함' 이 풀려도 남는다 */
    static final String PAIRED_ONCE = "pairedOnce";

    private final SharedPreferences prefs;

    PairingPrefs(SharedPreferences prefs) { this.prefs = prefs; }

    @Override public boolean paired() { return prefs.getBoolean(PAIRED, false); }
    @Override public Boolean pairedOnce() { return prefs.contains(PAIRED_ONCE) ? prefs.getBoolean(PAIRED_ONCE, false) : null; }
    @Override public void write(boolean paired, boolean pairedOnce) {
        prefs.edit().putBoolean(PAIRED, paired).putBoolean(PAIRED_ONCE, pairedOnce).apply();
    }
}
