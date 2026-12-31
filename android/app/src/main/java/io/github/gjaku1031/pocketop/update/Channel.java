package io.github.gjaku1031.pocketop.update;

/**
 * 업데이트 채널 (결정 5·35, ADR-0039). {@link #STABLE} 과 {@link #DEV} 는 지금 판의 것이고 둘 다 release 종류에 같은 키라 오가도 덮어 깔린다.
 * {@link #AVF} 는 avf 판의 하나뿐인 채널이다: 앱 ID 가 달라 앞의 둘과는 어느 쪽으로도 덮어 깔리지 않는다.
 */
public enum Channel {
    /** 태그 vX.Y.Z. GitHub 의 latest 하나만 본다: 개발판이 쌓이면 마지막 안정판이 목록의 첫 쪽에서 밀려난다 */
    STABLE("v\\d+\\.\\d+\\.\\d+"),
    /** main 빌드 build-N. 목록에서 가장 큰 번호를 고른다 */
    DEV("build-\\d+"),
    /** 태그 avf-N. 목록에서 가장 큰 번호를 고른다. 지금 판은 이 모양을 모르므로 건너뛴다 */
    AVF("avf-\\d+");

    final java.util.regex.Pattern tag;

    Channel(String tag) { this.tag = java.util.regex.Pattern.compile(tag); }

    /**
     * 저장된 설정 값으로 지금 판의 채널을 고른다.
     *
     * @param stored {@code PocketopSettings.UPDATE_CHANNEL} 의 값 ("dev"·"stable", null 이어도 된다)
     * @return "dev" 면 개발판, 그 밖에는(모르는 값 포함) 안정판
     */
    public static Channel of(String stored) { return "dev".equals(stored) ? DEV : STABLE; }
}
