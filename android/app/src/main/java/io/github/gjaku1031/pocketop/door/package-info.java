/**
 * 셸 uid 상주 셋(연결 순간 경주 {@code connectrace}, 입력 {@code shellinput}, 일꾼 {@code shellworker})이 함께 쓰는 문 (ADR-0030 결정 2, ADR-0074).
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.door.DoorAuth}: 문에서 서로를 확인하는 법 (상대 uid, 서명, 시한).</li>
 * <li>{@link io.github.gjaku1031.pocketop.door.DoorKey}·{@link io.github.gjaku1031.pocketop.door.DoorKeys}: 앱의 Keystore 서명과 상주가 받는 공개 키, 상주의 제 키.
 * 공개 키를 내주는 Provider 는 매니페스트의 진입점이라 {@code connectrace.DoorKeyProvider} 에 남는다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.door.ResidentMain}: 상주 진입점의 뼈대 (하나만 돌기, 떨어져 나오기, 내리기). {@link io.github.gjaku1031.pocketop.door.Residents}: 누가 물러나는지.
 * {@link io.github.gjaku1031.pocketop.door.LegacyResident}: 앞 판 상주를 갈아 치우는 길.</li>
 * <li>{@link io.github.gjaku1031.pocketop.door.ResidentShell}: 앱이 상주를 띄우고 내리는 셸 한 줄. {@link io.github.gjaku1031.pocketop.door.EarlyExit}: 띄운 직후 죽었는지.</li>
 * <li>{@link io.github.gjaku1031.pocketop.door.ShellFile}: 셸 폴더의 작은 글 파일 (포트·공개 키·상태 한 줄). {@link io.github.gjaku1031.pocketop.door.Program}: 셸 프로그램 하나를 시한 안에.
 * {@link io.github.gjaku1031.pocketop.door.ShellPhone}: {@code /system/bin} 의 프로그램과 {@code /proc}, 앱이 아직 도는지.</li>
 * <li>{@link io.github.gjaku1031.pocketop.door.DumpableCheck}: 문 좁히기가 기대는 dumpable 을 앱이 시작할 때 한 번 본다.</li>
 * </ul>
 * 상주 프로세스에서도 돈다: 앱 Context 에 기대는 것은 앱 쪽 메서드만이다.
 */
package io.github.gjaku1031.pocketop.door;
