/**
 * 모니터를 쓰는 동안 폰 메모리를 Pocketop 에 몰아주기 (#312).
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.memory.MemoryKeeper}: 언제 하는지 (모니터 꽂힘·30분 주기·빠짐). 본체는 {@code follow(Monitor)} 만 부른다 (모니터 module, #353).</li>
 * <li>{@link io.github.gjaku1031.pocketop.memory.MemoryTrim}: 셸 명령({@code am kill-all} 과 전후 MemAvailable)과 출력 읽기 (JVM 시험).</li>
 * </ul>
 * 셸 권한은 {@code pacesetter.PhoneCommand} (무선 디버깅 adb, ADR-0025). 게스트 쪽 가볍게 하기는 {@code guest/rootfs} 의
 * {@code pocketop-desktop-light}. Chrome 의 메모리 절약 정책은 확장 chrome 이 넣는다 (앱 0.5.4 까지는 앱이 넣었다, #187).
 */
package io.github.gjaku1031.pocketop.memory;
