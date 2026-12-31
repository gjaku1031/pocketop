package io.github.gjaku1031.pocketop.capability;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;

/** 기기마다 다른 것 하나. 로그와 보고에 이름으로 남는다: 이름을 바꾸지 않는다 */
public enum Capability {
    /** 우분투를 돌릴 가상 머신. 우분투가 가상 머신에서 도는 판의 표에만 있다 ({@link VmAbility}) */
    VIRTUAL_MACHINE(R.string.capability_vm),
    /** 기준 화면을 모니터로 (ADR-0025) */
    MONITOR_PACING(R.string.capability_monitor_pacing),
    /** 꽂는 순간 고주사율 (ADR-0030) */
    PLUG_HZ(R.string.capability_plug_hz),
    /** ⌘ 조합·Alt+Tab 받기 (F-19) */
    KEY_GRAB(R.string.capability_key_grab),
    /** DeX 가 모니터를 가져가지 않는다 (결정 57) */
    NO_DEX(R.string.capability_no_dex),
    /** 우분투와 컴포지터의 GPU 가속: Adreno 의 KGSL 을 Turnip 으로 (ADR-0006) */
    GPU(R.string.capability_gpu),
    /** 우분투의 영상을 폰의 하드웨어 해독기로 (ADR-0085) */
    VIDEO_DECODE(R.string.capability_video_decode),
    WIRELESS_DEBUGGING(R.string.capability_wireless),
    /** 안드로이드에서 고른 물리 키보드 배열을 읽을 수 있다 (결정 73·91). 안 되면 설정에서 직접 고른다 */
    KEYBOARD_LAYOUT(R.string.capability_keyboard_layout),
    /** 같은 망의 기기 찾기와 붙기: 페어링 포트, 집 안의 스트림 PC (안드로이드 17 의 로컬 네트워크 권한에 달렸다) */
    LOCAL_NETWORK(R.string.capability_local_network);

    @StringRes public final int label;

    Capability(int label) { this.label = label; }
}
