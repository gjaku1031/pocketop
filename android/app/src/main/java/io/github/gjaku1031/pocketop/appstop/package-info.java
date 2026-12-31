/**
 * 다른 앱 끄기의 셸 쪽 (일꾼 상주 안에서 돈다): 끌 앱을 폰에 물어 정하고({@link io.github.gjaku1031.pocketop.appstop.StopList}), 끄고, 다시 뜬 것을 또 끄고
 * ({@link io.github.gjaku1031.pocketop.appstop.StopRule}), 되돌린다({@link io.github.gjaku1031.pocketop.appstop.StopDesk}). 언제 하는지는 앱이 정한다: 지금은 avf 판의 데스크탑 전용 모드({@code only})만 쓴다.
 * 끄는 것은 {@code am stop-app} 뿐이다: 앱의 알람과 예약이 그대로 있고 폰을 다시 켜면 아무것도 남지 않는다. {@code force-stop} 과 사용 중지, 자료 지우기는 쓰지 않는다.
 */
package io.github.gjaku1031.pocketop.appstop;
