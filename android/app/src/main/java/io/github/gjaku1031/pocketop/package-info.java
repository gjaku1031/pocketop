/**
 * Pocketop 앱 뼈대.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.PocketopActivity}: 폰 화면(폰 화면)과 키·마우스 입력의 중심. 모니터 앱(ubuntu·moonlight)을 고르고 입력을 그쪽으로 보낸다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.screen.monitor.MonitorPresentation}: 모니터 화면(Presentation). 우분투 GUI·문라이트 영상용 SurfaceView, 모니터 안내({@link io.github.gjaku1031.pocketop.monitorapp.MonitorNotice}), 오버레이({@link io.github.gjaku1031.pocketop.screen.monitor.OverlayView}).</li>
 * <li>{@link io.github.gjaku1031.pocketop.screen.monitor.PocketopCursor}: Pocketop 커서 module. 커서의 자리·모양과 그릴 곳(커서 레이어 {@link io.github.gjaku1031.pocketop.screen.monitor.CursorLayer}·{@link io.github.gjaku1031.pocketop.screen.monitor.CursorSprite} / 오버레이), #443.</li>
 * <li>{@link io.github.gjaku1031.pocketop.screen.phone.PhoneScreen}: 폰 화면 (뷰와 타일 누름의 할 일 하기). 페이지별 타일·누름 → 할 일은 {@link io.github.gjaku1031.pocketop.screen.phone.PhoneScreenTiles}.</li>
 * <li>{@link io.github.gjaku1031.pocketop.DesktopBarFeed}: 데스크탑 위 막대의 값 (칩·창 셋, ADR-0031 결정 5).</li>
 * <li>{@link io.github.gjaku1031.pocketop.session.Session}: 세션. Activity 보다 오래 사는 상태(폰 터미널의 셸·모니터 앱·문라이트 스트림·알림·브라우저 열기)와 붙기·떨어지기 순서.</li>
 * <li>{@link io.github.gjaku1031.pocketop.PocketopService}: 포그라운드 유지 (프로세스와 세션을 붙잡아 둔다).</li>
 * </ul>
 * 진입점 클래스 이름은 매니페스트·홈 화면 바로가기·디버그 인텐트가 쓰므로 옮기지 않는다.
 */
package io.github.gjaku1031.pocketop;
