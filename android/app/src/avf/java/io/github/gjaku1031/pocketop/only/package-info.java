/**
 * 데스크탑 전용 모드 (docs/avf/DESIGN.md "데스크탑 전용 모드"): 데스크탑을 쓰는 동안 다른 앱을 끈다. 끄고 되돌리는 일은 셸 쪽의
 * {@link io.github.gjaku1031.pocketop.appstop} 이 하고, 여기는 언제 하는지({@link io.github.gjaku1031.pocketop.only.OnlyMode})와 무엇을 남길지, 화면과 명령에 낼 말을 맡는다.
 */
package io.github.gjaku1031.pocketop.only;
