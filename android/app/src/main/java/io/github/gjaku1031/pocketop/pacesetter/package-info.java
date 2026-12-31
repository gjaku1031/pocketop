/**
 * 기준 화면을 모니터로 (docs/adr/0025): 모니터를 꽂을 때마다 Pocketop 이 게스트 우분투의 adb 로 이 폰의 무선 디버깅에 붙어
 * {@code sfdo force-pacesetter <모니터>} 를 건다. 뽑으면 푼다.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.pacesetter.Monitor}: 모니터 module. 모니터가 꽂혔는지·어느 화면인지·기준 화면이 모니터인지, 바뀔 때만 알림
 *     (안드로이드 없이, JVM 시험). 안드로이드 adapter 는 {@link io.github.gjaku1031.pocketop.pacesetter.MonitorFeed} (DisplayManager 리스너 하나,
 *     기준 화면 관찰자). Presentation 화면 조회와 '기준 화면 = 모니터' 판단은 여기 한 곳이다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter}: 언제 거는지(모니터 연결·무선 디버깅 켜짐·Pocketop 시작), 상태, 페어링·알림.</li>
 * <li>{@link io.github.gjaku1031.pocketop.pacesetter.PacesetterFlow}: 걸기·확인·풀기·페어링의 순서 (안드로이드 없이, JVM 시험).</li>
 * <li>{@link io.github.gjaku1031.pocketop.pacesetter.PhoneLink}: 이 폰에 붙은 연결 하나를 모두가 나눠 쓴다: 붙기·찾기, 언제 끊을지 (안드로이드 없이,
 *     JVM 시험). 기기 쪽은 {@link io.github.gjaku1031.pocketop.pacesetter.PhoneLinkFeed}.</li>
 * <li>{@link io.github.gjaku1031.pocketop.pacesetter.KeyExpiry}: 페어링한 키가 7일 뒤에 풀리지 않게 0 을 넣는 때. 기기 쪽은
 *     {@link io.github.gjaku1031.pocketop.pacesetter.AndroidKeyExpiry}.</li>
 * <li>{@link io.github.gjaku1031.pocketop.pacesetter.AdbCommands}·{@link io.github.gjaku1031.pocketop.pacesetter.SfDump}: adb 인자·출력, dumpsys SurfaceFlinger 읽기.</li>
 * <li>{@link io.github.gjaku1031.pocketop.pacesetter.LocalAdb}: adb 실행 (유닉스 소켓 서버, 키는 files/pacesetter-adb). 우분투 안의 adb 는
 *     {@link io.github.gjaku1031.pocketop.pacesetter.GuestAdb}, 앱에 담긴 adb 는 {@code AppAdb} (avf 판, docs/adr/0086).</li>
 * <li>{@link io.github.gjaku1031.pocketop.pacesetter.AdbPorts}: 무선 디버깅 포트 찾기. NsdManager 로 듣고
 *     ({@link io.github.gjaku1031.pocketop.pacesetter.ServiceSearch}), 들리지 않으면 127.0.0.1 을 훑는다
 *     ({@link io.github.gjaku1031.pocketop.pacesetter.LocalAdbd}).</li>
 * <li>{@link io.github.gjaku1031.pocketop.pacesetter.PhoneShell}: 같은 연결로 폰에서 오래 도는 셸 하나 (폰 사용량 패널).</li>
 * <li>{@link io.github.gjaku1031.pocketop.pacesetter.ActualRefresh}: 모니터의 도는 주사율 (F-39). 기준 화면·모니터의 모드·박자를 쥐고 값과 바뀜
 *     소식을 낸다 (안드로이드 없이, JVM 시험). 잴 때 쓰는 것: {@link io.github.gjaku1031.pocketop.pacesetter.BeatMeter}(박자 길이),
 *     {@link io.github.gjaku1031.pocketop.pacesetter.MonitorRate}(박자를 이름 주사율에 견주기). 안드로이드 adapter 는
 *     {@link io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed} (모니터 module 구독자·Choreographer). 문라이트·게스트 KWin·마우스
 *     지연 기록이 이것만 본다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.pacesetter.PairingReceiver}: 알림의 코드 입력. 상태·다시 걸기·켜기/끄기·페어링 시작은 명령 pocketop pacesetter,
 *     기준 화면이 모니터가 아니면 폰 머리줄이 알린다 (타일은 없앰).</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.pacesetter;
