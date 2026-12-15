package io.github.gjaku1031.pocketop.capability;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;

/** 기기마다 다른 것 하나. 로그와 보고에 이름으로 남는다: 이름을 바꾸지 않는다 */
public enum Capability {
    /** 기준 화면을 모니터로 (ADR-0025) */
    MONITOR_PACING(R.string.capability_monitor_pacing, PocketopSettings.PACESETTER),
    /** 꽂는 순간 고주사율 (ADR-0030) */
    PLUG_HZ(R.string.capability_plug_hz, PocketopSettings.MONITOR_HZ),
    /** ⌘ 조합·Alt+Tab 받기 (F-19) */
    KEY_GRAB(R.string.capability_key_grab, null),
    /** DeX 가 모니터를 가져가지 않는다 (결정 57) */
    NO_DEX(R.string.capability_no_dex, null),
    /** 우분투와 컴포지터의 GPU 가속: Adreno 의 KGSL 을 Turnip 으로 (ADR-0006) */
    GPU(R.string.capability_gpu, null),
    WIRELESS_DEBUGGING(R.string.capability_wireless, null),
    /** 안드로이드에서 고른 물리 키보드 배열을 읽을 수 있다 (결정 73·91). 안 되면 설정에서 직접 고른다 */
    KEYBOARD_LAYOUT(R.string.capability_keyboard_layout, null),
    /** 같은 망의 기기 찾기와 붙기: 페어링 포트, 집 안의 스트림 PC (#110) */
    LOCAL_NETWORK(R.string.capability_local_network, null);

    @StringRes public final int label;
    /** 이것이 안 되면 뜻이 없는 설정 키. 없으면 null */
    public final String setting;

    Capability(int label, String setting) { this.label = label; this.setting = setting; }

    /** 그 설정이 기대는 능력. 없으면 null */
    public static Capability ofSetting(String key) {
        for (Capability c : values()) if (key.equals(c.setting)) return c;
        return null;
    }
}
