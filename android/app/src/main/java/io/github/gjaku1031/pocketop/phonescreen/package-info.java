/**
 * 모니터로 일하는 동안 폰 화면을 끄거나 어둡게 한다 (docs/adr/0080). 앱의 메인 프로세스 쪽이다.
 * <ul>
 * <li>규칙은 {@link io.github.gjaku1031.pocketop.phonescreen.PhoneDark} (순수 자바): 언제 끄고, 무엇에 켜고, 켜지지 않으면 어떻게 하나.</li>
 * <li>안드로이드와 일꾼 상주에 닿는 일은 {@link io.github.gjaku1031.pocketop.phonescreen.PhoneDarkFeed}.</li>
 * </ul>
 * 패널을 실제로 끄고 지키는 것은 셸 uid 쪽의 {@code panel} 패키지다. 상주가 없으면 덮개와 최저 밝기만 건다.
 */
package io.github.gjaku1031.pocketop.phonescreen;
