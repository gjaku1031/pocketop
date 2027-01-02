# 구조

지금 코드가 어떻게 나뉘고 무엇이 어디로 흐르는지 적는다. 0.6.0 부터 앱이 맡는 것은 데스크탑(Wine 포함), 알림, 폰 화면과 그것들에 닿는 명령줄 `pocketop` 이고, 프로그램과 꾸미기는 우분투에서 사람이 한다 ([ADR-0069](adr/0069-app-features-and-ubuntu-features.md), [우분투에서 각자 하는 것](UBUNTU.md)). 까닭은 [ADR](adr/README.md), 낱말은 [용어집](../GLOSSARY.md)에 있다.
아래의 Java 이름은 `io.github.gjaku1031.pocketop` 아래의 것이다. 클래스마다의 자세한 규칙은 그 파일의 주석에 있다.

## 프로세스

| 프로세스 | 하는 일 |
|---|---|
| 메인 | 폰 화면, 모니터 화면(`screen/monitor/MonitorPresentation`), 입력, 세션(`session/Session`), 게임 스트리밍, 카메라·마이크, 명령 소켓, 우분투 설치·백업, 업데이트 |
| `:wayland` | `gui/GuiService`: 컴포지터, 데스크탑 실행, pulseaudio, 소리 내기. 컴포지터를 멈출 수 없어 끝낼 때 프로세스째 내린다. 메인이 죽어도 남아 다시 뜬 메인이 이어 쓴다 ([F-62](FINDINGS.md#f-62)) |
| 셸 uid 상주 | `connectrace/ConnectRaceMain`: 모니터를 꽂는 순간 고주사율을 건다 ([ADR-0030](adr/0030-connect-race-resident-shell-process.md)) |
| 셸 uid 일꾼 상주 | `shellworker/ShellWorkerMain`: 메모리 정리·기준 화면·폰 사용량의 셸 일을 정해 둔 일로만 받는다 ([ADR-0073](adr/0073-shell-worker-resident.md)). 메인의 `shellworker.ShellWorker` 가 띄우고 맡긴다. 닿지 않으면 그 기능은 셸 길(무선 디버깅)로 간다 |
| 셸 uid 입력 상주 | `shellinput/ShellInputMain`: 바깥 키보드·마우스를 직접 읽고 독점해 메인에 넘긴다 ([ADR-0037](adr/0037-input-read-in-shell.md)). 메인의 `shellinput.ShellInput` 이 띄우고 붙는다 (기본 끔) |
| (avf) 다른 앱 끄기 | 프로세스가 아니라 일꾼 상주 안의 스레드 `appstop/StopDesk`: 데스크탑 전용 모드 동안 다른 앱을 끄고, 앱이 죽으면 스스로 되돌린다 ([avf/DESIGN.md](avf/DESIGN.md)) |
| (avf) CPU 낮추기 | 프로세스가 아니라 일꾼 상주 안의 자리 `cpulimit/CpuDesk`: 데스크탑을 쓰는 동안 폰의 절전 모드를 켜고, 앱이 죽으면 스스로 처음 값으로 되돌린다 ([ADR-0088](adr/0088-cpu-limit-with-power-saving.md)) |
| 셸 uid 패널 지킴이 | `panel/PanelGuardMain`: 폰 패널을 끄고, 꺼진 동안 앱·상주·모니터·버튼·터치를 지켜보다 켠다. 꺼진 동안만 산다 ([ADR-0080](adr/0080-phone-screen-off.md)). 일꾼 상주가 띄운다. 전원을 바꾸는 일은 또 다른 짧은 프로세스 `panel/PanelPowerMain` 이 한다 |
| 상주 셋의 문 | `door/DoorAuth`: 상대 uid, 앱의 Keystore 서명(`DoorKey`), 상주의 제 키(`.pub`, 문 증명), 시한. 상주는 공개 키를 앱의 `DoorKeyProvider` 에게서 `content call` 로 받는다 ([ADR-0074](adr/0074-resident-doors-keystore-signature.md)) |
| 게스트 | `files/linuxfs` 의 우분투 프로그램들. 앱과 같은 uid 로 돈다 |

- `PocketopService`(포그라운드)가 메인 프로세스와 **세션**을 붙잡는다. 화면(`PocketopActivity`)을 닫아도 세션은 이어진다. 화면은 세션에 붙고 떨어질 뿐이다.
- 메인과 `:wayland` 는 Binder 로 말한다 (`GuiClient` → `GuiService`, 코드는 `DesktopCodes` 의 `T_*`).
- **`:wayland` 에서 `session/Session.get()` 같은 "프로세스마다 하나" 접근자를 부르면 빈 객체가 새로 생긴다.** 컴파일도 시험도 통과하고 폰에서만 아무 일이 안 난다. `tools/ci/process-check.py` 가 막는다. 메인의 상태는 Binder 로 넘긴다.

## 패키지

층은 조립 → 화면 → 명령 → 기능 → 기반의 한 방향이다 ([ADR-0072](adr/0072-screen-command-feature-and-comments.md)). 패키지마다의 층과 맡은 일은 [층과 패키지](layers.md)에 있고, `tools/ci/layer-check.py` 가 거스르는 부름을 센다.

- 판이 둘이다: `src/hook`(지금 판)과 `src/avf`(가상 머신, 만드는 중, [avf/DESIGN.md](avf/DESIGN.md)). 둘이 쓰는 코드(`src/main`)는 어느 판인지 묻지 않고 `guest/Guest`(우분투의 프로그램·파일·소켓)와 `guest/UbuntuSetup`(까는 것)만 부른다. 판의 것을 꽂는 곳은 판마다 하나인 `EngineParts` 다.
- 이름이 박힌 것은 층과 달라도 자리를 옮기지 않는다: 매니페스트의 진입점(`gui/GuiService`, `setup/SetupActivity`, 리시버, `.PocketopDebug` 별칭), JNI 가 이름으로 찾는 클래스(`vt/GhosttyVt`·`vt/Pty`, `camera/FrameSender`, `com.droiddeck`), `getName()` 으로 띄우는 셸 상주(`connectrace/ConnectRaceMain`, `shellinput/ShellInputMain`, `shellworker/ShellWorkerMain`).
- 방향 어긋남, 서로 물린 기능 패키지, 셋 이상이 도는 고리는 0 이고, CI 가 `layer-check.py --strict` 로 막는다. 남겨 둔 부름 다섯 줄은 [층과 패키지](layers.md#허용)의 허용 표에 까닭과 함께 있다. 고치는 꼴(인터페이스를 아래에 두고 위가 구현하기 등)은 같은 문서의 '경계를 지키는 법'.

## 화면

```
데스크탑   KDE 앱 ─▶ 중첩 KWin ──dmabuf──▶ 컴포지터(:wayland) ──복사 없이 레이어로──▶ SurfaceFlinger ─▶ 모니터
스트리밍   스트림 PC ──망──▶ MediaCodec 디코더(메인) ──SurfaceView──▶ SurfaceFlinger ─▶ 모니터
```

- 게스트 GPU 는 zink → DD-Turnip → KGSL 이다. 컴포지터는 따로 adrenotools 로 올린 Turnip 을 쓴다 ([ADR-0006](adr/0006-guest-gpu-path.md)).
- 컴포지터는 DroidDeck 의 Vulkan Wayland 컴포지터(`cpp/waylandcomp`)를 가져와 쓴다 (옛 ADR-0005). JNI 때문에 클래스 이름 `com.droiddeck.launcher.wayland.WaylandCompositor` 는 바꿀 수 없다. 켤 때는 DroidDeck 이 초기화하는 순서를 그대로 따르고 `nativeSetFpsLimit(-1)`·`nativeSetZeroCopy(true)`·`nativeSetDisplayBufferDriver(true)` 를 빠뜨리면 안 된다: 첫째 하나로 데스크탑이 무너진 적이 있다 ([F-03](FINDINGS.md#f-03)).
- 레이어는 위에서부터 모니터 창(평소 비어 합성에서 빠진다), 커서 레이어, 화면 레이어다. 셋이 다 보이면 GPU 합성으로 떨어져 느려진다 ([F-23](FINDINGS.md#f-23)).
- 모니터 창에 그리는 것은 모니터 안내, 모니터 모달, 구석 알림뿐이고 모두 떠 있는 동안만 뷰가 있다. 늘 보이는 것을 모니터 창에 더하지 않는다.
- 게스트의 `/run/pocketop` 은 앱의 `files/.wayland-rt` 다. 소켓과 파이프가 여기 있다.

**모니터 앱**(`monitorapp/MonitorApps`)은 데스크탑과 문라이트 중 무엇이 앞인지 정한다. 앱마다 다른 일은 `monitorapp/DesktopApp`·`monitorapp/MoonlightApp` 이 한다. Ctrl+Alt+Shift+Q 는 켜져 있는 다음 앱으로 간다. 켜져 있는지는 앱마다 답한다 (`Adapter.switchable`, [ADR-0031](adr/0031-monitor-is-desktop-and-moonlight.md)). 데스크탑을 보일 수 없으면 `monitorapp/MonitorNotice` 가 까닭을 정해 안내 화면을 띄운다. 백업이나 우분투 다시 깔기는 `monitorapp/MonitorApps.hold(까닭)` 으로 데스크탑을 내린다.

**둘째 화면** (`phoneoutput`, 그리기는 `screen.phone.PhoneOutput`, [ADR-0081](adr/0081-phone-as-second-output.md)): 폰 화면을 데스크탑의 둘째 모니터로 쓴다. 한 번이라도 켠 폰에서만 KWin 이 출력 둘로 뜨고, 컴포지터가 둘째 출력의 창을 폰 화면의 레이어에 올린다. 창 배치는 KDE 가, 마우스를 넘기는 일은 앱이 정한다 (`PhoneOutputPointer`). 데스크탑이 내려가거나 모니터가 빠지거나 스트리밍으로 바꾸면 끈다 (`PhoneOutputLife`).

**폰 화면 끄기** (`phonescreen` → 일꾼 상주 → `panel`, [ADR-0080](adr/0080-phone-screen-off.md)): 모니터는 그대로 두고 폰 패널만 끈다. 메인은 창을 어둡게 덮고 언제 켤지 본다 (`PhoneDark`). 패널은 셸 uid 의 지킴이가 끄고, 앱이 죽거나 모니터가 빠지면 스스로 켠다. 상주가 없거나 USB 디버깅이 켜진 것이 확실하지 않으면 어둡게만 한다.

## 모니터와 주사율

```
DisplayManager ─┐
기준 화면 상태 ──┴▶ MonitorFeed ─▶ Monitor ─▶ 모니터 화면 띄우기 · 기준 화면 걸기 · 도는 주사율 · 메모리 정리 · 스트리밍
```

- "모니터가 꽂혔나, 기준 화면이 모니터인가" 는 `pacesetter/Monitor` 한 곳만 판단한다. 다른 곳에서 화면 목록을 따로 묻지 않는다.
- **케이블 안내** (`screen/phone/CableHelp`): 안드로이드는 케이블의 종류도 영상이 되는지도 알려 주지 않는다. 그래서 판정하지 않고, 외부 화면이 없으면 모니터를 쓰는 화면(데스크탑·게임 스트리밍 페이지는 머리줄 안의 주황 글, 설정은 모니터 묶음)에 확인할 차례를 둔다. 따로 된 줄로 두지 않는다: 격자가 낮아져 타일이 작아진다. USB-C 에 꽂힌 것이 보이는지(`screen/phone/UsbPlug`)는 충전기와 가르지 못해 글만 바꾸고 창이나 알림을 스스로 띄우지 않는다.
- **기준 화면 걸기** (`MonitorPacesetter` → `PacesetterFlow` → `PhoneLink` → `GuestAdb`): 게스트의 adb 가 (avf 판은 앱에 담긴 `AppAdb`, [ADR-0086](adr/0086-adb-inside-the-app.md)) 이 폰의 무선 디버깅에 붙어 `sfdo force-pacesetter` 를 부른다. 모니터가 빠지면 푼다 ([ADR-0025](adr/0025-monitor-pacesetter-guest-adb.md)). 일꾼 상주가 살아 있으면 같은 순서를 상주에게 맡겨 무선 디버깅에 붙지 않는다(뺄 때 풀기도, [ADR-0073](adr/0073-shell-worker-resident.md)).
- **도는 주사율** (`ActualRefresh`): 모니터가 실제로 도는 Hz 는 이 값 하나다. `Display` 가 말하는 값은 틀릴 수 있다 ([F-39](FINDINGS.md#f-39)). 기준 화면이 모니터일 때 잰 박자가 모드나 SF 가 확인한 주사율과 1% 안이면 그 박자를 쓴다. 스트리밍 요청, 게스트 KWin, 지연 기록이 모두 이것을 본다.
- **메모리 정리** (`memory/MemoryKeeper`): 모니터가 켜져 있는 동안 1분마다 남은 메모리를 보고, 폰 램의 1/6(상한 2.5GB) 아래일 때만 셸 권한으로 `am kill-all` 을 부른다. 넉넉하면 꽂을 때도 하지 않는다. 한 번 하면 30분 쉬고, 정리해도 늘지 않으면(256MB 미만) 두 배씩 2시간까지 늘렸다가 넉넉해지면 30분으로 돌린다. 상주도 셸도 없어 못 했으면 5분 뒤 다시 본다. 기준선의 까닭은 `memory/MemoryNeed` 에 있다. (avf) 가상 머신이 도는 동안은 기준선이 3072MB 이고, 데스크탑 전용 모드가 앱을 끄는 동안은 하지 않는다 (`memory/MemoryHost`, [avf/DESIGN.md](avf/DESIGN.md#데스크탑-전용-모드)). 일꾼 상주가 살아 있으면 그에게 맡기고, 아니면 무선 디버깅의 셸로 한다. 쉬는 앱만 내린다. 데스크탑이 쉬는 앱으로 보이지 않게, 화면 없이 되살아난 세션 서비스는 `:wayland` 를 묶어 둔다 (`gui/CompositorHold`, [F-150](FINDINGS.md#f-150)).
- **무선 디버깅 연결** (`pacesetter/PhoneLink`): 셸을 쓰는 일은 모두 연결 하나를 나눠 쓴다. 모니터가 꽂힌 동안은 끊지 않고, 그 밖에는 쓰고 나서 30초 뒤에 닫는다. 일마다 따로 붙으면 안드로이드가 그때마다 알림을 띄운다 ([F-153](FINDINGS.md#f-153)). 메인 프로세스에서만 쓴다.
- **무선 디버깅 쓰기** (설정 `wirelessDebugging`): 끄면 위의 일이 모두 붙지 않는다. 막는 자리는 `PhoneShell.blocked` 와 `PacesetterFlow.turnedOff` 둘이다. 새로 셸을 쓰는 일은 `PhoneCommand` 나 `PhoneShell` 로 붙어야 이 스위치를 따른다. 폰을 켠 뒤 다시 켜는 규칙은 `WirelessReturn`, Wi-Fi 가 붙을 때 없는 상주를 띄우는 규칙은 `WifiArrival`.
- **디버깅 설정 읽기** (`pacesetter/DebugFlags`): 무선·USB 디버깅과 개발자 옵션이 켜졌는지는 여기에만 묻는다. 답은 켜짐·꺼짐·모름 셋이다: 안드로이드 17 은 앱에 늘 0 을 줄 수 있다. `Settings.Global` 을 따로 읽지 않는다 ([ADR-0076](adr/0076-debug-settings-may-be-hidden.md)).
- **자식 프로세스 한도** (`childlimit/ChildProcessLimitKeeper`): 안드로이드 12 부터 시스템은 앱의 자식 프로세스를 32개까지만 두고 넘으면 오래된 것부터 죽인다. KDE 는 쉴 때도 그쯤이라, 모니터가 꽂힐 때와 페어링 직후에 감시를 끈다. 받아 둔 `WRITE_SECURE_SETTINGS` 가 있으면 앱이 `Settings.Global` 에 직접 쓰고 읽어 확인하며, 없거나 안 되면(안드로이드 12 는 늘) 셸로 쓴다 (`ChildProcessLimit.lift`). 설정은 폰에 남는다. 안드로이드 14 부터는 개발자 옵션 "자식 프로세스 제한 사용 중지" 로도 풀린다(시스템 속성). 데스크탑 설치 문턱은 "페어링했나 또는 풀렸다고 읽히나" 다 (`ChildProcessLimit.gate`): 값이 없으면(속성을 못 읽는 폰 포함) 막는다.

## 입력

```
PocketopActivity.dispatchKeyEvent ─▶ InputCapture ─▶ KeyRoute ─▶ 폰 터미널 · 모니터 모달 · 데스크탑 · 스트림 PC · 폰
포인터 캡처 ─▶ MouseController ─▶ 모니터 모달(왼쪽 버튼) · 데스크탑(절대 좌표) · 스트림 PC(이동량)
```

- `input/KeyRoute` 는 키를 어디로 보낼지만 정하는 순수 함수다. **규칙의 순서가 곧 뜻이다.** 폰 터미널이 열려 있으면 가장 먼저 받는다.
- 데스크탑이 앞이면 볼륨·전원 말고는 모두 게스트로 간다. 예외는 Ctrl+Alt+Shift+Q(다음 모니터 앱으로)인데, 갈 앱이 없으면 그것도 게스트로 간다. 스트리밍 중에 앱이 받는 것은 이 Q 와 K(잡기 바꿈)뿐이다.
- ⌘ 조합과 Alt+Tab 은 삼성의 키 잡기(`input/AndroidKeyGrab`)로 받는다. 안드로이드의 공식 키 잡기는 쓰지 않는다 ([F-50](FINDINGS.md#f-50)).
- 데스크탑에는 키의 자리만 보내고 글자는 게스트의 KWin 이 제 배열로 푼다. 그 배열은 `input/KeyboardLayoutWatch` 가 정해 `:wayland` 프로세스로 넘기고(`GuiLink` 가 연결될 때마다 Surface 보다 먼저), 게스트의 `pocketop-keyboard-layout` 이 KWin 설정에 쓴다. 바깥 키보드에 안드로이드가 쓰는 배열을 글자로 읽어 알아내고, 읽지 못하면 미국 배열이다 (`input/KeyLocations`, `KeyboardLayoutMatch`, [ADR-0040](adr/0040-keyboard-layout-from-glyphs-kwin-only.md)). 폰 터미널·Pocketop 단축키·한글 조합은 안드로이드가 푼 키를 쓰고 스트림 PC 는 제 배열로 풀어, 이 배열과 무관하다.
- 한글은 `input/HangulInput` 하나가 조합하고 내보낼 곳만 다르다 ([ADR-0008](adr/0008-desktop-hangul-ime.md)). 스트리밍 중에는 Ctrl+Space 를 PC 의 한/영 키로 보내고 조합은 Windows 가 한다.
- 마우스 이동은 박자에 모으지 않고 오는 대로 받는다 (`requestUnbufferedDispatch`). 커서는 작은 레이어의 자리만 옮긴다 (`screen/monitor/PocketopCursor`, `screen/monitor/CursorLayer`). 모니터 창에 그리면 움직일 때마다 창 전체가 다시 올라간다.
- **보이는 커서의 자리는 늘 누르는 자리다.** 앞당겨 그리지 않는다 ([F-31](FINDINGS.md#f-31)).
- 잡기를 놓거나 화면이 꺼지면 눌러 둔 키와 버튼을 모두 뗀다.
- 모니터 모달이 떠 있는 동안 모니터 앱으로 가던 키와 마우스는 모두 모달로 간다 (`input/KeyRoute` 의 `MONITOR_MODAL` 칸, `MouseController.Host.modal`). 뜰 때 앱에 눌러 둔 것을 떼고, 모달이 삼킨 것은 닫힌 뒤에도 손을 뗄 때까지 앱에 가지 않는다. 모니터 앱으로 가는 새 입력 길을 만들면 이 둘을 지나게 한다. 창을 여닫는 일과 입력을 쥐고 놓는 일은 `MonitorModalFlow` 한 곳에서 같이 한다.
- 위 그림은 Pocketop 의 창이 포커스를 가질 때의 길이다. 다른 앱이 앞에 있어도 받으려고 입력 상주가 장치를 직접 읽는다 (`shellinput`, [ADR-0037](adr/0037-input-read-in-shell.md)): 판단은 `InputRelay`, 오가는 바이트는 `InputWire`, 문은 `InputDoor` 다. 메인 쪽은 `ShellInput` 이 상주를 띄우고 붙어, 받은 것을 `InputClient` 가 안드로이드가 주던 값으로 풀어(`ShellKeyboard`·`ShellMouse`) 위 그림과 같은 입구(`PocketopActivity.keyIn`, `MouseController`)에 넣는다. 무엇을 쥘지는 `input/InputCapture` 가, 언제 쥘지(폰 화면이 켜져 있고 풀려 있을 때)는 `PocketopService` 와 함께 사는 `ShellInput` 이 정한다. 폰의 키(볼륨·전원·홈 등)는 안드로이드로 돌려준다. 기본은 끔이다.

## 게임 스트리밍 (`moonlight/`)

상류 코드는 Gradle 모듈 `:moonlight`(`com.limelight`)에 있고, 고친 곳은 [UPSTREAM.md](../android/moonlight/UPSTREAM.md) 에 적는다.

- 늘 있는 앱 기능이다.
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
소리     게스트 pulseaudio ─▶ /run/pocketop/audio.fifo (float) ─▶ gui/AudioOut ─▶ 모니터 HDMI · 폰
  (avf)  게스트 PipeWire ─▶ pocketop-sound ─▶ relay 7003 ─▶ gui/DesktopSound (SoundPace) ─▶ gui/AudioOut
음량     폰 STREAM_MUSIC ◀─▶ media/GuestVolume ◀─▶ 게스트 pactl (출력 pocketop)
마이크   media/MicIn ─▶ /run/pocketop/mic.fifo ─▶ 게스트 소스 pocketop_mic
카메라   camera/CameraFeed ─▶ /run/pocketop/camera.sock ─▶ 훅의 가짜 /dev/video0
  (avf)  camera/CameraFeed ─▶ relay 7004 ─▶ pocketop-camera ─▶ 커널의 v4l2loopback /dev/video0
```

- 마이크와 카메라는 게스트 프로그램이 쓰는 동안만 연다. 막히면(통화, 다른 앱) 무음이나 검은 화면을 이어 보내고, 풀리면 다시 붙는다. 회의 프로그램이 끊기지 않는다. 우분투가 멎어 10초 동안 하나도 읽지 않으면 마이크를 닫고, 같은 통로에 자리가 나면 다시 연다 (`media/MicPipe`). 카메라는 avf 판이 같은 10초이고 데몬이 깨어나 다시 부른다. 지금 판은 2초다 (`camera/FramePipe`).
- 쓰는 중이라는 표시와 막힌 까닭은 폰 머리줄에 보인다 (`media/MediaInUse`).
- 화면이 꺼져도 마이크와 카메라가 살려면, 앱이 보일 때 `startForeground` 를 부른 서비스여야 한다. 그래서 `onResume` 과 장치를 열 때 다시 부른다.
- 가짜 카메라의 원본은 `tools/hook-build/pocketop/camera.c` 다. avf 판의 것은 `vm/session/camera/` 다.
- 스트리밍 소리는 메인 프로세스에서 따로 낸다. 출력 장치는 같은 설정을 따른다.
- 음량은 하나다: 진짜 값은 폰 미디어 음량(`STREAM_MUSIC`)이고, 게스트 출력 `pocketop` 의 음량(KDE 소리 위젯)은 그것을 비춘다. 메인 프로세스의 `media/GuestVolume` 이 폰 음량 방송과 게스트 `pactl subscribe`(마이크와 나눠 쓰는 하나, `media/PulseWatch`)를 듣고, 무엇을 바꿀지는 `media/VolumeSync` 가 정한다 (메아리·반올림 흔들림 없음). 바깥 키보드의 볼륨 키는 데스크탑이 앞이어도 안드로이드로 가므로 폰 음량을 바꾼다.
- 두 번 깎이지 않게 pulseaudio 가 출력 음량만큼 줄인 소리를 `gui/AudioOut` 이 되돌린다 (`gui/GuestGain`, 파이프가 float 인 까닭). 읽은 게스트 음량은 `GuiLink.guestVolume` 으로 :wayland 에 간다. 바뀌는 사이에 소리가 커지지 않게 올림은 바로, 내림은 조금 뒤에 따른다.

## 명령 (명령줄·화면·adb)

```
우분투의 pocketop ─ /run/pocketop/pocketop.sock ─ command/CommandSocket ─ Exchange(GUEST) ─┐
서버의 ~/.pocketop/pocketop ─ ssh -R 통로 ─ 같은 소켓, 통로 토큰 ─ Exchange(REMOTE) ─────────┤
개발 컴퓨터 ─ adb ─ --es pocketop "<명령>" ─ DebugCommands ─ Exchange(ADB) ──────────────────┤
설정 화면 ─ command/ScreenCalls (SCREEN) ───────────────────────────────────────────────────────┴▶ command.Commands ─ command/Gate (등급) ─▶ 포트 ─▶ PocketopCommands
```

- 관리 기능은 모두 명령 코어(`command.Commands`)의 명령이다. 입구(`command.Entrance`: 화면·게스트·adb·원격) 가 무엇이든 같은 몸통이 돈다. 명령마다 등급(`command.Grade`)을 적고, 문(`command.Gate`)이 `Commands.run` 맨 앞 한 곳에서 입구와 개발자 옵션을 본다 ([ADR-0070](adr/0070-command-line-and-grades.md)). 화면에서만 하는 일은 `command.NotCommands` 에 있다.
- 모든 명령을 넣는 곳은 `command.CommandCatalog.fill` 하나다. 도움말과 `docs/COMMANDS.md` 가 그 선언에서 나온다 (`command.Help`, 다시 만들기 `tools/dev/commands-doc.sh`, 견주기 `CommandsDocTest`). 흐름과 새 명령을 더하는 법은 `command/package-info.java`.
- `pocketop notify` 의 폰 알림은 `notify/` (쏟아짐 막기 `NotifyFlood`, 끌 수 있는 채널 `pocketop-notify`).
- 위험한 명령(`Command.dangerous()`)은 사람이 폰에서 허용해야 돈다. 비밀값은 폰에서만 받는다. 둘 다 Pocketop 알림을 거친다.
- 부른 쪽을 끝내는 명령(가져오기, 업데이트 설치, 우분투 다시 설치)은 예약했다고 먼저 답하고 2초 뒤에 돈다. 안 되면 까닭을 머리줄에 알린다. 결과는 `files/mcp/last-job.json` 에 남는다.
- 설정을 바꾸면 할 일은 `settings/SettingEffects` 의 표에 있다.
- 화면 가운데 명령을 지나는 것은 설정 페이지뿐이다. 폰 화면의 다른 페이지(소리 출력, 타일, 즐겨찾기 등)는 명령과 같은 기능 코드를 바로 부른다: 누르는 일에 명령의 허용 창이 생기지 않게 (ADR-0072 결정 2 는 하지 않음).
- 설정 화면에 무엇이 있는지는 `screen/settings/SettingsPage`, 그리기는 `screen/settings/SettingsView` 다. 누르면 `command/ScreenCalls` 로 명령줄과 같은 명령을 부른다 (ADR-0035). 우분투 묶음은 `screen/settings/SettingsUbuntu`, 그 값은 `screen/settings/UbuntuInfo` 가 모은다.
- 게임 스트리밍의 PC 추가·관리·화질은 설정이 아니라 `screen/moonlight/MoonlightPage` 에 있고, 무엇을 보이는지는 `moonlight/StreamMenu` 다. 같은 명령 코어를 부른다.
- 페이지를 쪽·칸으로 가르는 판은 `ui/Columns` 하나다: 너비가 칸 수를 정하고 좁으면 한 칸으로 접힌다. 게임 스트리밍 페이지가 두 쪽(상태·PC / 화질·관리)과 화질 두 칸에 쓰고, 설정·소리도 가를 때 이것을 쓴다.
- 라이선스와 고지는 빌드의 `legalAssets` 가 저장소에서 골라 APK 에 담고 앱의 `screen/settings/Legal` 이 읽는다. 빠진 것은 `tools/ci/legal-check.py` 가 잡는다.
- 명령 소켓은 명령줄이 보낸 토큰(`pocketop.token`, 앱이 뜰 때마다 새로)을 받는다 (`command/CommandToken`).
- 무엇을 어떻게 부르는지는 `pocketop help` 가 다 말한다 (인자, `--json`, 등급과 끝 코드). 터미널에 찍히는 글은 앱의 언어와 상관없이 영어다 (결정 128, `Texts.inTerminal`). 앱은 게스트의 에이전트 설정(Claude Code 의 `~/.claude.json` 등)에 아무것도 써넣지 않는다.
- **원격 통로** (`remote/`, [REMOTE](REMOTE.md)): `pocketop remote open <Host>` 를 폰에서 허용하면 게스트의 `pocketop-remote` 가 서버로 `ssh -R` 을 건다. 서버에서 온 부름은 입구 `REMOTE` 로 같은 코어에 가고, 서버 허용 목록 밖의 명령은 끝 코드 8 이다. 열린 동안 지우지 못하는 알림(`RemoteCloseReceiver` 의 '닫기')이 떠 있다.
- 까닭은 [ADR-0070](adr/0070-command-line-and-grades.md).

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
- 답이 필요 없는 알림은 머리줄의 잠깐 알림(`headline/PhoneHeadline.toast`)으로 낸다. 모니터 구석에도 같은 것이 뜬다.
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

## 문제 보고 (`report/`, 담을 줄은 `log/`)

```
앱 logcat · 꺼진 기록 · 모니터 · 설정 · 우분투 로그 ─▶ LogPick(담을 줄) ─▶ Redactor(가리기) ─▶ Report ─▶ 미리보기 · 파일 · 공유
```

- 화면은 `screen/settings/ReportPage` (설정 › 업데이트와 정보 › 문제 보고). 문제 보고를 앱이 스스로 보내는 길은 없다.
- 새 로그 태그는 `log/LogPick` 의 `APP` 에 적어야 보고에 들어간다. 사람의 이름이나 기기 이름을 로그에 적을 때는 `Masked.of` 로, 화면에도 보이는 글이면 `ShownText.Name` 으로 두른다. 새 종류의 기기를 다루면 `AndroidNames` 에도 더한다: 보고를 만들 때 이 폰이 아는 이름을 한 번 더 지운다 ([ADR-0047](adr/0047-problem-report-allowlist-and-preview.md)).

**죽은 자리** (#23)

```
죽는 순간 (프로세스마다)  잡히지 않은 예외 ─▶ CrashText ─▶ files/crash/raw (가장 새것 다섯) ─▶ 문제 보고의 '앱이 꺼진 기록'
```

- `report/AndroidCrash.watch` 가 프로세스마다 맨 먼저 건다. 폰 밖으로는 문제 보고를 지나서만 나간다 (가리기는 `Report`).

## 게스트 우분투

**설치** (`guest/GuestInstall`, 로그 `files/guest-install.log`)

```
1단계  Ubuntu base 받기 ─▶ files/linuxfs.new 에 풀기 ─▶ glibc 패치 ─▶ files/linuxfs ─▶ pocketop-guest-setup
2단계  데스크탑 팩·Mesa·DD-Turnip 받기 ─▶ 풀기(있는 파일은 안 덮음) ─▶ pocketop-desktop-install
Wine   2단계 끝에 함께 ─▶ pocketop-wine-install / 이미 데스크탑이 있는 폰은 앱이 뜰 때 'Windows 프로그램 준비' (pocketop-wine-install --finish)
       데스크탑 지우기가 먼저 pocketop-wine-remove 를 부른다
```

- `GuestInstall` 은 일을 한 번에 하나씩 돌리는 엔진과 1·2단계다. 이미 깔린 우분투를 이 판에 맞추는 일은 `AfterInstall` 하나씩이다: `DriverAfterInstall`, `KwinAfterInstall`, `WineAfterInstall`, `VideoDecodeAfterInstall`. 앱이 뜰 때 이 차례로 보고(`GuestInstall.checksAfterStart`), 다른 일이 돌거나 데스크탑이 떠 있으면 저마다 미룬다. 무엇을 할지는 순수 클래스(`TurnipUpdate`·`KwinUpdate`·`WineFinish`)가 정한다. 안 되는 일은 앱의 판마다 세 번까지 해 본다 (KWin·Wine, `Tries`). 데스크탑을 붙잡는 일은 끝·실패·5분 한도 가운데 먼저 온 것이 푼다 (`DesktopHold`). 넷이 안드로이드에 묻는 것은 `InstallPort` 를 지나므로 이 차례를 폰 없이 시험한다 (`AfterInstallTest`).
- 훅(`libddnatv-hook.so`)과 `libpocketopgpu.so` 는 게스트와 같은 우분투 26.04 의 gcc 로 빌드한다 (`tools/guest-bin/build.sh`, 옛 ADR-0033). 같은 판이면 arm64 에서 빌드하든 x64 에서 교차 컴파일하든 바이트까지 같다. 환경을 다시 만들어 빌드 끝 줄의 gcc 판이 바뀌었으면 실기로 확인한 뒤 쓴다. 동작 시험은 진짜 arm64 커널에서 한다 (`qemu-system-aarch64` 도 된다): 시험이 안드로이드의 앱 필터를 seccomp 로 흉내 내는데(`tools/hook-build/test/android-filter.c`) qemu-user 는 seccomp 를 지원하지 않는다.
- 어디까지 됐는지는 rootfs 의 표시 파일 `var/lib/pocketop/*` 로 안다 (`GuestState`). 앱이 죽어도 이어서 한다.
- Wine 은 데스크탑의 일부다 (PRD 결정 116·129, [ADR-0071](adr/0071-wine-one-prefix-and-wrapper.md)). 켜고 끄는 스위치는 없다. 데스크탑을 깔 때 Hangover 와 FEX 를 받아 깔고 `/usr/local/bin/wine` 을 감싸개 `/usr/local/lib/pocketop/wine/wine` 에 잇는다. 데스크탑만 있고 Wine 이 덜 깔린 폰(0.5.x 의 확장이 깐 폰 등)은 앱이 뜰 때 `guest/WineAfterInstall` 이 'Windows 프로그램 준비' 로 마저 깐다 (할지는 `WineFinish`). 그동안 데스크탑은 내린 채다(`DesktopGateOnScreen`). 사람이 `apt remove hangover-wine` 으로 지운 것은 다시 깔지 않는다. 그리기는 GPU(zink)가 기본이고 `POCKETOP_WINE_GPU=0` 이면 CPU 다 ([F-175](FINDINGS.md#f-175)). mimalloc-redirect 는 끈다 ([F-176](FINDINGS.md#f-176)). 윈도우 폴더는 `~/.wine` 하나, 폴더마다 도우미(`tray.py`) 하나. 창이 늦게 뜨는 동안 게스트가 `/run/pocketop/wine-opening/` 에 파일을 두면 앱이 폰 알림으로 보인다 (`wine/AndroidWineOpenings`). 깔렸다는 표시는 `var/lib/pocketop/wine-installed` 지만, 판정은 실제 상태(dpkg 의 Hangover, 감싸개, FEX 의 판)로 한다.
- 처음 까는 사람에게는 **설치 가이드**(`GuideActivity`, 차례는 `setup/Guide`)가 기기 확인, 권한, 우분투 1단계, DeX 끄기, 자식 프로세스 한도(안드로이드 14 이상은 개발자 옵션의 스위치가 먼저), 무선 디버깅, 데스크탑을 묶어 보인다. 스스로 하는 일은 없고 있는 것을 부른다. 누구에게 뜨는지와 알림을 묻는 때는 [ADR-0043](adr/0043-setup-guide-chains-existing-parts.md), 무선 디버깅은 같은 글의 결정 6~8.
- 까는 동안의 진행은 상시 알림에 보인다 (`session/SessionNotice`).
- DD-Turnip 은 2단계에서만 함께 깔린다. 깔린 판(`usr/share/licenses/dd-turnip/linux/meta.json` 의 driverVersion)이 `GuestManifest.TURNIP` 과 다르고 그대로 두기로 한 판(`TurnipUpdate.KEPT`)도 아니면, 앱이 뜰 때(`guest/DriverAfterInstall`)와 '우분투 갱신' 끝에 드라이버 zip 만 받아 갈아 끼운다 (`TurnipUpdate`, 메인 결정 12-20). 데스크탑이 도는 동안에는 하지 않고, 안 되면 옛 드라이버로 뜨고 다음에 다시 한다.
- KWin 도 비슷하다 (`guest/KwinAfterInstall`, [ADR-0084](adr/0084-fixed-kwin-package.md)): 깔린 KWin 이 화면 버퍼를 잃어버리는 팩의 판이면 고친 꾸러미를 받아 바꾼다. 데스크탑이 돌고 있으면 받아만 두고, 데스크탑을 다시 띄우기 직전이나 다음에 앱이 뜰 때 한다. 그동안 데스크탑은 내린 채다. 모르는 판(사람이 apt 로 올린 것, 더 새 팩)이 하나라도 있으면 손대지 않는다.
- 영상 하드웨어 해독([ADR-0085](adr/0085-guest-video-decode.md), 기본 끔)은 스위치를 따라 `guest/VideoDecodeAfterInstall` 이 부품을 받아 판마다의 폴더에 놓거나 지운다. 데스크탑을 띄울 때 `:wayland` 가 드라이버의 환경 변수를 넣고 데몬을 띄워 지킨다 (`gui/DesktopVideo`). avf 판은 받는 것이 없다: 데스크탑을 켤 때 `gui/GuestVideo` 가 우분투에 알리고, 데몬은 `:video` 프로세스(`gui/VideoService`)다 ([ADR-0087](adr/0087-vm-video-decode.md)).
- 다시 설치는 옛 rootfs 를 옆으로 치우고 한다. 중간에 끊기면 다음에 `GuestInstall.recoverSwap` 이 되돌리거나 마무리한다.

**이름 찾기** (`guest/GuestNames`, [F-08](FINDINGS.md#f-08)): 게스트의 `getaddrinfo` 는 훅이 rootfs 의 `run/nscd/socket` 으로 앱에 묻고, 앱이 안드로이드의 해석기로 답한다 (비공개 DNS·VPN 을 따름). `/etc/hosts` 의 제 이름 줄은 앱이 채운다 (`guest/GuestHosts`, [F-178](FINDINGS.md#f-178)).

**게스트에서 고치지 말 것.** 아래는 앱이 덮는다.

| 원본 | 게스트 자리 | 언제 덮나 |
|---|---|---|
| `guest/assets/linux/*` | `/usr/local/bin/pocketop-*`, `/usr/local/lib/pocketop/` | 켤 때마다 |
| `guest/rootfs/**`, 빌드한 훅과 libpocketopgpu | 같은 경로 | APK 가 바뀐 뒤 처음 켤 때, 내용이 다른 것만 |

앱이 이제 놓지 않는 파일은 `guest/assets/retired-files.list` 에 낸 적 있는 내용의 해시와 함께 적는다. 앱(`guest/RetiredFiles`)이 게스트 프로그램을 띄우기 전에 그 내용 그대로인 것만 지운다: 사람이 고친 것과 확장이 기록에 가진 것은 남는다 ([ADR-0065](adr/0065-retired-guest-files-by-hash.md)). 파일을 빼거나 놓지 않게 바꿀 때 이 목록에 더한다.

**지운 앱** (결정 104, `/usr/local/lib/pocketop/removed_apps.py`): 기본 데스크탑에 넣었는데 지금 없는 앱을 `/var/lib/pocketop/removed-apps` 에 적고, 그 이름을 `/etc/apt/preferences.d/pocketop-removed` 에 Pin-Priority -1 로 적는다.

- 후보는 팩이 넣은 앱(메뉴에 실행 항목이 있는 패키지, `usr/local/share/pocketop/desktop-apps.list`, 팩을 바꾸면 `tools/rootfs/desktop-apps-list.py` 로 다시 뽑는다)과, 게스트에서 돌지 않아 넣지 않는 것(`LEFT_OUT`)이다. 라이브러리는 적지 않는다: 막으면 나중에 까는 프로그램의 의존성이 깨진다.
- 적는 때: dpkg 가 돈 뒤와 `apt update` 뒤(apt 훅 `70pocketop-removed`), 데스크탑 팩을 풀기 전(앱, 풀면 사람이 비운 자리가 다시 찬다), 데스크탑 설치 끝. 데스크탑 표시가 없거나 Plasma·KWin 이 없으면 적지 않는다.
- 사람이 `apt install <이름>` 으로 깔면 풀린다. Pin -1 은 이름만 준 설치도 막아서, `/usr/local/sbin/apt`·`apt-get` 껍데기가 apt 가 고르기 전에 그 이름을 뺀다. 다른 길로 깔았으면 다음 apt 뒤에 빠진다.
- 데스크탑을 다시 깔면 `desktop_pack.py` 가 그 패키지를 상태에 넣지 않고, 앱이 푼 그 파일을 팩의 파일 목록(앱이 `var/lib/pocketop/pack/lists/` 로 꺼내 둔다)대로 걷는다.
- 데스크탑 지우기는 목록과 규칙도 지운다.

사용자가 고칠 수 있는 자리는 `~/.config/pocketop/` 이다: `desktop-env`(환경 변수), `desktop-software`(KDE 를 소프트웨어로), `desktop-no-gpu`.

**데스크탑** (`pocketop-desktop.sh`): KDE 환경을 맞추고 `startplasma-wayland` 를 띄운다. plasmashell 이나 클립보드 다리, 화면 공유용 PipeWire(`pocketop-screen-share.sh`, [ADR-0007](adr/0007-audio-pipe.md))가 죽으면 `pocketop-plasmashell-keeper.sh` 가 다시 띄운다. KWin 이 죽으면 `pocketop-kwin.sh` 가 데스크탑째 끝낸다: 다시 띄울지는 앱의 `gui/DesktopOwner` 하나가 정한다 ([F-61](FINDINGS.md#f-61)). KWin 이 GPU 를 못 얻었을 때도 한 번 그렇게 한다 ([F-154](FINDINGS.md#f-154)). 시험은 `tools/rootfs/kwin-death-test.sh`. 새로 깐 데스크탑은 KDE 기본에 Breeze Dark, Konsole 이다. 브라우저는 깔지 않는다 (결정 112). 게스트에서 돌지 않는 것(Discover·snapd·파티션 관리자·bluedevil·태블릿 설정)은 넣지 않는다 (결정 104, 아래 '지운 앱').

**웹**: 게스트가 연 주소는 `pocketop-open` → `@pocketop-open` 소켓 → `web/GuestOpen` → `web/BrowserOpen` 을 거쳐 데스크탑 기본 브라우저의 새 탭이 된다 (`pocketop-browser` → `xdg-open`). 앱은 데스크탑 세션 밖에 있어서, 지킴이가 세션 안에서 남긴 `/run/pocketop/pocketop-session-env` 를 읽고 연다.

**AppImage** (`pocketop-appimage`, [ADR-0077](adr/0077-appimage-unpacked-once.md)): Dolphin·`xdg-open` 은 파일 형식 `application/x-pocketop-appimage`(`pocketop-appimage.xml`)로 알아보고 `pocketop-appimage.desktop` 을 부른다. 명령 `appimage …` 은 `command/AppImageCommands` → `guest/GuestAppImages` 로 같은 스크립트를 부른다. 묻고(kdialog) → 풀고(`unsquashfs`, `~/.local/share/pocketop/appimages`) → `AppRun` 을 띄운다. 시험은 `tools/rootfs/appimage-test.py`.

**폰 파일** (`phonefiles`, `guest/PhoneBind`, [ADR-0078](adr/0078-phone-files-in-ubuntu.md), 기본 끔): 우분투의 `/sdcard` 를 폰의 저장소로 연다. 게스트에는 늘 가려 두고, 켰을 때 데스크탑·폰 터미널·즐겨찾기에만 보인다. 백업과 설치 스크립트에는 켜져 있어도 가린다. 끄면 앱이 안드로이드의 권한을 내려놓는다. 게스트를 띄우는 자리를 더하면 `PhoneBindTest` 가 묻는다.

**클립보드** (`clip/ClipboardHub`): 폰 클립보드를 가운데 두고 데스크탑과 스트림 PC 를 잇는다. 데스크탑 쪽은 게스트의 클립보드 다리(`pocketop-clip-bridge.py`)가 Pocketop 의 컴포지터와 KWin 사이를 잇고, 지킴이가 띄우고 되살린다 ([F-170](FINDINGS.md#f-170)). 안드로이드는 앞에 있는 앱에게만 클립보드를 읽히므로, 다른 앱이 앞인 채 모니터에서 일하는 동안은 셸의 경주 상주가 듣고 알린다 (`ClipAway`, [ADR-0079](adr/0079-clipboard-watch-while-behind.md)). PC 의 글은 바뀜을 알려 주지 않아, 스트리밍을 떠날 때와 앱이 포커스를 다시 얻을 때 가져온다. 비밀로 표시된 글은 어느 쪽에서 복사했든 표시째 나른다: 폰에서 온 것은 컴포지터가 `x-kde-passwordManagerHint` 를 붙여 내놓아 Klipper 가 기록하지 않는다. 앱은 보낸 비밀을 잊어, 컴포지터가 다시 떠도 도로 넣지 않는다 (`GuiLink`). 클립보드의 글을 로그·파일·보고에 적는 길을 만들지 않는다.

**위젯** (`widget/`, [ADR-0045](adr/0045-widgets-engine-parts-and-layout.md), [ADR-0069](adr/0069-app-features-and-ubuntu-features.md)): 폰 화면 오른쪽 칸과 머리줄 끝의 값. 무엇을 어떤 차례로 보일지는 앱이 정해 둔 구성이다 (`BuiltinWidgets.SIDE`). 설정에서는 오른쪽 칸을 열고 닫기만 한다(`PocketopSettings.SIDE_COLUMN`). 닫으면 그 칸의 위젯은 엔진에 넘어가지 않고, 머리줄에 시계와 배터리가 나오며(`BuiltinWidgets.WITHOUT_SIDE`), 타일 격자가 화면 전체를 쓴다(`TileLayout`, 자리는 `HomeSlots.Area` 의 다른 열쇠).

```
BuiltinWidgets.shown(오른쪽 칸) ─▶ PhoneWidgets ─▶ WidgetRows ─▶ 뷰 (TextView · UsageView · BatteryView · 알림 줄)
                                     ▲ 값
앱에 든 원천 (WidgetSources: 시계 · 배터리 · 폰 사용량 · 알림) ─▶ WidgetEngine
```

- 언제 읽고 멈추는지는 `WidgetEngine` 하나가 정한다. 안드로이드 클래스를 쓰지 않아 단위 시험이 시계를 손으로 돌린다.
- 폰 사용량은 폰 전체 CPU·GPU·표면 온도를 앱이 읽을 수 없어 셸 권한으로 읽는다 (`usage/UsageSampler`). 그 값을 쓰는 위젯이 보일 때만 돈다. 일꾼 상주가 살아 있으면 표본마다 그에게 묻고, 아니면 폰에서 셸 고리를 돌린다.

**즐겨찾기 타일** (`favourite/`, [ADR-0058](adr/0058-favourite-tiles-written-on-the-phone.md)): 쓰는 사람이 홈의 빈칸에 만든 타일.

```
빈칸 누름·제자리에 놓음 (TileGrid.Adder · Mover.onStay) ─▶ FavouriteDesk ─▶ PocketopSettings.FAVOURITES (Favourites) + HomeSlots
타일 누름 ─▶ FavouriteDesk ─┬ 단축키 ─▶ MonitorApps.strike ─▶ 앞의 모니터 앱 (DesktopApp · MoonlightApp)
                            ├ PC ─▶ MoonlightStream.select
                            └ 앱 · 명령 ─▶ FavouriteRuns (도는 중, 안 된 까닭) ─▶ AndroidFavouritePort ─▶ 게스트 pocketop-favourite.py
```

- 목록을 쓰는 자리는 `screen/phone/FavouriteDesk` 하나로 둔다. 다른 길(디버그)을 더하지 않는다: 명령을 담은 값이다.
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
- 파일과 짝을 바꾸는 일은 `TileIconFiles` 의 스레드 하나에서 차례로 한다. 지운 즐겨찾기의 그림은 지우고, 지금 안 보일 뿐인 타일의 그림은 자리처럼 남긴다. 폰 화면을 세울 때 짝 없는 파일과 파일 없는 짝을 치운다: 옛 백업을 복원한 뒤도 여기서 맞춰진다.
- 백업에는 그림 폴더(`BackupEntries.APP_KEEP`)와 짝(설정)이 같이 든다. 설정 파일로는 옮기지 않는다 (`SettingsFile.DEVICE_ONLY`).

**알림 목록** (`notify/SideAlerts`, #195): 우분투의 프로그램이 보낸 알림은 메모리의 목록 하나로 가고, 폰 화면 오른쪽 칸의 앱 위젯 `pocketop/alerts` 가 그린다(`screen/phone/PhoneWidgets.alerts`). 남이 쓴 글이라 파일과 로그에 남기지 않는다 (ADR-0063 결정 3). 폰의 알림창에 띄우는 일은 알림의 입구가 한다 (결정 111).

**폰 화면의 색과 배경** (`ui/PocketopColors`, `settings/BackgroundColor`): 배경 사진과 테마는 없다 (결정 130).
- 화면의 색은 `ui/PocketopColors` 에서 꺼낸다. 읽히지 않는 색을 고치는 것도 여기다. 새 화면에 `Palette` 의 색을 바로 쓰면 설정의 배경색을 따르지 않는다.
- 배경색(`PocketopSettings.PHONE_COLOR`)은 `black`·`navy`·`#rrggbb` 다. 직접 고르는 창은 `screen/settings/ColorPicker` 이고, 창·`settings set`·가져오기가 모두 `settings/BackgroundColor` 를 지나 글이 읽히지 않는 밝은 색은 색조를 지킨 채 어둡게 맞춰 저장된다. 모니터 바탕은 KDE 의 바탕화면 설정에서 한다 (결정 114).

## 옛 폰에서 치우는 것

앱에서 뺀 기능(손질과 herdr 0.5.5, 마켓·확장·MCP·크래시 자동 보고·배경 사진 0.6.0)이 폰에 남긴 것을 치우는 자리다. 까닭은 [ADR-0069](adr/0069-app-features-and-ubuntu-features.md)·[ADR-0070](adr/0070-command-line-and-grades.md), 옛 규격과 결정은 [물러난 결정](history/README.md).

| 남은 것 | 치우는 곳 |
|---|---|
| 앱이 게스트에 놓았던 파일 (확장 엔진, 손질, herdr, MCP 다리) | `guest/assets/retired-files.list` + `guest/RetiredFiles`: 내용이 그대로인 것만. 확장 엔진의 기록에 든 경로는 남긴다 |
| 앱의 `files/extensions`·`catalog`·`ext-install`·`wallpaper` | `settings/RetiredAppFiles`, 앱이 뜰 때. `files/background`(옛 배경 사진의 원본 사본)는 남긴다 |
| `/run/pocketop/mcp.sock`·`mcp.token`, `~/.claude.json` 의 옛 항목 | 앱. 뒤의 것은 앱이 쓴 꼴 그대로인 것만 (`guest/OldMcpEntries`, 원본 `guest/assets/mcp-unlink.py`) |
| `files/crash/out`·`state.json`·`asked` | `AndroidCrash.sweep` |
| 확장 테마가 적어 둔 폰 화면의 색과 글꼴 설정 (`phoneColors`·`phoneFont`) | `PocketopSettings.dropRetired`, 앱이 열 때. 앱 배경색 설정은 남긴다 |
| Plasma 갱신 폴더의 `pocketop-*.js`, 바탕 터미널이 남긴 KDE 설정의 줄 (앱 0.5.0 까지) | `pocketop-desktop` 이 켤 때 (`drop_desktop_term`) |

확장이 깐 파일·패키지·자료(`/opt/pocketop/ext`, `/opt/pocketop/bin` 의 감싸개, 엔진 기록)는 건드리지 않는다. 옛 위젯 배치 설정은 읽지 않는다.
