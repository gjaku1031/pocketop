package io.github.gjaku1031.pocketop.pacesetter;

import io.github.gjaku1031.pocketop.shellworker.WorkerOutputs;

/** 안드로이드 17 이 앱에 가릴 수 있는 디버깅 설정 셋 ({@code Settings.Global}, ADR-0076). 이름은 일꾼 상주가 읽는 것과 같다. */
public enum DebugFlag {
    /** USB 디버깅 */
    USB(WorkerOutputs.USB_SETTING),
    /** 무선 디버깅 (숨은 이름) */
    WIRELESS(WorkerOutputs.WIRELESS_SETTING),
    /** 개발자 옵션 */
    DEVELOPER(WorkerOutputs.DEVELOPER_SETTING);

    /** {@code Settings.Global} 의 열쇠 */
    final String setting;

    DebugFlag(String setting) { this.setting = setting; }
}
