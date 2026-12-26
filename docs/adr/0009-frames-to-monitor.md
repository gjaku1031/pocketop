# 0009. 모니터로 프레임 내기: 복사 없이, 표시 시각은 지정하지 않고, 커밋하는 즉시

- 상태: 채택 (2026-11-29). 이전 저장소의 0009·0010·0019 를 합쳤다. 코드 주석의 ADR-0010·ADR-0019 도 이 글이다

## 결정
1. **복사 없이 낸다 (zero-copy).** 컴포지터를 시작하기 전에 `nativeSetZeroCopy(true)`·`nativeSetDisplayBufferDriver(true)` 를 부른다. 게스트의 DD-Turnip 이 `/run/pocketop/droiddeck-display-buffers` 로 화면용 버퍼를 받아 그리고, 컴포지터는 그 버퍼를 SurfaceControl 레이어로 올린다.
2. **표시 시각은 지정하지 않는다.** `nativeFrameTimeline(present, deadline, 0)` 처럼 주기에 0 을 준다. DroidDeck 은 폰 화면에 그려서 폰의 프레임 타임라인을 쓰지만, 우리는 시계가 다른 모니터에 그린다. 지정하면 같은 조건에서 끊김이 52번, 끄면 10~12번이었다.
3. **새 프레임은 커밋하는 즉시 올린다 (`commit`, 기본).** 박자는 모니터 시계를 재서 낸다 (`cpp/pocketoppace`). 끊김이 분당 14 안팎에서 6 안팎으로 줄었다.
   - `on`(박자에만 올림)은 새 프레임이 박자를 기다려 Chrome 이 49fps 로 떨어진다. `off`(폰 박자)와 함께 비교용으로만 남겼다. 디버그 명령 `debug pace off|on|commit`.

## 모니터 시계를 믿는 조건
- 시계의 근거는 화면 레이어의 release fence 다. 새 버퍼를 올릴 때 받는 "이전 버퍼의 release fence" 는 새 버퍼가 모니터에 나타나는 vsync 에 신호된다.
- 폰 화면이 120Hz 면 이 fence 를 GPU 가 폰 박자에 신호해서 믿을 수 없다 ([F-24](../FINDINGS.md#f-24)). 시계가 서지 않으면 폰 박자로 돈다.
- 화면 모드가 말하는 주사율은 출발점일 뿐이다. 잰 간격으로 고친다.
- 기준 화면을 모니터로 건 동안([0025](0025-monitor-pacesetter-guest-adb.md))은 폰 박자가 곧 모니터 박자다. 그때 `commit` 이 무엇을 더하는지, 표시 시각을 지정하는 편이 나은지는 다시 재지 않았다.

## 주의
- `/run/pocketop` 을 치우는 스크립트를 만들 때 `droiddeck-display-buffers` 소켓을 지우지 않는다.
- 버퍼는 표시 release fence 뒤에 돌아온다 (약 2 주기). 3장 swapchain 은 40fps 로 떨어질 수 있다.
- 우리가 상류 파일에 건 자리에는 `Pocketop:` 주석이 있다. 나머지는 상류에 없는 `cpp/pocketoppace/` 에 둔다.
