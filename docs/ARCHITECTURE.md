# 구조

지금 코드가 어떻게 나뉘고 무엇이 어디로 흐르는지 적는다. 까닭은 [ADR](adr/README.md), 낱말은 [용어집](../GLOSSARY.md)에 있다.
아래의 Java 이름은 `io.github.gjaku1031.pocketop` 아래의 것이다. 클래스마다의 자세한 규칙은 그 파일의 주석에 있다.

## 프로세스

| 프로세스 | 하는 일 |
|---|---|
| 메인 | 폰 화면, 모니터 화면(`MonitorPresentation`), 입력, 세션(`Session`), 게임 스트리밍, 카메라·마이크, MCP 서버, 우분투 설치·백업, 업데이트 |
| `:wayland` | `gui/GuiService`: 컴포지터, 데스크탑 실행, pulseaudio, 소리 내기. 컴포지터를 멈출 수 없어 끝낼 때 프로세스째 내린다. 메인이 죽어도 남아 다시 뜬 메인이 이어 쓴다 ([F-62](FINDINGS.md#f-62)) |
| 셸 uid 상주 | `connectrace/ConnectRaceMain`: 모니터를 꽂는 순간 고주사율을 건다 ([ADR-0030](adr/0030-connect-race-resident-shell-process.md)) |
| 셸 uid 입력 상주 | `shellinput/ShellInputMain`: 바깥 키보드·마우스를 직접 읽고 독점해 메인에 넘긴다 ([ADR-0037](adr/0037-input-read-in-shell.md)). 메인의 `shellinput.ShellInput` 이 띄우고 붙는다 (기본 끔) |
| 게스트 | `files/linuxfs` 의 우분투 프로그램들. 앱과 같은 uid 로 돈다 |

- `PocketopService`(포그라운드)가 메인 프로세스와 **세션**을 붙잡는다. 화면(`PocketopActivity`)을 닫아도 세션은 이어진다. 화면은 세션에 붙고 떨어질 뿐이다.
- 메인과 `:wayland` 는 Binder 로 말한다 (`GuiClient` → `GuiService`, 코드는 `GuiService` 의 `T_*`).
- **`:wayland` 에서 `Session.get()` 같은 "프로세스마다 하나" 접근자를 부르면 빈 객체가 새로 생긴다.** 컴파일도 시험도 통과하고 폰에서만 아무 일이 안 난다. `tools/ci/process-check.py` 가 막는다. 메인의 상태는 Binder 로 넘긴다.

## 화면

```
데스크탑   KDE 앱 ─▶ 중첩 KWin ──dmabuf──▶ 컴포지터(:wayland) ──복사 없이 레이어로──▶ SurfaceFlinger ─▶ 모니터
스트리밍   스트림 PC ──망──▶ MediaCodec 디코더(메인) ──SurfaceView──▶ SurfaceFlinger ─▶ 모니터
```

- 게스트 GPU 는 zink → DD-Turnip → KGSL 이다. 컴포지터는 따로 adrenotools 로 올린 Turnip 을 쓴다 ([ADR-0006](adr/0006-guest-gpu-path.md)).
- 컴포지터를 켤 때 `nativeSetFpsLimit(-1)`·`nativeSetZeroCopy(true)`·`nativeSetDisplayBufferDriver(true)` 를 빠뜨리면 안 된다.
- 레이어는 위에서부터 모니터 창(평소 비어 합성에서 빠진다), 커서 레이어, 화면 레이어다. 셋이 다 보이면 GPU 합성으로 떨어져 느려진다 ([F-23](FINDINGS.md#f-23)).
- 모니터 창에 그리는 것은 모니터 안내, 모니터 모달, 검색창, 구석 알림뿐이고 모두 떠 있는 동안만 뷰가 있다. 늘 보이는 것을 모니터 창에 더하지 않는다.
- 게스트의 `/run/pocketop` 은 앱의 `files/.wayland-rt` 다. 소켓과 파이프가 여기 있다.

**모니터 앱**(`MonitorApps`)은 데스크탑과 문라이트 중 무엇이 앞인지 정한다. 앱마다 다른 일은 `DesktopApp`·`MoonlightApp` 이 한다. Ctrl+Alt+Shift+Q 는 켜져 있는 다음 앱으로 간다. 켜져 있는지는 앱마다 답한다 (`Adapter.switchable`, [ADR-0031](adr/0031-monitor-is-desktop-and-moonlight.md)). 데스크탑을 보일 수 없으면 `MonitorNotice` 가 까닭을 정해 안내 화면을 띄운다. 백업이나 우분투 다시 깔기는 `MonitorApps.hold(까닭)` 으로 데스크탑을 내린다.

## 모니터와 주사율

```
DisplayManager ─┐
기준 화면 상태 ──┴▶ MonitorFeed ─▶ Monitor ─▶ 모니터 화면 띄우기 · 기준 화면 걸기 · 도는 주사율 · 메모리 정리 · 스트리밍
```

- "모니터가 꽂혔나, 기준 화면이 모니터인가" 는 `pacesetter/Monitor` 한 곳만 판단한다. 다른 곳에서 화면 목록을 따로 묻지 않는다.
- **케이블 안내** (`CableHelp`): 안드로이드는 케이블의 종류도 영상이 되는지도 알려 주지 않는다. 그래서 판정하지 않고, 외부 화면이 없으면 모니터를 쓰는 화면(데스크탑·게임 스트리밍 페이지, 설정의 모니터 묶음)에 확인할 차례를 둔다. USB-C 에 꽂힌 것이 보이는지(`UsbPlug`)는 충전기와 가르지 못해 글만 바꾸고 창이나 알림을 스스로 띄우지 않는다.
- **기준 화면 걸기** (`MonitorPacesetter` → `PacesetterFlow` → `GuestAdb`): 게스트의 adb 가 이 폰의 무선 디버깅에 붙어 `sfdo force-pacesetter` 를 부른다. 모니터가 빠지면 푼다 ([ADR-0025](adr/0025-monitor-pacesetter-guest-adb.md)).
- **도는 주사율** (`ActualRefresh`): 모니터가 실제로 도는 Hz 는 이 값 하나다. `Display` 가 말하는 값은 틀릴 수 있다 ([F-39](FINDINGS.md#f-39)). 기준 화면이 모니터일 때 잰 박자가 모드나 SF 가 확인한 주사율과 1% 안이면 그 박자를 쓴다. 스트리밍 요청, 게스트 KWin, 지연 기록이 모두 이것을 본다.
- **메모리 정리** (`memory/MemoryKeeper`): 모니터가 꽂히고 10초 뒤, 그 뒤 30분마다 셸 권한으로 `am kill-all` 을 한 번 부른다. 쉬는 앱만 내린다. 데스크탑이 쉬는 앱으로 보이지 않게, 화면 없이 되살아난 세션 서비스는 `:wayland` 를 묶어 둔다 (`gui/CompositorHold`, [F-150](FINDINGS.md#f-150)).
- **무선 디버깅 연결** (`pacesetter/PhoneLink`): 셸을 쓰는 일은 모두 연결 하나를 나눠 쓴다. 모니터가 꽂힌 동안은 끊지 않고, 그 밖에는 쓰고 나서 30초 뒤에 닫는다. 일마다 따로 붙으면 안드로이드가 그때마다 알림을 띄운다 ([F-153](FINDINGS.md#f-153)). 메인 프로세스에서만 쓴다.
- **무선 디버깅 쓰기** (설정 `wirelessDebugging`): 끄면 위의 일이 모두 붙지 않는다. 막는 자리는 `PhoneShell.blocked` 와 `PacesetterFlow.turnedOff` 둘이다. 새로 셸을 쓰는 일은 `PhoneCommand` 나 `PhoneShell` 로 붙어야 이 스위치를 따른다. 폰을 켠 뒤 다시 켜는 규칙은 `WirelessReturn`.
- **자식 프로세스 한도** (`childlimit/ChildProcessLimitKeeper`): 안드로이드 12 부터 시스템은 앱의 자식 프로세스를 32개까지만 두고 넘으면 오래된 것부터 죽인다. KDE 는 쉴 때도 그쯤이라, 모니터가 꽂힐 때와 페어링 직후에 셸 권한으로 감시를 끈다. 설정은 폰에 남는다. 무선 디버깅을 한 번도 페어링하지 않았으면 풀지 못한다 (#73 이 그 경우를 다룬다).

## 입력

```
PocketopActivity.dispatchKeyEvent ─▶ InputCapture ─▶ KeyRoute ─▶ 폰 터미널 · 모니터 모달 · 검색창 · 데스크탑 · 스트림 PC · 폰
포인터 캡처 ─▶ MouseController ─▶ 모니터 모달·검색창(왼쪽 버튼) · 데스크탑(절대 좌표) · 스트림 PC(이동량)
```

- `KeyRoute` 는 키를 어디로 보낼지만 정하는 순수 함수다. **규칙의 순서가 곧 뜻이다.** 폰 터미널이 열려 있으면 가장 먼저 받는다.
- 데스크탑이 앞이면 볼륨·전원 말고는 모두 게스트로 간다. 예외는 Ctrl+Alt+Shift+Q(다음 모니터 앱으로)인데, 갈 앱이 없으면 그것도 게스트로 간다. 스트리밍 중에 앱이 받는 것은 이 Q 와 K(잡기 바꿈)뿐이다.
- ⌘ 조합과 Alt+Tab 은 삼성의 키 잡기(`AndroidKeyGrab`)로 받는다. 안드로이드의 공식 키 잡기는 쓰지 않는다 ([F-50](FINDINGS.md#f-50)).
- 데스크탑에는 키의 자리만 보내고 글자는 게스트의 KWin 이 제 배열로 푼다. 그 배열은 `KeyboardLayoutWatch` 가 정해 `:wayland` 프로세스로 넘기고(`GuiLink` 가 연결될 때마다 Surface 보다 먼저), 게스트의 `pocketop-keyboard-layout` 이 KWin 설정에 쓴다. 설정에서 고른 값이 먼저고, 없으면 바깥 키보드에 안드로이드가 쓰는 배열을 글자로 읽어 알아낸다 (`input/KeyLocations`, `KeyboardLayoutMatch`, [ADR-0040](adr/0040-keyboard-layout-from-glyphs-kwin-only.md)). 폰 터미널·Pocketop 단축키·한글 조합은 안드로이드가 푼 키를 쓰고 스트림 PC 는 제 배열로 풀어, 이 배열과 무관하다.
- 한글은 `input/HangulInput` 하나가 조합하고 내보낼 곳만 다르다 ([ADR-0008](adr/0008-desktop-hangul-ime.md)). 스트리밍 중에는 Ctrl+Space 를 PC 의 한/영 키로 보내고 조합은 Windows 가 한다.
- 마우스 이동은 박자에 모으지 않고 오는 대로 받는다 (`requestUnbufferedDispatch`). 커서는 작은 레이어의 자리만 옮긴다 (`PocketopCursor`, `CursorLayer`). 모니터 창에 그리면 움직일 때마다 창 전체가 다시 올라간다.
- **보이는 커서의 자리는 늘 누르는 자리다.** 앞당겨 그리지 않는다 ([F-31](FINDINGS.md#f-31)).
- 잡기를 놓거나 화면이 꺼지면 눌러 둔 키와 버튼을 모두 뗀다.
- 모니터 모달이 떠 있는 동안 모니터 앱으로 가던 키와 마우스는 모두 모달로 간다 (`KeyRoute` 의 `MONITOR_MODAL` 칸, `MouseController.Host.modal`). 뜰 때 앱에 눌러 둔 것을 떼고, 모달이 삼킨 것은 닫힌 뒤에도 손을 뗄 때까지 앱에 가지 않는다. 모니터 앱으로 가는 새 입력 길을 만들면 이 둘을 지나게 한다. 창을 여닫는 일과 입력을 쥐고 놓는 일은 `MonitorModalFlow` 한 곳에서 같이 한다.
- 검색창(`search/SearchBox`, 런처 확장이 깔려 있을 때)도 같은 규칙이다 (`KeyRoute` 의 `SEARCH` 칸). 여는 키는 앱이 가로채므로 데스크탑과 스트리밍에서 같다. 열 때 앱에 눌린 ⌘·Alt 를 Ctrl 로 가린 뒤 뗀다 (`MonitorApps.coverModifiers`). 키가 오지 않게 되는 일(키보드 놓기, 폰 터미널, 포커스 잃기, 모니터 앱 전환)이 생기면 닫는다. 무엇을 찾고 하는지는 `SearchDesk` 다. 앱과 열린 창은 `AndroidFavouritePort` 가 게스트의 `pocketop-favourite.py` 에 묻는다 ([ADR-0061](adr/0061-search-box-app-feature-for-official.md)).
- 위 그림은 Pocketop 의 창이 포커스를 가질 때의 길이다. 다른 앱이 앞에 있어도 받으려고 입력 상주가 장치를 직접 읽는다 (`shellinput`, [ADR-0037](adr/0037-input-read-in-shell.md)): 판단은 `InputRelay`, 오가는 바이트는 `InputWire`, 문은 `InputDoor` 다. 메인 쪽은 `ShellInput` 이 상주를 띄우고 붙어, 받은 것을 `InputClient` 가 안드로이드가 주던 값으로 풀어(`ShellKeyboard`·`ShellMouse`) 위 그림과 같은 입구(`PocketopActivity.keyIn`, `MouseController`)에 넣는다. 무엇을 쥘지는 `InputCapture` 가, 언제 쥘지(폰 화면이 켜져 있고 풀려 있을 때)는 `PocketopService` 와 함께 사는 `ShellInput` 이 정한다. 폰의 키(볼륨·전원·홈 등)는 안드로이드로 돌려준다. 기본은 끔이다.

## 게임 스트리밍 (`moonlight/`)

상류 코드는 Gradle 모듈 `:moonlight`(`com.limelight`)에 있고, 고친 곳은 [UPSTREAM.md](../android/moonlight/UPSTREAM.md) 에 적는다.

- 켜고 끄는 기능이다. 켜졌는지는 `extension.AppFeatures` 에만 묻는다 ([ADR-0054](adr/0054-app-features-switch-in-app-settings.md)). 꺼져 있으면 타일·페이지·전환·MCP·디버그의 시작시키는 길이 막힌다. 새 길을 만들면 여기에 묻게 한다.
- Apollo 에만 되는 것(클립보드, 소수 주사율 [F-145](FINDINGS.md#f-145))은 `StreamPc.apollo` 로 가른다.
- `MoonlightStream` 이 순서를, `AndroidStreamEngine` 이 상류 코드와 기기를 맡는다. 둘 다 세션에 있다.
- 모니터 화면은 Surface 를 빌려줄 뿐이다. Surface 가 사라지면 연결은 두고 디코더만 내린다. 새 Surface 가 오면 디코더를 다시 만들고 IDR 을 청한다.
- 다른 모니터 앱으로 가면 스트림만 끊는다. PC 세션은 남아 다시 붙으면 이어진다.
- 이어 붙은 PC 세션은 예전 주사율 그대로다. 요청과 2% 넘게 다르면 한 번 끝내고 다시 띄운다. 판단은 `RelaunchDecision` 이 한다.
- 프레임을 언제 낼지는 `FramePacer` 가 정한다. 규칙은 [ADR-0016](adr/0016-moonlight-embedded-artemis-apollo.md) 에 있다.
- `FrameTrace` 는 프레임마다 PC·받음·디코더·화면의 시각을 적는다. 끊김이 어디서 났는지 가를 때 쓴다 ([DEBUGGING](DEBUGGING.md)).
- 같은 망인지는 PC 주소로 정한다 (`StreamRoute`). 활성 망이 VPN 이면 상류는 같은 망의 PC 도 원격으로 본다.
- PC 커서가 꺼져 있는지는 영상을 읽어서 안다 (`PcCursorLook`). Apollo 가 알려 주지 않는다.
- 예외는 스트림만 끝낸다. 네이티브 오류는 앱 전체를 죽인다.

## 소리·마이크·카메라

```
소리     게스트 pulseaudio ─▶ /run/pocketop/audio.fifo ─▶ gui/AudioOut ─▶ 모니터 HDMI · 폰
마이크   media/MicIn ─▶ /run/pocketop/mic.fifo ─▶ 게스트 소스 pocketop_mic
카메라   camera/CameraFeed ─▶ /run/pocketop/camera.sock ─▶ 훅의 가짜 /dev/video0
```

- 마이크와 카메라는 게스트 프로그램이 쓰는 동안만 연다. 막히면(통화, 다른 앱) 무음이나 검은 화면을 이어 보내고, 풀리면 다시 붙는다. 회의 프로그램이 끊기지 않는다.
- 쓰는 중이라는 표시와 막힌 까닭은 폰 머리줄에 보인다 (`media/MediaInUse`).
- 화면이 꺼져도 마이크와 카메라가 살려면, 앱이 보일 때 `startForeground` 를 부른 서비스여야 한다. 그래서 `onResume` 과 장치를 열 때 다시 부른다.
- 가짜 카메라의 원본은 `tools/hook-build/pocketop/camera.c` 다.
- 스트리밍 소리는 메인 프로세스에서 따로 낸다. 출력 장치는 같은 설정을 따른다.

## MCP 와 명령

```
게스트의 MCP 클라이언트 ─ pocketop-mcp ─ /run/pocketop/mcp.sock ─ McpServer ─┐
개발 컴퓨터 ─ adb ─ --es pocketop "<명령>" ─ DebugCommands ───────────────┴▶ mcp.Commands ─▶ 포트 ─▶ PocketopMcp
```

- 관리 기능은 모두 명령 코어(`mcp.Commands`)의 명령이다. 입구가 무엇이든 같은 몸통이 돈다.
- 위험한 명령(`Command.dangerous()`)은 사람이 폰에서 허용해야 돈다. 비밀값은 폰에서만 받는다. 둘 다 Pocketop 알림을 거친다.
- 부른 쪽을 끝내는 명령(가져오기, 업데이트 설치, 우분투 다시 설치)은 예약했다고 먼저 답하고 2초 뒤에 돈다. 안 되면 까닭을 머리줄에 알린다. 결과는 `files/mcp/last-job.json` 에 남는다.
- 설정을 바꾸면 할 일은 `settings/SettingEffects` 의 표에 있다.
- 설정 화면에 무엇이 있는지는 `SettingsPage`, 그리기는 `SettingsView` 다. 누르면 `mcp/ScreenCalls` 로 MCP 와 같은 명령을 부른다 (ADR-0035). 우분투 묶음은 `SettingsUbuntu`, 그 값은 `UbuntuInfo` 가 모은다.
- 게임 스트리밍의 PC 추가·관리·화질은 설정이 아니라 `MoonlightPage` 에 있고, 무엇을 보이는지는 `moonlight/StreamMenu` 다. 같은 명령 코어를 부른다.
- 라이선스와 고지는 빌드의 `legalAssets` 가 저장소에서 골라 APK 에 담고 앱의 `Legal` 이 읽는다. 빠진 것은 `tools/ci/legal-check.py` 가 잡는다.
- 소켓은 다리가 보낸 토큰을 받고, 확장이 띄운 프로그램이면 거절한다. 허락받은 공식 터미널의 안만 예외다. 개발자 옵션이 켜진 동안은 파일로 깐 확장의 터미널도 그렇다 (`McpAuth`, `Extensions.mayUseMcp`, [ADR-0048](adr/0048-extension-asks-caller-from-process.md), [ADR-0067](adr/0067-one-starter-and-taking-over.md)).
- 서버의 에이전트는 `permissions.mcp: servers` 를 허락받은 확장(지금은 메인테이너 개인 확장)의 ssh 통로와 중계로 같은 소켓에 닿는다. 개발자 옵션의 '서버의 에이전트가 Pocketop 쓰기' 가 켜져 있을 때만 받고, 끄면 `McpSocket.servers` 가 그 연결을 끊는다 (`Extensions.mayServeServers`, [ADR-0066](adr/0066-server-agents-use-mcp.md)).
- 까닭은 [ADR-0027](adr/0027-pocketop-mcp-server-in-app.md).

## Pocketop 알림 (`notice/`)

```
명령 ─ NoticePhone ─┐                    ┌▶ 폰 모달 (PhoneModal) ─▶ 생체 확인 (AndroidUnlock)
앱   ─ post ────────┴▶ Notices(요청의 줄) ─┼▶ 모니터 모달 (MonitorModal, 모니터 화면이 있는 동안)
                                         ├▶ 시스템 알림 (SystemNotice, 앱이 안 보일 때)
                                         └▶ 알림 타일 · 지난 알림 페이지 (NoticeBoard)
```

- 사람의 답이 필요한 새 일은 `PocketopRequest` 의 종류 가운데 하나로 묻는다. 따로 시스템 알림에 버튼을 달지 않는다.
- 모니터 모달이 끝낼 수 있는 것은 하기(`ACT`)와 거절뿐이다. 허용과 비밀값은 폰 모달에서만 끝난다: 모니터의 키와 마우스는 게스트가 흉내 낼 수 있다. 무엇이 답이 되는지는 `MonitorModalRule` 하나가 정하고, 거기에 허용을 더하지 않는다 ([ADR-0038](adr/0038-monitor-modal-same-queue.md)).
- 앱이 스스로 꺼낸 급하지 않은 권유는 `PocketopRequest.offer` 로 묻는다. 창으로 뜨지 않고 알림 타일과 시스템 알림에서 기다린다. 누르면 폰 모달이다 (`ModalRule.again`).
- 답이 필요 없는 알림은 머리줄의 잠깐 알림(`PhoneHeadline.toast`)으로 낸다. 모니터 구석에도 같은 것이 뜬다.
- 무선 디버깅 페어링 코드만 알림의 답장 칸으로 받는다. 까닭은 [ADR-0034](adr/0034-pocketop-notices-phone-modal.md).

## 기기 능력표 (`capability/`)

```
앱이 읽는 것 (파일·API·판) ─┐                        ┌▶ 설정 목록의 "이 폰에서는 안 돼요"
셸이 답한 것 (한 번, 간직) ─┴▶ CapabilityTable ───────┼▶ 머리줄: 안 되는 일은 재촉하지 않는다
                              (Capabilities 가 쥔다)  └▶ 로그 내보내기 맨 위 (`report`)
```

- 기능이 되는지는 `Capabilities.of(c).table()` 에 묻는다. 판정은 됨·안 됨·모름이고 까닭이 붙는다. 안 됨만 숨긴다.
- 디스플레이 HAL 은 앱에 보이지 않는다. 무선 디버깅에 처음 붙었을 때 셸에 묻고, 안드로이드가 갱신되면 다시 묻는다.
- 공개 API 가 있는지는 `Api.android13()` 처럼 묻는다. `SDK_INT` 를 이 패키지 밖에서 보면 `tools/ci/sdk-int-check.py` 가 막는다.
- `DexWatch` 는 DeX 가 켜져 있고 앱에 모니터가 없으면 Pocketop 알림을 하나 낸다. DeX 가 꺼지면 거둔다. DeX 가 있는지와 켜졌는지를 무엇으로 아는지는 `DexSigns` 에 있다: 시스템 서비스 `desktopmode` 가 있는 폰(노트20)은 거기에, 없는 폰(One UI 9 의 S24U)은 삼성의 기능 목록과 설정값 `dex_on_external_display` 에 묻는다. 앱이 그 값을 읽지 못하면 무선 디버깅의 셸로 읽는다.

## 문제 보고와 깊은 진단 (`report/`)

```
앱 logcat · 꺼진 기록 · 모니터 · 설정 · 우분투 로그 · 확장 ─▶ LogPick(담을 줄) ─▶ Redactor(가리기) ─▶ Report ─▶ 미리보기 · 파일 · 공유
무선 디버깅(셸): 시스템 logcat · SurfaceFlinger ─▶ 같은 고르기와 가리기 ─▶ files/report/deep.log ─▲
```

- 화면은 `ReportPage` (설정 › 업데이트와 정보 › 문제 보고). 문제 보고를 앱이 스스로 보내는 길은 없다.
- 새 로그 태그는 `LogPick.APP` 에 적어야 보고에 들어간다. 사람의 이름이나 기기 이름을 로그에 적을 때는 `Masked.of` 로, 화면에도 보이는 글이면 `ShownText.Name` 으로 두른다. 새 종류의 기기를 다루면 `AndroidNames` 에도 더한다: 보고를 만들 때 이 폰이 아는 이름을 한 번 더 지운다 ([ADR-0047](adr/0047-problem-report-allowlist-and-preview.md)).
- 깊은 진단이 켜진 동안 모니터·도는 주사율·스트림 프레임을 10초마다 `PocketopReport` 로 적고, 셸로는 1분마다 모은다. 남은 시간은 `DeepClock` 이 쥔다.

**크래시 자동 보고** (#23, [ADR-0056](adr/0056-crash-reports-consent-and-stack-only.md))

```
죽는 순간 (프로세스마다)  잡히지 않은 예외 ─▶ CrashText ─▶ files/crash/raw ─┐
안드로이드가 적은 것      ApplicationExitInfo 의 네이티브 기록 ─▶ Tombstone ─┴▶ CrashSender ─▶ LogPick·Redactor ─▶ CrashReport ─▶ files/crash/out ─▶ ReportServer
```

- 보내는 것은 메인 프로세스의 스레드 하나(`pocketop-crash`)다. 앱이 뜰 때와 한 시간마다 본다. 동의(`PocketopSettings.CRASH_REPORTS`)가 꺼져 있으면 남은 것을 지운다.
- 장부(`files/crash/state.json`)에 하루 한도와 보낸 보고의 번호가 있다. 화면은 `CrashPage`.
- 쓰던 사람에게는 `CrashAsk` 가 지난 알림에 한 번 넣는다. 넣었다는 표시는 `files/crash/asked`.

## 게스트 우분투

**설치** (`guest/GuestInstall`, 로그 `files/guest-install.log`)

```
1단계  Ubuntu base 받기 ─▶ files/linuxfs.new 에 풀기 ─▶ glibc 패치 ─▶ files/linuxfs ─▶ pocketop-guest-setup
2단계  데스크탑 팩·DD-Turnip 받기 ─▶ 풀기(있는 파일은 안 덮음) ─▶ pocketop-desktop-install
```

- 어디까지 됐는지는 rootfs 의 표시 파일 `var/lib/pocketop/*` 로 안다 (`GuestState`). 앱이 죽어도 이어서 한다.
- 처음 까는 사람에게는 **설치 가이드**(`GuideActivity`, 차례는 `setup/Guide`)가 기기 확인, 권한, 우분투 1단계, DeX 끄기, 무선 디버깅, 데스크탑을 묶어 보인다. 스스로 하는 일은 없고 있는 것을 부른다. 누구에게 뜨는지와 알림을 묻는 때는 [ADR-0043](adr/0043-setup-guide-chains-existing-parts.md), 무선 디버깅과 데스크탑의 순서는 [ADR-0044](adr/0044-setup-guide-wireless-before-desktop.md).
- 까는 동안의 진행은 상시 알림에 보인다 (`SessionNotice`).
- 다시 설치는 옛 rootfs 를 옆으로 치우고 한다. 중간에 끊기면 다음에 `GuestInstall.recoverSwap` 이 되돌리거나 마무리한다.

**게스트에서 고치지 말 것.** 아래는 앱이 덮는다.

| 원본 | 게스트 자리 | 언제 덮나 |
|---|---|---|
| `guest/assets/linux/*` | `/usr/local/bin/pocketop-*`, `/usr/local/lib/pocketop/` | 켤 때마다 |
| `guest/rootfs/**`, 빌드한 훅과 libpocketopgpu | 같은 경로 | APK 가 바뀐 뒤 처음 켤 때, 내용이 다른 것만 |

앱이 이제 놓지 않는 파일은 `guest/assets/retired-files.list` 에 낸 적 있는 내용의 해시와 함께 적는다. 앱(`guest/RetiredFiles`)이 게스트 프로그램을 띄우기 전에 그 내용 그대로인 것만 지운다: 사람이 고친 것과 확장의 것은 남는다 ([ADR-0065](adr/0065-retired-guest-files-by-hash.md)). 파일을 빼거나 놓지 않게 바꿀 때 이 목록에 더한다.

**지운 앱** (결정 104, `/usr/local/lib/pocketop/removed_apps.py`): 기본 데스크탑에 넣었는데 지금 없는 앱을 `/var/lib/pocketop/removed-apps` 에 적고, 그 이름을 `/etc/apt/preferences.d/pocketop-removed` 에 Pin-Priority -1 로 적는다.

- 후보는 팩이 넣은 앱(메뉴에 실행 항목이 있는 패키지, `usr/local/share/pocketop/desktop-apps.list`, 팩을 바꾸면 `tools/rootfs/desktop-apps-list.py` 로 다시 뽑는다)과, 게스트에서 돌지 않아 넣지 않는 것(`LEFT_OUT`)이다. 라이브러리는 적지 않는다: 막으면 나중에 까는 프로그램의 의존성이 깨진다.
- 적는 때: dpkg 가 돈 뒤와 `apt update` 뒤(apt 훅 `70pocketop-removed`), 데스크탑 팩을 풀기 전(앱, 풀면 사람이 비운 자리가 다시 찬다), 데스크탑 설치 끝. 데스크탑 표시가 없거나 Plasma·KWin 이 없으면 적지 않는다.
- 사람이 `apt install <이름>` 으로 깔면 풀린다. Pin -1 은 이름만 준 설치도 막아서, `/usr/local/sbin/apt`·`apt-get` 껍데기가 apt 가 고르기 전에 그 이름을 뺀다. 다른 길로 깔았으면 다음 apt 뒤에 빠진다.
- 데스크탑을 다시 깔면 `desktop_pack.py` 가 그 패키지를 상태에 넣지 않고, 앱이 푼 그 파일을 팩의 파일 목록(앱이 `var/lib/pocketop/pack/lists/` 로 꺼내 둔다)대로 걷는다. Firefox 를 사람이 지웠으면 `pocketop-firefox-install` 도 부르지 않는다.
- 데스크탑 지우기는 목록과 규칙도 지운다.

사용자가 고칠 수 있는 자리는 `~/.config/pocketop/` 이다: `chrome-flags`, `desktop-env`(환경 변수), `desktop-software`(KDE 를 소프트웨어로), `desktop-no-gpu`.

**데스크탑** (`pocketop-desktop.sh`): KDE 환경을 맞추고 `startplasma-wayland` 를 띄운다. plasmashell 이나 클립보드 다리가 죽으면 `pocketop-plasmashell-keeper.sh` 가 다시 띄운다. KWin 이 죽으면 `pocketop-kwin.sh` 가 데스크탑째 끝낸다: 다시 띄울지는 앱의 `gui/DesktopOwner` 하나가 정한다 ([F-61](FINDINGS.md#f-61)). KWin 이 GPU 를 못 얻었을 때도 한 번 그렇게 한다 ([F-154](FINDINGS.md#f-154)). 시험은 `tools/rootfs/kwin-death-test.sh`. 새로 깐 데스크탑은 KDE 기본에 Breeze Dark, Firefox, Konsole 이다 (결정 60·93). 게스트에서 돌지 않는 것(Discover·snapd·파티션 관리자·bluedevil·태블릿 설정)은 넣지 않는다 (결정 104, 아래 '지운 앱').

**손질** (`pocketop-desktop-tweaks.sh`): 맥 배치, 상단바, 패널 테마, ghostty. 예전 데스크탑을 쓰던 홈에서만 `pocketop-desktop` 이 읽는다. 앱 토글 단축키(Alt+1·T·F·, ⌘⌥D)는 걸지 않는다: 예전에 건 `pocketop-toggle-*` 항목과 KDE 기록은 KWin 이 뜨기 전에 치우고, 런처 확장이 깔려 있으면 Alt+1·T·F·, 를 그 앱 단축키로 한 번 넘긴다 (표시 `~/.config/pocketop/toggles-moved`, #199). ⌘⌥D 는 `starter-mac` 이 맡는다. 앱 0.5.0 까지 바탕에 깔던 터미널이 남긴 파일은 앱이 위의 목록으로, KDE 설정 속의 줄은 `pocketop-desktop` 이 켤 때 치운다 (`drop_desktop_term`, #188). 가르는 것은 두 스크립트에 같은 글로 있는 `tweaks_wanted` 이고, 켜 둔 표시는 `~/.config/pocketop/desktop-tweaks` 다. 깐 쪽의 표시는 `var/lib/pocketop/desktop-installed` 의 `look=` 이다. 패널 배치 스크립트(`usr/local/share/pocketop/desktop-tweaks/updates/*.js`)는 손질을 켰을 때만 Plasma 의 갱신 폴더에 넣고, Plasma 가 사용자마다 한 번만 돌린다. 배치를 또 바꾸려면 새 이름의 스크립트를 더한다.

**웹**: 게스트가 연 주소는 `pocketop-open` → `@pocketop-open` 소켓 → `web/GuestOpen` → `web/BrowserOpen` 을 거쳐 데스크탑 기본 브라우저의 새 탭이 된다 (`pocketop-browser` → `xdg-open`). 앱은 데스크탑 세션 밖에 있어서, 지킴이가 세션 안에서 남긴 `/run/pocketop/pocketop-session-env` 를 읽고 연다.

**클립보드** (`clip/ClipboardHub`): 폰 클립보드를 가운데 두고 데스크탑과 스트림 PC 를 잇는다. 데스크탑 쪽은 게스트의 클립보드 다리(`pocketop-clip-bridge.py`)가 Pocketop 의 컴포지터와 KWin 사이를 잇고, 지킴이가 띄우고 되살린다 ([F-170](FINDINGS.md#f-170)). PC 의 글은 바뀜을 알려 주지 않아, 스트리밍을 떠날 때와 앱이 포커스를 다시 얻을 때 가져온다. 데스크탑의 암호 관리자가 비밀로 표시한 글은 표시째 폰까지 나른다. 클립보드 기록(`search/ClipHistory`)은 사람이 켠 동안의 새 복사만 메모리에 둔다: 글을 로그·파일·보고에 적는 길을 만들지 않는다.

**위젯** (`widget/`, [규격](extension-spec.md) 3.6, [ADR-0045](adr/0045-widgets-engine-parts-and-layout.md)): 폰 화면 오른쪽 칸과 머리줄 끝의 값. 앱의 것과 확장의 것이 같은 선언(`Widget`)이다. 오른쪽 칸을 끄면(`PocketopSettings.SIDE_COLUMN`) 그 칸의 위젯은 엔진에 넘어가지 않고, 타일 격자가 화면 전체를 쓴다(`TileLayout`, 자리는 `HomeSlots.Area` 의 다른 열쇠). 마켓에 있는 동안에는 켜 두었어도 같은 길로 비켜 준다(`PhoneWidgets.wholeWidth`).

```
PocketopSettings.WIDGETS ─▶ WidgetLayout (켠 것과 차례) ─▶ PhoneWidgets ─▶ WidgetRows ─▶ 뷰 (TextView · UsageView · GraphView · BatteryView)
                                                          ▲ 값
앱에 든 원천 (WidgetSources: 시계 · 배터리 · 폰 사용량) ─▶ WidgetEngine ◀─ CommandRunner (게스트 명령) ─▶ GuestOutput
```

- 데스크탑 막대의 확장 위젯은 엔진을 하나 더 둔 `DesktopBarWidgets` 가 읽고 `WidgetChip` → `DesktopBarFeed` 로 나간다. 게스트 명령을 띄우는 법은 폰 화면과 같다 (`GuestWidgets`). 앱의 칩(연결·머신·사용량·카메라·마이크·시계)은 `ui/DesktopBar` 가 그리고, 켜고 끄기와 차례만 같은 배치에서 온다 (`BuiltinWidgets.BAR`).
- 같은 막대 위젯을 바탕에 놓으면 바탕 위 카드가 된다 ([ADR-0062](adr/0062-widget-pack-and-desktop-cards.md)). `DesktopBarWidgets` 의 둘째 엔진이 읽고 `ui/DeskCard` → `pocketop-bar.json` 의 `desk` → `PocketopDesk.qml` 로 간다. 창이 바탕을 덮으면 `PocketopCover.qml` 이 `pocketop-bar-say desk covered` 로 알리고 엔진이 쉰다. 어디에 놓였는지는 `guest/DesktopBarWidget.where` 가 KDE 의 배치 파일에서 본다.
- 앱에 든 원천(`WidgetSources`)은 폰 화면과 데스크탑의 엔진이 나눠 쓴다 (`widget/SharedSources`). 원천 `panes`(에이전트 패널 목록)는 `PaneSource` 가 붙은 머신의 herdr 에서 읽는다. 앱의 패널 목록 위젯은 0.5.4 에 오른쪽 칸과 바탕 모두에서 뺐고(`WidgetLayout.RETIRED`), 원천은 확장의 위젯이 쓸 수 있게 남는다. 데스크탑 막대의 사용량 칩에 있는 마스코트도 이 원천을 쓴다: 칩이 보이는 동안만 열고(`DesktopBarFeed.agentsShown`), 일하는 에이전트가 있으면 움직인다. 막대의 움직임은 값 파일의 `anim` 이 켜고 끄고, 박자는 위젯의 `PocketopMotion.qml` 이 정한다.
- 위젯 묶음(`widgetLayout`)은 `extension/WidgetPresets` 가 확장을 깔거나 지운 뒤에 배치(`WidgetLayout.front`·`undo`)를 고치고 기록(`PocketopSettings.WIDGET_PRESETS`)을 남긴다. 다른 확장이 이어받으면 그 기록을 넘긴다 (`WidgetPresets.handOver`).
- 언제 읽고 멈추는지는 `WidgetEngine` 하나가 정한다. 안드로이드 클래스를 쓰지 않아 단위 시험이 시계를 손으로 돌린다.
- 폰 사용량은 폰 전체 CPU·GPU·표면 온도를 앱이 읽을 수 없어 셸 권한으로 읽는다 (`usage/UsageSampler`). 그 값을 쓰는 위젯이 보일 때만 돈다.
- 확장이 선언한 위젯은 `extension/Declared` 가 읽어 쥔 목록에서 온다 (`DeclaredWidgets` 가 엔진의 꼴로 옮긴다). 깔린 확장의 타일·위젯처럼 앱이 그리는 것은 모두 이 목록에서 읽는다.
- 켜고 끄고 차례를 바꾸는 화면은 설정 › 모양 › 위젯 배치다 (`WidgetPage`, 보일 것은 `WidgetPlaces`). 멈춘 위젯의 까닭과 다시 해 보기도 거기 있다.

**즐겨찾기 타일** (`favourite/`, [ADR-0058](adr/0058-favourite-tiles-written-on-the-phone.md)): 쓰는 사람이 홈의 빈칸에 만든 타일.

```
빈칸 누름·제자리에 놓음 (TileGrid.Adder · Mover.onStay) ─▶ FavouriteDesk ─▶ PocketopSettings.FAVOURITES (Favourites) + HomeSlots
타일 누름 ─▶ FavouriteDesk ─┬ 단축키 ─▶ MonitorApps.strike ─▶ 앞의 모니터 앱 (DesktopApp · ProgramApp · MoonlightApp)
                            ├ PC ─▶ MoonlightStream.select
                            └ 앱 · 명령 ─▶ FavouriteRuns (도는 중, 안 된 까닭) ─▶ AndroidFavouritePort ─▶ 게스트 pocketop-favourite.py
```

- 목록을 쓰는 자리는 `FavouriteDesk` 하나로 둔다. 다른 길(MCP, 확장, 디버그)을 더하지 않는다: 명령을 담은 값이다.
- `FavouriteRuns` 는 `PocketopApp` 이 쥔다. 폰 화면이 다시 세워져도 도는 중과 까닭이 남는다.
- 시험은 `tools/rootfs/favourite-test.py` (가짜 KWin 으로).

**아이콘 이미지** (`settings/TileIcons`, 사용자 12-15): 폰 홈 타일의 글자 아이콘 대신 그리는 사람의 그림.

```
꾹 눌러 제자리에 놓음 (Mover.onStay) ─▶ PhoneScreen.tileMenu · FavouriteDesk.edit ─▶ PocketopActivity.pickTileIcon (사진 선택기)
    ─▶ TileIconFiles: files/tile-icons/<id>.<확장자> 에 사본 + PocketopSettings.TILE_ICONS 에 짝 ─▶ 설정 바뀜으로 다시 그림
PhoneScreenTiles.imaged (Tile.image) ─▶ TileGrid.Images = TileIconImages (칸 크기로 줄여 읽음) ─▶ TileGrid.drawImage
```

- 움직이는 GIF·WebP 는 받은 그대로(5MB 까지), 나머지는 타일의 두 배쯤으로 줄여 PNG·JPEG 로 다시 쓴다. 원본의 주소는 쥐지 않는다.
- 움직임은 `AnimatedImageDrawable` 이 하고, 새 장은 `Drawable.Callback` 으로 격자에 온다. 격자·창이 안 보이거나 화면이 꺼지면 `TileGrid.awake` 가 멈춘다.
- 파일과 짝을 바꾸는 일은 `TileIconFiles` 의 스레드 하나에서 차례로 한다. 지운 즐겨찾기와 확장(`Extensions.Port.removed`)의 그림은 지우고, 지금 안 보일 뿐인 타일의 그림은 자리처럼 남긴다. 폰 화면을 세울 때 짝 없는 파일과 파일 없는 짝을 치운다: 옛 백업을 복원한 뒤도 여기서 맞춰진다.
- 백업에는 그림 폴더(`BackupEntries.APP_KEEP`)와 짝(설정)이 같이 든다. 설정 파일로는 옮기지 않는다 (`SettingsFile.DEVICE_ONLY`).

**확장 엔진** (`/usr/local/lib/pocketop/ext_engine.py`, [규격](extension-spec.md) 5장, [ADR-0036](adr/0036-extension-engine-records-and-apt.md)): 확장을 깔고 지우는 일 가운데 우분투 안에서 하는 것. 하기 전에 기록부터 써서(`~/.local/state/pocketop/engine/`) 어디서 끊겨도 `recover` 가 되돌리거나 끝낸다. 업데이트와 여럿을 한 번에 까는 일은 `commit.json` 을 쓰는 순간이 경계다: 그 전이면 모두 하기 전으로, 뒤면 끝까지 ([ADR-0046](adr/0046-extension-update-commit-and-services.md)). 누구 것인지 확실하지 않은 파일(패키지의 파일, 설치 뒤 바뀐 파일, 링크 너머)은 지우지 않고 답에 알린다. 답은 JSON 한 줄이고 사람에게 보일 글은 없다. 시험은 `tools/rootfs/ext-engine-test.sh` (버리는 우분투 컨테이너에서 진짜 apt 로).

**확장 설치와 업데이트** (`extension/`, [ADR-0041](adr/0041-extension-model-one-consent-gate.md)): 묶음을 검사하고, 함께 깔 것을 고르고, 사람에게 묻고, 허용받은 것만 엔진에 넘긴다.

```
목록의 항목 ─▶ CatalogOffers ─▶ Offer: BundleArchive·Bundle (files/ext-install 에 풀기, 해시를 목록과 견주기 = 출처) ─▶ ManifestReader (JSON·스키마·규칙) ─▶ Fit
      ─▶ Dependencies (함께 깔거나 올릴 것마다 위를 다시) ─▶ 엔진 check
      ─▶ Consent ─▶ Notices: 폰 모달과 잠금 확인 ─▶ 허용
      ─▶ Services.hold ─▶ 엔진 install --digest ─▶ 놓기 ─▶ EngineText (결과의 글)
```

- 순서는 `Extensions` 가, 폰의 것(게스트의 파이썬, 능력표)은 `AndroidExtensionPort` 가 맡는다. 엔진의 `install` 을 부르는 자리는 `Extensions.allowed` 하나다. 공식 목록이 깔린 옛 확장을 잇는다고 적었으면(`replaces`) 거기서 `--adopt` 로 엔진에 넘기고, 끝나면 위젯 묶음·입은 테마·폰의 장부를 옮긴다 (`Extensions.adoptable`·`took`, [ADR-0067](adr/0067-one-starter-and-taking-over.md)). 마켓은 옛것의 줄에 '업데이트' 로 보인다 (`Market.replaced`). 다른 화면과 명령은 `Extensions.install` 을 부르고, 허용을 건너뛰는 길을 더하지 않는다. 묻지 않는 것은 권한이 늘지 않은 공식 업데이트뿐이다 (`Extensions.mustAsk`). 고장난 확장의 다시 설치는 같은 판으로의 업데이트다.
- 마켓(#38): 확장마다의 상태와 할 수 있는 일은 `Market` 이 목록(`Catalog.View`)과 깔린 것의 기록(`Records`)을 견주어 정한다. 시킨 일은 `MarketDesk` 가 프로세스에 하나로 쥐니 화면이 닫혀도 이어진다. 폰 화면의 `MarketPage` 는 그것을 그리기만 한다. 까는 때에는 고른 항목을 지금 목록에서 id 와 해시로 다시 찾는다: 그새 내려간 확장을 깔지 않게. 설치 가이드의 추천 단계(`setup/ExtensionPicks`)와 개발자 옵션의 주소 추가(`RepositoryLook` → `Catalog.add`)도 같은 `MarketDesk` 에 시킨다 ([ADR-0053](adr/0053-market-compares-desk-orders.md)).
- 깔린 확장은 엔진의 기록을 바로 읽어 안다 (`Records`). 쓰는 것은 엔진뿐이다. 제거는 `planRemoval` 로 물을 것을 받아 묻고 `remove` 를 부른다.
- 우분투가 바뀐 뒤 다시 까는 것은 `Extensions.again` 이다 ([ADR-0052](adr/0052-extensions-return-after-ubuntu-changes.md)). 무엇이 깔려 있었는지는 폰의 장부(`PhoneRecords`, `files/extensions/`)가 안다. 부르는 자리는 `PocketopApp.extensionsAgain` 하나이고, 앱이 뜰 때·화면이 보일 때·우분투 설치가 끝났을 때 온다.
- MCP 로 온 청은 `mcp/ExtensionCommands` → `AgentExtensions` → `Extensions` 다. `Extensions.ByAgent` 가 붙고, 물을지와 묻는 일은 `Extensions` 안에서 한다 ([ADR-0055](adr/0055-agent-extension-requests.md)). 우분투의 폴더에 만든 확장(`extension_make`)은 `guest/GuestTar.folder` 로 한 번 읽어 뜬 사본이 그 길을 간다 ([ADR-0064](adr/0064-extensions-made-in-ubuntu.md)).
- 확장이 쓴 글을 화면에 낼 때는 `UntrustedText` 를 거친다.
- 앱의 파일의 자리는 `guest/GuestScripts` 의 표에 적는다. 확장이 그 경로를 선언하지 못하게 하는 목록(`guest-files.list`)이 거기서 나온다. 표 밖에서 게스트에 파일을 쓰면 그 파일은 지켜지지 않는다.
- 파일에서 까는 길은 마켓의 '파일에서 깔기'(개발자 옵션, `MarketDesk.installFile` → `PickedFile`)와 debug 종류의 디버그 명령 `ext` 다 ([DEBUGGING](DEBUGGING.md#앱-디버그-인텐트)). 타일과 위젯을 붙이는 일은 #40·#42 가 잇는다.

**확장의 부탁** (`extension/Asks`, [ADR-0048](adr/0048-extension-asks-caller-from-process.md)): `pocketop-ext` ─ `/run/pocketop/ext.sock` ─ `AskSocket` ─ `Asks` ─ `Notices`. 누가 불렀는지는 `GuestCaller` 가 프로세스의 조상에서 찾고, 잦기는 `AskLimit` 이 센다.

**알림 목록** (`extension/SideAlerts`, #195, 규격 4.3): 확장의 `notify` 는 메모리의 목록 하나로 가고, 폰 화면 오른쪽 칸의 앱 위젯 `pocketop/alerts` 가 그린다(`PhoneWidgets.alerts`). 폰의 알림창(`ExtensionAlerts`)에 띄울지와 지울지도 이 목록이 정한다: 에이전트의 알림만, 폰 화면이 안 보일 때만(`PocketopActivity` 의 onStart·onStop). 앱의 옛 herdr 길(`Session.herdrNotification`)도 여기로 온다. 줄을 누르면 `ExtensionRun.open` 을 엔진의 `run <id> open` 으로 돌린다.

**확장의 저절로 도는 프로그램** (`extension/Services`, 규격 3.9, [ADR-0046](adr/0046-extension-update-commit-and-services.md)): 게스트에 systemd 가 없어 앱이 띄우고 지켜보고 내린다.

- `settle()` 이 기록에서 떠 있어야 할 것을 다시 정하고, 떠 있는 것을 거기에 맞춘다. 무슨 일이 있었는지는 묻지 않는다. 상태는 서비스 스레드(`pocketop-ext-services`) 하나만 만진다.
- 부르는 곳: 앱이 뜰 때 끊긴 일을 정리한 뒤(`PocketopService` → `on`), 종료 타일(`off`), 데스크탑이 뜨고 내려갈 때(`GuiClient` → `desktop`), 확장을 깔고 올리고 지울 때(`hold`), 우분투를 갈아 끼우거나 백업하거나 데스크탑을 지울 때(`holdAll`), 우분투의 프로그램을 모두 끝낼 때(`GuestInstall.stopGuest` → `ubuntuOff`. 이때만 startup 이 다시 돈다).
- 앱이 뜰 때 끊긴 일은 우분투 일, 확장 일의 차례로 잇는다 (`PocketopService`). 우분투 일이 이어졌으면 확장 일은 그것이 끝난 뒤에 한다 (`GuestInstall.Programs.workDone`).
- 켤 때(`on`) 데스크탑이 이미 떠 있는지는 직접 물어본다. 메인 프로세스만 다시 뜨면 화면이 붙기 전에는 `GuiClient` 가 말해 주지 않는다 ([F-150](FINDINGS.md#f-150)).
- 우분투의 파일을 통째로 다루는 일을 새로 만들면 `holdAll` 로 감싼다. 서비스는 화면이 없어도 돌아서 `GuestUsers` 로는 내려가지 않는다.
- 띄우는 것은 엔진의 `run` 이고(`AndroidServicesPort`), 내릴 프로세스는 환경의 `POCKETOP_RUN` 으로 찾는다(`MarkedProcesses`).

**테마** (`extension/Themes`, 규격 3.7, [ADR-0051](adr/0051-themes-phone-values-desktop-copies.md)): 폰 화면의 값은 `Themes` 가, 데스크탑의 것은 엔진이 바꾸고 되돌린다.
- 부르는 곳은 `Extensions` 뿐이다 (`wear`·`undress`, 확장을 올리고 지우는 `around`). 입은 것과 입기 전의 값은 `WornTheme` 하나에 있다.
- 화면의 색은 `ui/PocketopColors` 에서 꺼낸다. 읽히지 않는 색을 고치는 것도 여기다. 새 화면에 `Palette` 의 색을 바로 쓰면 테마를 따르지 않는다.
- 데스크탑이 뜨면 `GuiClient` 가 `Extensions.desktopUp` 을 부른다: 처음 뜰 때까지 미룬 배경화면을 건다.
- 확장의 `image` 항목에서 고른 모니터 배경은 `ExtensionSettings` 가 엔진의 `wallpaper` 로 건다. 걸린 것은 엔진의 장부 `wallpapers.json` 에 있고, 앱은 값과 견주어 다르면 다시 청한다 ([ADR-0060](adr/0060-extension-desktop-wallpaper-by-engine.md)).
- 설정 › 모양의 배경 사진도 `ExtensionSettings` 를 지난다 (`ExtensionSetting.app`, 이름 `_app`). 폰 화면의 차례(`WallpaperTurns`)와 엔진의 장부에 확장과 나란히 들고, 사진과 값의 원본은 폰의 `files/background/` 에 있다. 우분투에는 모니터에 걸 사본만 간다.
- 확장의 자산은 `Assets` 가 허용받은 뒤 `Fetch` 로 앱의 임시 폴더에 받고, 엔진이 `--assets` 로 넘겨받아 놓는다 ([ADR-0059](adr/0059-extension-assets-after-consent.md)).

**확장의 타일과 설정** (`extension/Actions`·`ExtensionSettings`, 규격 3.5·3.8, [ADR-0050](adr/0050-extension-actions-and-settings.md)): 사람이 누르거나 값을 바꾸면 도는 것.
- 누름은 `ExtensionRun` 하나로 온다. 홈 타일과 위젯은 `ExtensionPresses`, 설정 줄은 `ExtensionSettingPresses` 가 `Actions` 에 넘긴다.
- 설정값은 화면도 `pocketop-ext get·set` 도 `ExtensionSettings` 를 지난다. 줄은 `SettingsExtensions` 가 만들어 설정 화면과 마켓의 확장 화면에 같이 쓴다.
- 미룬 `apply` 는 `Services` 가 프로그램을 띄우기 바로 앞에서 부르는 `ExtensionSettings.settled` 가 돌린다.

**확장 목록** (`catalog/`, [규격](extension-spec.md) 2장, [ADR-0042](adr/0042-extension-index-signed-branch.md)): 마켓이 보일 공식·커뮤니티 목록을 받아 확인하고, 항목의 저장소를 받는 길을 준다. 게스트에는 아무것도 하지 않는다.

```
main 의 extensions/index.json ─▶ CI (ext-index.yml): manifest 끼우기·서명 ─▶ ext-index 브랜치 ─▶ Catalog ─▶ 캐시 files/catalog/lists
고른 항목 ─▶ Catalog.archive: 고정한 커밋의 tarball ─▶ extension/Offer (풀기와 해시는 설치 쪽이 한다)
```

- 확인되지 않은 공식 목록은 쓰지 않는다. 마지막으로 확인된 것을 계속 쓰고 까닭을 `Catalog.View.problem` 에 남긴다.
- `extension` 이 여기를 부르고, 여기는 `extension` 을 모른다.

## 확장으로 나갈 것

아래는 지금 앱에 들어 있지만 확장이 된다 (기획서 7·8장). 새 코드가 여기에 기대지 않게 한다.

- 데스크탑 손질 `pocketop-desktop-tweaks.sh` 전부: 데스크탑 위 막대(`ui/DesktopBar`, `DesktopBarFeed`), 맥 배치 (앱 토글 단축키는 #199 에서 확장으로 옮겼다). 새 데스크탑의 것은 `extensions/starter` 이고 (어두운 색과 단색 바탕은 그 안의 테마다. 터미널은 #216 에서 개인 확장으로 옮겼다), 앱 안의 것은 손질을 쓰던 홈에만 남아 있다 (`guest/TweakedHome`)
- 터미널 머신과 herdr (`connect/`, `herdr/`, `guest/assets/linux/pocketop-herdr*`, 안내글 `assets/mcp/instructions-herdr.md`·`mcp-skills/herdr`). 공식 확장 `ssh` 는 #216 에서 개인 확장으로 옮겼다. 새 우분투에는 앱의 것을 넣지 않고, 앱이 준비해 주던 홈에서만 이어 간다 (`guest/HerdrHome`). 앱은 확장의 id 를 알지 않는다: 확장을 권하던 `SshMove` 와 그 확장의 상태를 읽던 길은 뺐다 (#187 이 나머지를 걷는다)
- Claude 사용량 (`usage/GuestClaudeUsage`, `tools/usage`). 위 막대에 그 칩이나 창이 보이는 동안만 조회한다 (`DesktopBarFeed.usageShown`)
