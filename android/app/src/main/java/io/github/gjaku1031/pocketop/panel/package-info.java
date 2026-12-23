/**
 * 폰 패널만 끄고 되살리기 (docs/adr/0080). <b>모두 셸 uid 의 프로세스에서 돈다</b>: 앱이 쓰는 것은 상태 줄({@link io.github.gjaku1031.pocketop.panel.PanelState})뿐이다.
 * <ul>
 * <li>짧은 프로세스 {@link io.github.gjaku1031.pocketop.panel.PanelPowerMain}: 패널의 전원을 한 번 바꾸고 끝난다. 불러오다 죽을 수 있는 시스템
 *   라이브러리는 여기에만 있다.</li>
 * <li>지킴이 {@link io.github.gjaku1031.pocketop.panel.PanelGuardMain}: 끄기를 맡고, 꺼진 동안만 산다. 앱·상주·모니터·입력을 지켜보다 켠다.
 *   규칙은 {@link io.github.gjaku1031.pocketop.panel.PanelGuard} (순수 자바).</li>
 * <li>일꾼 상주 안의 {@link io.github.gjaku1031.pocketop.panel.PanelDesk}: 지킴이를 띄우고, 지킴이가 켜지 않고 죽으면 대신 켠다.</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.panel;
