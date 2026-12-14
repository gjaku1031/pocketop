/**
 * 데스크탑 위 막대의 연결·머신 칩 (#349, ADR-0031 결정 5): 게스트 ~/.ssh/config 의 머신(Host)들과 그 연결 상태.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.connect.SshHosts}: ssh 설정 글에서 머신 이름들을 고른다 (순수, JVM 시험).</li>
 * <li>{@link io.github.gjaku1031.pocketop.connect.SshCheck}: ssh 한 번의 끝(끝 코드·stderr·시간 넘김)을 상태 하나로 (순수, JVM 시험).</li>
 * <li>{@link io.github.gjaku1031.pocketop.connect.MachineCheck}: 게스트 ssh 를 머신마다 함께 돌려 상태·머신 정보를 메인 스레드로 넘긴다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.connect.GuestSsh}·{@link io.github.gjaku1031.pocketop.connect.MachineLink}: 게스트 ssh 인자, 머신마다 오래 사는 ssh 하나 (probe·지연, Windows 는 지연만).</li>
 * <li>{@link io.github.gjaku1031.pocketop.connect.MachineDirectory}: 연결 목록 창(보기만) 값을 뒤에서 미리 (45초, 창이 열리면 5초).</li>
 * <li>{@link io.github.gjaku1031.pocketop.connect.MachineProbe}·{@link io.github.gjaku1031.pocketop.connect.MachineStats}: 머신의 /proc 를 읽는 스크립트를 돌리고 그 출력을 값으로 (#372).</li>
 * <li>{@link io.github.gjaku1031.pocketop.connect.MachineWatch}·{@link io.github.gjaku1031.pocketop.connect.HerdrTarget}:
 *     위 막대 머신 칩 — herdr 로 마지막으로 붙은 머신(폰 터미널·데스크탑 터미널, #412)을 10초(창이 열리면 2초)마다 (#372).</li>
 * <li>{@link io.github.gjaku1031.pocketop.connect.MachineLines}: 연결 창의 머신 정보 줄 (#372).</li>
 * <li>{@link io.github.gjaku1031.pocketop.connect.HerdrAlert}·{@link io.github.gjaku1031.pocketop.connect.AgentList}: herdr 에이전트 알림이 어느 패인 것인지 머신의 herdr agent list 에서 찾는다 (#388).</li>
 * <li>{@link io.github.gjaku1031.pocketop.connect.AlertMute}: 머신에서 폰 알림을 끈 패인 이름들 (순수, JVM 시험).
 *     {@link io.github.gjaku1031.pocketop.connect.MachineAlerts}: 그 목록을 보고 고치는 명령({@code mcp.AlertCommands})이 받는 값.</li>
 * </ul>
 * 모니터 화면이 있는 동안만 읽기 전용 스크립트를 돌린다: 머신 목록은 45초(창이 열리면 5초), 머신 칩은 붙은 머신이 있을 때만 (ADR-0029 결정 7 의 예외, ADR-0031 결정 5).
 * 그리기는 {@code ui.ConnectDetail}·{@code ui.MachineDetail}, 값 모으기는 {@code DesktopBarFeed}.
 */
package io.github.gjaku1031.pocketop.connect;
