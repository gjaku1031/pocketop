/**
 * 폰 출력: 폰 화면을 우분투 데스크탑의 둘째 출력으로 쓴다 (모니터 옆의 확장 모니터, ADR-0081).
 * <p>
 * 게스트 KWin 은 출력 둘(WL-0 모니터, WL-1 폰)로 뜨고, 컴포지터가 WL-1 의 창을 폰 화면의 Surface 에 올린다
 * (waylandcomp 의 "폰 출력" 절). 배치·방향은 KDE 의 디스플레이 설정이 맡고, 앱은 그 배치를 읽어 마우스를 넘긴다.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputSize}: 모니터 해상도를 기준으로 폰 출력의 크기</li>
 * <li>{@link io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputLayout}: 두 출력의 배치 (게스트가 적은 한 줄)</li>
 * <li>{@link io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputPointer}: 두 출력에 걸친 마우스 자리</li>
 * <li>{@link io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputLife}: 언제 켜지고 꺼지는지, 데스크탑을 언제 다시 띄우는지</li>
 * </ul>
 * 넷 다 안드로이드 없이 시험한다. 폰 화면을 덮는 일은 화면 층에 있다:
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.screen.phone.PhoneOutput}: 켜고 끄기 (타일·단축키·명령이 부른다)</li>
 * <li>{@link io.github.gjaku1031.pocketop.screen.phone.PhoneOutputView}: 폰 화면에 보이는 것 (Surface·터치·커서)</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.phoneoutput;
