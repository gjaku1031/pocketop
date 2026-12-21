/**
 * 연결 순간 경주 (docs/adr/0030, 조사 docs/research/external-display-120hz-2026-12.md): 모니터를 꽂는 순간
 * 퀄컴 디스플레이 HAL 에 목표 주사율(기본 120Hz)의 모드를 걸어, SurfaceFlinger 가 모니터를 처음부터 그 주사율로 읽게 한다 (F-01 을 둘러 간다).
 * <p>
 * <b>두 프로세스에서 돈다.</b>
 * <ul>
 * <li>셸 uid 의 상주 프로세스 ({@code app_process} 로 이 APK 의 {@link io.github.gjaku1031.pocketop.connectrace.ConnectRaceMain} 을 띄운다):
 *   {@link io.github.gjaku1031.pocketop.connectrace.RaceLoop}(폴링·고르기·걸기·판정의 순서, JVM 시험) ·
 *   {@link io.github.gjaku1031.pocketop.connectrace.ModePick}(모드 고르기) · {@link io.github.gjaku1031.pocketop.connectrace.QtiDisplayConfig}(HAL 바인더 호출) ·
 *   {@link io.github.gjaku1031.pocketop.connectrace.SamsungPlugHint}(화면보다 먼저 오는 USB·DP 신호: 빠른 폴링을 켤 때) ·
 *   {@link io.github.gjaku1031.pocketop.connectrace.Backoff}(못 버티는 모니터에서 물러나기, docs/adr/0075. 기억은 {@link io.github.gjaku1031.pocketop.connectrace.BackoffFiles},
 *   앱이 읽는 상태는 {@link io.github.gjaku1031.pocketop.connectrace.HeldBack}) ·
 *   {@link io.github.gjaku1031.pocketop.connectrace.Rehearsal}(예열용 가짜 연결) ·
 *   {@link io.github.gjaku1031.pocketop.door.Residents}(상주가 하나만 돌게). 앱 Context 가 없다: 안드로이드 프레임워크와 이 패키지,
 *   {@code pacesetter.SfDump} 만 쓴다.</li>
 * <li>Pocketop 앱 (메인 프로세스): {@link io.github.gjaku1031.pocketop.connectrace.ConnectRace} 가 Pocketop 의 셸 권한(게스트 adb, ADR-0025)으로
 *   상주를 띄우고 내리고 상태를 묻는다. 셸에 보낼 명령 줄은 {@link io.github.gjaku1031.pocketop.connectrace.RaceShell}.</li>
 * </ul>
 * 켜고 끄는 것과 목표는 Pocketop 설정 {@code monitorHz} (60 = 끔, 120(기본)·144·커스텀 정수 = 목표, {@code pocketop settings set}). 디버그 인텐트
 * {@code pocketop "debug race on [Hz] [us]|off|status"} 는 시험 값(목표·폴링)과 상태 보기 (docs/DEBUGGING.md "연결 순간 경주").
 */
package io.github.gjaku1031.pocketop.connectrace;
