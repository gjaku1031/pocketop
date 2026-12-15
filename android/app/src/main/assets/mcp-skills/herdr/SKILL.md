---
name: herdr
description: Pocketop 우분투에서 ssh 머신에 herdr 로 붙기와 패인별 폰 알림을 MCP 도구로 다룬다. 사용자가 터미널 머신을 더하거나, 머신 이름으로 붙는 것이 안 되거나, 어떤 패인의 폰 알림을 끄고 켜 달라고 할 때 쓴다.
---
# 머신 붙기 (herdr)

Pocketop 은 머신을 기록하지 않는다. 데스크탑의 터미널(ghostty)·폰 터미널은 게스트 셸이고, 사용자가 머신 이름(게스트 `~/.ssh/config` 의 Host)을 치면 `herdr --remote <이름>` 이 뜬다 (Pocketop 이 만든 alias).
1. 머신을 더하려면 게스트 `~/.ssh/config` 에 Host 와 키를 적고, 게스트 셸에서 `ssh <이름> true` 가 되는지 본다 (호스트 키 확인도 여기서).
2. 새 셸부터 그 이름이 alias 가 된다. 같은 이름의 명령이 이미 있으면 alias 를 만들지 않는다: `pocketop-herdr <이름>` 으로.

## 패인별 폰 알림
- `alerts_list [machine]` 이 머신마다 에이전트 패인, 알림이 꺼졌는지, 끄기 목록에 적힌 이름을 준다.
- 끄기 `alerts_mute machine pane`, 켜기 `alerts_unmute machine pane`. `worker-*` 처럼 묶을 수 있고, 묶음으로 껐으면 켤 때도 그 묶음을 준다.
- 원본은 머신의 `~/.config/pocketop/alert-mute` (한 줄에 이름 하나, `#` 은 메모)다. 다음 알림부터 듣는다.
