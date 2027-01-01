package io.github.gjaku1031.pocketop.capability;

/**
 * 기기에서 읽은 그대로의 값.
 *
 * @param sfdo    기준 화면을 바꾸는 셸 도구
 * @param hal     퀄컴의 AIDL 디스플레이 HAL. 앱은 볼 수 없어 셸이 답하기 전에는 {@link Found#UNKNOWN}
 * @param kgsl    Adreno 의 커널 장치
 * @param metaKey 삼성의 키 잡기 API
 * @param dex     삼성 DeX 가 있는 폰
 * @param wifi    무선 디버깅은 와이파이로만 붙는다
 * @param layouts 키의 자리로 그 키보드의 배열을 묻는 API (안드로이드 13 부터, {@code input.KeyLocations})
 * @param videoDecode 영상 하드웨어 해독을 실기로 확인한 모델. 가상 머신 판에서는 영상 칩이 있는 폰 ({@link Gpu#videoDecode})
 * @param localNetwork 로컬 네트워크를 쓸 수 있다 ({@link LocalNetwork}). 도는 중에 바뀐다
 */
record Readings(Found sfdo, Found hal, Found kgsl, boolean metaKey, boolean dex, boolean wifi, boolean layouts, boolean videoDecode, boolean localNetwork) {
    enum Found { YES, NO, UNKNOWN }

    /** 셸이 본 것으로 바꾼다. 셸도 모른 것은 그대로 */
    Readings with(ShellAnswer a) {
        return new Readings(a.sfdo() == Found.UNKNOWN ? sfdo : a.sfdo(), a.hal() == Found.UNKNOWN ? hal : a.hal(), kgsl, metaKey, dex, wifi, layouts, videoDecode, localNetwork);
    }

    Readings localNetwork(boolean allowed) { return new Readings(sfdo, hal, kgsl, metaKey, dex, wifi, layouts, videoDecode, allowed); }
}
