/**
 * 게스트 herdr (ADR-0029, #332, ADR-0031 결정 4): 데스크탑 터미널·폰 터미널은 게스트 셸이고, 사용자가 머신 이름을 치면 {@code pocketop-herdr <이름>} = {@code herdr --remote <이름>}.
 * Pocketop 은 그 준비만 한다 (GuestHerdr: herdr 받기·터미널 알림 줄·~/.bashrc 의 alias 블록). 대상 머신에 Pocketop 은 아무것도 깔지 않는다.
 * herdr 알림은 pocketop-herdr 의 pty 거르개가 빼내 {@link io.github.gjaku1031.pocketop.herdr.GuestAlerts}(@pocketop-alert)로 보낸다 (#412).
 */
package io.github.gjaku1031.pocketop.herdr;
