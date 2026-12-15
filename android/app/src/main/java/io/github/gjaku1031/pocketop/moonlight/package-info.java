/**
 * 문라이트: 스트림 PC(Windows + Apollo)의 화면을 받아 모니터 전체에 그린다 (모니터 앱 {@code moonlight}, ADR-0016, #15).
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.moonlight.MoonlightStream}: 스트림의 상태와 순서(페어링·연결·끊기·Surface 빌려 쓰기).
 *     세션이 가지고 Activity·Presentation 보다 오래 산다. 기기·상류 코드는 모른다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.moonlight.AndroidStreamEngine}: 위가 시키는 일을 상류 코드(모듈 {@code :moonlight},
 *     {@code com.limelight})와 안드로이드로 하는 adapter. 연결·디코더·와이파이 잠금·통계 로그.</li>
 * <li>{@link io.github.gjaku1031.pocketop.moonlight.StreamInput}: 스트림 PC 로 가는 키·마우스 (#85). 마우스 두 모드, PC 커서 켜고 끄기,
 *     끼인 키 막기. 무엇을 Pocketop 이 받고 무엇을 PC 로 보낼지는 {@code KeyRoute} 의 문라이트 갈래가 정한다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.moonlight.StreamPc}, {@link io.github.gjaku1031.pocketop.moonlight.StreamSettings}: 스트림 PC 한 대, 화질 설정.</li>
 * <li>{@link io.github.gjaku1031.pocketop.moonlight.FramePacer}: 자체 페이서 (#151·#217) — 디코더가 내놓은 프레임마다 SurfaceFlinger 가 집을 박자를 정한다.
 *     박자는 기준 화면의 것이고 Pocketop 이 기준 화면을 모니터로 건다 (ADR-0025): 스트림도 그 주사율로 받는다
 *     (모니터의 도는 주사율은 기준 화면 옆의 {@link io.github.gjaku1031.pocketop.pacesetter.ActualRefresh} 가 잰다, #408).</li>
 * <li>{@link io.github.gjaku1031.pocketop.moonlight.FrameTrace}: 프레임 흐름 기록 (#135) — 끊김이 어느 단계에서 생기는지 가른다.</li>
 * </ul>
 * 소리와 게임패드(#86)·클립보드(#87)·폰 화면 화면(#88)은 아직 없다. 붙일 자리는 각 클래스 주석에 적었다.
 */
package io.github.gjaku1031.pocketop.moonlight;
