/**
 * 폰 사용량 패널 (#283·#464): 폰 화면 오른쪽 칸 시계 아래의 CPU·GPU·메모리 막대와 온도·문라이트 스트림 줄, 시계 줄 끝 배터리({@link io.github.gjaku1031.pocketop.usage.BatteryBadge}).
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.usage.UsageSampler}: 2초마다 폰 쪽 수를 모은다 (앱이 바로 읽는 것 + 셸 권한 쪽 {@link io.github.gjaku1031.pocketop.usage.ShellUsage}).</li>
 * <li>{@link io.github.gjaku1031.pocketop.usage.UsageMath}·{@link io.github.gjaku1031.pocketop.usage.UsageRows}: 읽은 글을 수로, 수를 보일 줄로 (순수, JVM 시험).</li>
 * </ul>
 * 그리기는 {@code ui.UsageView}, 묶기는 {@code UsagePanel}. 구조는 docs/ARCHITECTURE.md "폰 사용량 패널".
 */
package io.github.gjaku1031.pocketop.usage;
