# 0026. 설정은 MCP 로, 폰은 손으로 누를 것만

- 상태: **대체됨** (2026-12-09, 결정 12·13·14·15·35·41). 설정 화면, 설치 가이드, 앱 안 알림을 되살린다. 알림은 [ADR-0034](../../adr/0034-pocketop-notices-phone-modal.md), 설정 화면은 [ADR-0035](../../adr/0035-settings-screen-same-commands.md), 설치 가이드는 [ADR-0043](../../adr/0043-setup-guide-chains-existing-parts.md)

혼자 쓰던 때의 결정이다. 설정 화면과 설치 화면을 없애고 관리는 MCP 로만 했다. 설정 화면에 아직 없는 항목은 지금도 MCP 로만 바꾼다.

남는 원칙:
- 같은 일의 길이 둘이면 몸통은 하나다. 설정 화면·MCP·디버그 인텐트가 같은 명령 코어(`mcp.Commands`)를 부른다.
- 홈에는 그 자리에서 손으로 누를 것을 둔다. 사람이 알아야 할 상태는 폰 머리줄의 짧은 글로 보인다 (`PhoneHeadline`).
- 사용자에게 보이는 글은 할 일이 있는 화면을 가리킨다. "Claude 에게 …" 나 "adb 로 …" 로 안내하면 CI 가 막는다 (`tools/ci/error-text-check.py`, [ADR-0035](../../adr/0035-settings-screen-same-commands.md) 결정 11).
