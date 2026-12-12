# DroidDeck 과 우리가 다른 점

2026-11-27 조사에서 지금도 남는 것만 적는다. 상류 코드를 새로 가져올 때 먼저 본다.

| 무엇 | DroidDeck | 우리 |
|---|---|---|
| 데스크탑의 한글 | 되지 않는다. KDE 안의 KWin 은 컴포지터의 text-input 을 쓰지 않아 글이 버려진다 | 앱에서 조합해 게스트의 `deck-ime` 로 넣는다 ([ADR-0008](../adr/0008-desktop-hangul-deck-ime.md)) |
| 외부 모니터의 박자 | 폰 화면의 vsync 를 따른다. 알려진 한계로 적혀 있다 | 모니터 박자를 따른다 ([ADR-0009](../adr/0009-frames-to-monitor.md), [ADR-0025](../adr/0025-monitor-pacesetter-guest-adb.md)) |
| 표시 시각 지정 | 폰 Choreographer 의 예정 시각을 레이어에 단다 | 달지 않는다. 다른 화면의 시계라 한 박자 밀린다 |
| 프레임 제한 | 앱이 건다 | 끈다 (`nativeSetFpsLimit(-1)`). 제한을 켜면 중첩 KWin 의 버퍼 반납이 쌓인다 |

**가져올 때 확인할 것**
- 게스트의 `XDG_RUNTIME_DIR` 를 치우는 코드는 `droiddeck-display-buffers` 소켓을 남겨야 한다. 지우면 zero-copy 가 조용히 꺼진다.
- KWin 이 제한된 프로토콜을 허락하는지는 `/proc/<pid>/exe` 로 정해진다. 훅을 바꾸면 이 값이 진짜 프로그램을 가리키는지 본다.
- 번들 PipeWire 의 환경 변수를 Plasma 세션에 내보내면 plasmashell 이 죽는다.
