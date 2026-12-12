/**
 * 안드로이드가 데스크탑의 프로그램을 죽이지 않게: 자식 프로세스 한도 풀기 (#21).
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.childlimit.ChildProcessLimitKeeper}: 언제 하는지 (모니터 꽂힘·페어링 직후·기준 화면 걸림). 본체는 {@code follow} 만 부른다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit}: 값 판정과 셸 명령, 출력 읽기 (JVM 시험). DroidDeck 의 것을 옮겼다.</li>
 * </ul>
 * 셸 권한은 {@code pacesetter.PhoneCommand} (무선 디버깅 adb, ADR-0025). 무선 디버깅 없이 한도를 피하는 길(상류의 handoff)은 #73.
 */
package io.github.gjaku1031.pocketop.childlimit;
