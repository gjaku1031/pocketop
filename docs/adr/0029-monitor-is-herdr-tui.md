# 0029. 모니터 터미널과 ssh 머신

- 상태: **대체됨** (2026-12-07, [0031](0031-monitor-is-desktop-and-moonlight.md)). 모니터 터미널은 없다. 머신에 붙는 기능은 ssh config 확장이 된다 (결정 67·82)

남는 원칙 (ssh 쪽 코드와 확장에 그대로 적용):
- 붙는 머신에는 아무것도 깔지 않는다. 상태를 볼 때는 읽기만 하는 스크립트를 ssh 로 흘려보낸다 (`guest/assets/linux/pocketop-machine-probe`).
- 앱은 머신을 따로 기록하지 않는다. 게스트의 `~/.ssh/config` 가 원본이다.
