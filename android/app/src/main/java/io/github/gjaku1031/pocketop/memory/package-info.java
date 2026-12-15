/**
 * 모니터를 쓰는 동안 폰 메모리를 Pocketop 에 몰아주기 (#312).
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.memory.MemoryKeeper}: 언제 하는지 (모니터 꽂힘·30분 주기·빠짐). 본체는 {@code follow(Monitor)} 만 부른다 (모니터 module, #353).</li>
 * <li>{@link io.github.gjaku1031.pocketop.memory.MemoryTrim}: 셸 명령({@code am kill-all} 과 전후 MemAvailable)과 출력 읽기 (JVM 시험).</li>
 * </ul>
 * 셸 권한은 {@code pacesetter.PhoneCommand} (무선 디버깅 adb, ADR-0025). 게스트 쪽 가볍게 하기는 {@code guest/rootfs} 의
 * Chrome 정책 {@code /usr/local/share/pocketop/chrome-policy.json} (Chrome 을 깐 사람에게만 pocketop-chrome 이 넣는다) 과 {@code pocketop-desktop-light}.
 */
package io.github.gjaku1031.pocketop.memory;
