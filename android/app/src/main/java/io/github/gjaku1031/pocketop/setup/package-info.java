/**
 * 처음 실행 마법사의 권한 단계 (#230 → #303, ADR-0026).
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.setup.SetupActivity}: 알림·배터리 최적화 제외·앱 설치 권한. 빠졌을 때만 뜬다.
 *     우분투 설치는 adb(디버그 인텐트 {@code gui "guest …"})로, 갱신은 Claude 가 MCP 로 — 둘 다 {@link io.github.gjaku1031.pocketop.guest.GuestInstall} 이 한다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.setup.SetupPrefs}: 자동 시작을 골랐는지.</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.setup;
