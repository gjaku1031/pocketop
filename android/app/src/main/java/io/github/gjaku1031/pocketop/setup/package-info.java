/**
 * 처음 실행: 설치 가이드의 차례 (#24, ADR-0043)와 권한 (#230 → #303).
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.setup.Guide}: 단계와 어디까지 갔는지. 화면은 {@code GuideActivity} 다 (설정 명령과 백업을 불러 바깥 패키지에 있다).</li>
 * <li>{@link io.github.gjaku1031.pocketop.setup.SetupActivity}: 가이드를 마친 뒤 빠진 권한. 가이드와 {@link io.github.gjaku1031.pocketop.screen.guide.PermissionRows} 를 같이 쓴다.</li>
 * </ul>
 * 까는 일은 여기 없다: {@link io.github.gjaku1031.pocketop.guest.GuestInstall}.
 */
package io.github.gjaku1031.pocketop.setup;
