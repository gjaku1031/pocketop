/**
 * 모니터를 쓰는 동안 폰의 메모리가 모자라면 뒤 앱 정리하기.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.memory.MemoryKeeper}: 모니터가 켜져 있는 동안 남은 메모리를 보고, 정리를 셸에 맡긴다. 본체는 {@code follow(Monitor)} 만 부른다 (Activity 없이 모니터 module 에 붙는다).</li>
 * <li>{@code MemoryNeed}: 지금 정리할지의 판단: 기준선과 쉬는 시간 (JVM 시험).</li>
 * <li>{@link io.github.gjaku1031.pocketop.memory.MemoryHost}: 판이 꽂는 것: 더 높은 기준선, 뒤 앱을 이미 끄고 있는지.</li>
 * <li>{@link io.github.gjaku1031.pocketop.memory.MemoryTrim}: 셸 명령({@code am kill-all} 과 전후 MemAvailable)과 출력 읽기 (JVM 시험).</li>
 * </ul>
 * 셸 권한은 {@code pacesetter.PhoneCommand} (무선 디버깅 adb, ADR-0025). 게스트 쪽 가볍게 하기는 {@code guest/rootfs} 의
 * {@code pocketop-desktop-light}. Chrome 의 메모리 절약 정책은 0.5.5 부터 넣지 않는다 (결정 105).
 */
package io.github.gjaku1031.pocketop.memory;
