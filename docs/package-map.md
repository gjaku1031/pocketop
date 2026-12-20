# 패키지 지도와 옮길 계획

0.6.0 구조 작업([ADR-0072](adr/0072-screen-command-feature-and-comments.md))에서 앱 Java 파일을 어느 패키지로 옮길지 적은 표다. 층과 방향은 [층과 패키지](layers.md), 검사는 `tools/ci/layer-check.py`.
이 표는 `060` 의 한 때(걷어내기 뒤, 옮기기 전)를 찍은 것이다. 묶음 하나를 옮길 때마다 그 묶음의 줄을 지우고 `layers.md` 의 클래스 표도 같이 줄인다.

- 이름은 `io.github.gjaku1031.pocketop` 아래의 것이다. `(맨 위)` 는 그 패키지 자신이다.
- **옮기지 않는 것**: 매니페스트의 진입점(`AndroidManifest.xml` 이 이름으로 찾는다), JNI 함수 이름에 묶인 클래스(네이티브 함수 이름이 `Java_<패키지>_<클래스>_<메서드>` 꼴이다), 상류에서 온 파일(`com.limelight`, `com.droiddeck`, [third-party](third-party.md) 의 옮겨 온 파일). 표의 '표시' 칸에 적었다.
- 옮기는 일은 이름만 바꾼다: package·import·접근 제한자 말고 바뀌는 줄이 없어야 한다. 동작 고침과 섞지 않는다 (ADR-0072 결정 7).

## 묶음 (한 PR 로 옮길 단위, 이 차례로)

'부르는 파일' 은 묶음 밖에서 이 묶음의 클래스를 부르는 파일 수(import 를 고칠 곳), '짧은 이름' 은 묶음이 같은 패키지에서 import 없이 부르던 클래스 수(import 를 더할 곳), '공개로' 는 지금 package-private 인데 밖에서 부르게 되어 `public` 을 붙일 클래스다. 메서드·필드의 접근 제한자는 컴파일러가 알려 주는 대로 넓힌다.
'이름이 적힌 곳' 은 저장소의 Java 밖 파일(문서, `tools/ci/*-allow.txt`, `lint-baseline.xml`, 시험 자원)에서 그 파일의 경로나 전체 이름이 나오는 곳이다: 같이 고친다.

| 차례 | 묶음 | 파일 | 줄 | 부르는 파일 | 짧은 이름 | 공개로 | 시험 | 이름이 적힌 곳 | 위험 |
|---|---|---|---|---|---|---|---|---|---|
| 1 | 기반 `log` | 3 | 209 | 20 | 0 | 1 | 5 | `android/app/src/main/cpp/pocketoppace/masked_title.h`, `docs/adr/0047-problem-report-allowlist-and-preview.md`, `guest/libpocketopgpu/crash.c` | 낮음: import 만 |
| 2 | 기능 `backup` | 10 | 2439 | 8 | 12 | 1 | 19 | `CODING_STANDARDS.md`, `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/res/values-ko/strings.xml`, `android/app/src/main/res/values/strings.xml`, `docs/FINDINGS.md`, `tools/ci/deck-allow.txt`, `tools/ci/f30-allow.txt`, `tools/ci/f30-check.sh` | 보통: 백업 형식이 머지 조건(파일만 옮기고 diff 검사), 시험이 가장 많다 |
| 3 | 작은 자리 옮김 | 4 | 536 | 4 | 5 | 2 | 3 | 없음 | 낮음 |
| 4 | 기능 `monitorapp` | 6 | 594 | 11 | 2 | 6 | 11 | 없음 | 낮음 |
| 5 | 기능 `input` 으로 합치기 | 8 | 1035 | 10 | 1 | 7 | 7 | `tools/ci/error-text-allow.txt` | 보통: `input ↔ shellinput` 물림이 생긴다 |
| 6 | 기능 `session` | 10 | 900 | 17 | 11 | 7 | 6 | 없음 | 보통: 종료 순서, `process-check.py` 가 보는 이름 |
| 7 | 화면 `screen.monitor` | 6 | 996 | 3 | 9 | 3 | 4 | `android/app/lint-baseline.xml` | 낮음: lint 기준선 경로 |
| 8 | 화면 `screen.settings` | 7 | 1105 | 10 | 6 | 6 | 6 | 없음 | 낮음 |
| 9 | 화면 `screen.moonlight`·`screen.terminal` | 3 | 1444 | 3 | 12 | 2 | 2 | `android/app/lint-baseline.xml` | 낮음: lint 기준선 경로 |
| 10 | 화면 `screen.notice`·`screen.guide` | 5 | 1036 | 4 | 10 | 0 | 1 | `docs/FINDINGS.md` | 보통: package-private 멤버를 넓힐 것이 많다 |
| 11 | 화면 `screen.phone` | 20 | 3874 | 14 | 21 | 6 | 12 | `android/app/lint-baseline.xml` | 높음: 크기, `PocketopActivity` 와 서로 package-private 를 부른다, lint 기준선 경로 |
| 12 | 명령 `command` (다른 워커 뒤) | 4 | 1729 | 9 | 13 | 3 | 1 | `tools/ci/error-text-allow.txt` | 보통: 다른 워커의 파일과 겹친다 |

묶음마다 더 볼 것:

- **1. 기반 `log`**: `Masked` 를 스무 파일이 쓴다(import 만 바뀜). 지금은 `layers.md` 의 클래스 표가 이 셋을 기반으로 쳐 주지만, 실제 패키지는 `report` 라 `report` 와 `text`·`gui`·`moonlight`·`pacesetter` 가 물린 꼴이다. 옮기면 표의 세 줄이 빠진다. 먼저 하면 뒤 묶음의 import 가 한 번에 맞는다.
- **2. 기능 `backup`**: 백업 형식(머지 조건)은 그대로다: 파일만 옮긴다. `guest/BackupEntries` 는 `CODING_STANDARDS.md` 에 경로째 나온다. `ImportSwap`(바꿔치기 되돌리기는 설치가 한다)·`GuestWork`(설치와 같이 잡는 자리)·`Trees` 는 `guest` 에 남겨 `backup → guest` 한쪽으로만 부르게 한다. 다만 `ImportSwap` 이 우분투 폴더 이름을 `BackupEntries.GUEST_DIR` 로 읽어 `guest → backup` 이 하나 남는다: 그 이름을 `guest` 쪽 상수로 두고 `BackupEntries` 가 그것을 쓰게 하면 풀린다(같은 값, 동작 그대로).
- **3. 작은 자리 옮김**: 서로 다른 패키지로 가는 네 파일이라 하나씩 커밋한다. `TileIconFiles` 는 `docs/ARCHITECTURE.md` 의 그림에 나온다.
- **4. 기능 `monitorapp`**: `MonitorApps` 는 `Session` 이 쥐고 `PocketopActivity` 가 연다. `DesktopApp`·`MoonlightApp` 이 `PocketopActivity` 를 아는 것(어긋남)은 옮긴 뒤에도 남는다: 경계 고침 카드의 몫.
- **5. 기능 `input` 으로 합치기**: `InputCapture` 가 `shellinput` 의 받는 쪽을 쓰고 `shellinput` 은 `input.KeyStroke`·`KeyLocations` 를 써서 옮기면 `input ↔ shellinput` 이 물린다: 값 타입 둘을 아래로 떼거나 `InputCapture` 를 따로 두는 것은 경계 고침 카드. `KeyRoute` 는 `docs/ARCHITECTURE.md`·용어집에 나온다. `AndroidKeyGrab` 은 리플렉션으로 삼성 클래스를 찾는다(우리 이름과 무관, 옮겨도 된다).
- **6. 기능 `session`**: `pacesetter.PairingReceiver` 가 `PocketopOff`(꺼둠 표시)를 읽어 옮기면 `pacesetter ↔ session` 이 물린다: 꺼둠 표시를 아래(예: `settings`)에 두거나 포트로 넘기는 것은 경계 고침 카드. `Session` 은 `process-check.py` 가 이름으로 본다(`:wayland` 에서 부르지 않기): 접근자 이름은 그대로라 검사도 그대로다. `QuitLater` 는 화면(`PhoneHeadline`·`SettingsUbuntu`·`UbuntuInfo`)을 불러 옮긴 뒤 기능 → 화면 어긋남으로 남는다.
- **7. 화면 `screen.monitor`**: `MonitorPresentation` 은 `PocketopActivity` 의 필드다. `OverlayView` 는 lint 기준선(`lint-baseline.xml`)에 경로가 있어 같이 고친다(안 고치면 기준선이 안 맞아 lint 가 실패한다).
- **8. 화면 `screen.settings`**: `Legal` 은 빌드의 `legalAssets` 와 짝이지만 클래스 이름은 빌드가 모른다.
- **9. 화면 `screen.moonlight`·`screen.terminal`**: `GhosttyView` 는 `terminal.GhosttyBackend` 가 부른다(기능 → 화면, 옮긴 뒤에도 남음).
- **10. 화면 `screen.notice`·`screen.guide`**: 다섯 클래스는 이미 public 이지만 `notice.PhoneModal`·`MonitorModal` 은 같은 패키지의 package-private 멤버(`Notices`·`ModalRule` 등)를 많이 쓴다: 메서드를 넓힐 것이 많을 수 있다. `setup.SetupActivity` 는 매니페스트라 옮기지 않는다.
- **11. 화면 `screen.phone`**: 가장 크다(20 파일). `PhoneScreen` 과 `PocketopActivity` 가 서로의 package-private 를 많이 부른다. 둘로 쪼개도 된다(상태·타일 순수 클래스 먼저, 뷰 나중).
- **12. 명령 `command` (다른 워커 뒤)**: **다른 워커(remote-allow, wd-worker-fix2)가 060 에 들어간 뒤에** 한다. `PocketopCommands`·`ScreenFeatures` 는 `PocketopActivity`·화면을 불러 옮겨도 명령 → 화면 어긋남이 남는다(경계 고침 카드).

### 다 옮긴 뒤의 어림

클래스 표 없이 패키지 표만으로 셈한 값이다 (진입점은 조립으로). 남는 것은 옮기기로 풀리지 않는 부름이라 경계 고침(포트·생성자로 넘기기·명령으로)의 몫이다.

- 방향 어긋남 74 곳: 기능 → 조립 21, 화면 → 조립 17, 기능 → 화면 12, 명령 → 화면 8, 기반 → 기능 7, 명령 → 조립 5, 기능 → 명령 4
- 서로 물린 기능 패키지 8 쌍: `backup` ↔ `guest`, `connectrace` ↔ `settings`, `connectrace` ↔ `shellworker`, `guest` ↔ `pacesetter`, `input` ↔ `shellinput`, `pacesetter` ↔ `session`, `pacesetter` ↔ `shellworker`, `usage` ↔ `widget`

## 파일마다

'갈 곳' 이 비었으면 옮기지 않는다. '묶음' 은 위 표의 차례다.

### `(맨 위)`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidBackupPort` | `backup` | 2 | 백업 진행의 기기 쪽 |  |
| `AndroidKeyGrab` | `input` | 5 | 키 잡기의 삼성 구현 |  |
| `AndroidPhoneScreenSources` | `screen.phone` | 11 | 상태의 기기 쪽 원천 |  |
| `AndroidPocketopQuit` | `session` | 6 | 종료의 기기 쪽 |  |
| `AndroidSessionPlatform` | `session` | 6 | 세션의 기기 쪽 |  |
| `AudioPage` | `screen.phone` | 11 | 소리 페이지 |  |
| `AutoStartReceiver` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `CableHelp` | `screen.phone` | 11 | 케이블 안내 |  |
| `CursorLayer` | `screen.monitor` | 7 | 커서 레이어 |  |
| `CursorSprite` | `screen.monitor` | 7 | 커서 레이어의 SurfaceControl |  |
| `DebugCommands` | `command` | 12 | adb 디버그 입구 |  |
| `DebugFiles` | `report` | 3 | 진단 로그 복사 (보고의 일) |  |
| `DebugWords` | `command` | 12 | 디버그 낱말 해석 |  |
| `DesktopApp` | `monitorapp` | 4 | 데스크탑 모니터 앱 |  |
| `DesktopText` | `input` | 5 | 데스크탑 한글 내보낼 곳 |  |
| `FavouriteDesk` | `screen.phone` | 11 | 즐겨찾기 타일 화면 |  |
| `GuestPictures` | `screen.phone` | 11 | 타일의 게스트 그림 |  |
| `GuideActivity` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `InputCapture` | `input` | 5 | 키보드·마우스 잡기 |  |
| `KeepAwake` | `session` | 6 | 폰을 깨워 둘지 |  |
| `KeyGrab` | `input` | 5 | 키 잡기 포트 |  |
| `KeyRoute` | `input` | 5 | 키 갈래 (순수) |  |
| `KeyboardLayoutWatch` | `input` | 5 | 게스트에 넘길 키보드 배열 |  |
| `Legal` | `screen.settings` | 8 | 앱에 담은 라이선스 읽기 |  |
| `LicensePage` | `screen.settings` | 8 | 라이선스 페이지 |  |
| `LogRedact` | `log` | 1 | 명령 답의 로그에서 비밀 가리기 |  |
| `MonitorApp` | `monitorapp` | 4 | 모니터 앱 하나의 꼴 |  |
| `MonitorApps` | `monitorapp` | 4 | 모니터 앱의 앞을 정함 |  |
| `MonitorModes` | `monitorapp` | 4 | 모니터 모드 고르기 |  |
| `MonitorNotice` | `monitorapp` | 4 | 모니터 안내의 까닭 |  |
| `MonitorPresentation` | `screen.monitor` | 7 | 모니터 전체화면 |  |
| `MonitorShow` | `screen.monitor` | 7 | 모니터 화면을 언제 띄울지 |  |
| `MonitorStatusPopup` | `screen.phone` | 11 | 모니터 상태 창 |  |
| `MonitorSummary` | `screen.phone` | 11 | 모니터 요약 |  |
| `MoonlightApp` | `monitorapp` | 4 | 문라이트 모니터 앱 |  |
| `MoonlightPage` | `screen.moonlight` | 9 | 문라이트 페이지 |  |
| `MouseLagProbe` | `input` | 5 | 마우스 지연 재기 |  |
| `NoticeBoard` | `screen.phone` | 11 | 알림 타일·페이지가 보일 것 |  |
| `NoticePage` | `screen.phone` | 11 | 지난 알림 페이지 |  |
| `OverlayView` | `screen.monitor` | 7 | 모니터 창의 맨 위 뷰 |  |
| `PhoneHeadline` | `screen.phone` | 11 | 머리줄 |  |
| `PhoneScreen` | `screen.phone` | 11 | 폰 화면 세우기·누름 |  |
| `PhoneScreenGather` | `screen.phone` | 11 | 폰 화면 상태 모으기 |  |
| `PhoneScreenPages` | `screen.phone` | 11 | 다시 그리기 |  |
| `PhoneScreenState` | `screen.phone` | 11 | 폰 화면 상태 묶음 |  |
| `PhoneScreenTiles` | `screen.phone` | 11 | 타일 (순수) |  |
| `PhoneTerminal` | `screen.terminal` | 9 | 폰 터미널 화면 |  |
| `PhoneWallpaper` | `screen.phone` | 11 | 폰 배경 사진 |  |
| `PhoneWidgets` | `screen.phone` | 11 | 위젯 칸 그리기 |  |
| `PocketopActivity` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `PocketopApp` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `PocketopCommands` | `command` | 12 | 명령 코어를 세우고 포트를 잇는다 |  |
| `PocketopCursor` | `screen.monitor` | 7 | 모니터 커서 |  |
| `PocketopDebugWords` |  |  | Activity 에 붙는 디버그 낱말: Activity 를 아는 조립 |  |
| `PocketopOff` | `session` | 6 | 꺼둠 표시 |  |
| `PocketopQuit` | `session` | 6 | 종료 순서 (순수) |  |
| `PocketopService` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `QuitLater` | `session` | 6 | 종료 때로 미룬 우분투 일 |  |
| `QuitWait` | `session` | 6 | 종료 전에 기다릴 뒷 일 |  |
| `RateWindow` | `screen.phone` | 11 | 주사율 창 |  |
| `RemoteCloseReceiver` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `ReportPage` | `screen.settings` | 8 | 문제 보고 페이지 |  |
| `RestartActivity` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `RouteTally` | `input` | 5 | 키 갈래 세기 |  |
| `ScreenFeatures` | `command` | 12 | 화면 기능의 명령 포트 구현 |  |
| `Session` | `session` | 6 | 세션 |  |
| `SessionNotice` | `session` | 6 | 상시 알림의 글 |  |
| `SettingsPage` | `screen.settings` | 8 | 설정 화면에 보일 것 (순수) |  |
| `SettingsUbuntu` | `screen.settings` | 8 | 설정의 우분투 묶음 |  |
| `SettingsView` | `screen.settings` | 8 | 설정 화면의 뷰 |  |
| `SideClock` | `widget` | 3 | 시계 위젯의 글자 |  |
| `TileIconFiles` | `settings` | 3 | 아이콘 그림 파일과 짝 (`TileIcons` 옆) |  |
| `TileIconImages` | `screen.phone` | 11 | 타일 아이콘 읽기 |  |
| `TimeZoneWatch` | `session` | 6 | 시간대 바뀜 |  |
| `UbuntuInfo` | `screen.settings` | 8 | 우분투 묶음이 읽는 값 |  |
| `UsbPlug` | `screen.phone` | 11 | USB-C 꽂힘 |  |
| `Watchdog` |  |  | 감시 작업의 판단, 진입점 곁 |  |
| `WatchdogJob` |  |  | 진입점 (매니페스트·예약 작업) | 매니페스트 |
| `WidgetSources` | `widget` | 3 | 앱에 든 위젯 원천 |  |
| `package-info` |  |  |  |  |

### `camera`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `CameraChoice` |  |  |  |  |
| `CameraFeed` |  |  |  |  |
| `CameraList` |  |  |  |  |
| `CameraProtocol` |  |  |  |  |
| `CameraSession` |  |  |  |  |
| `FrameGeometry` |  |  |  |  |
| `FrameSender` |  |  |  | JNI 이름 |
| `package-info` |  |  |  |  |

### `capability`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidReadings` |  |  |  |  |
| `Api` |  |  |  |  |
| `Capabilities` |  |  |  |  |
| `Capability` |  |  |  |  |
| `CapabilityTable` |  |  |  |  |
| `DexSigns` |  |  |  |  |
| `DexTakeover` |  |  |  |  |
| `DexWatch` |  |  |  |  |
| `Gpu` |  |  |  |  |
| `GpuName` |  |  |  |  |
| `LocalNetwork` |  |  |  |  |
| `Readings` |  |  |  |  |
| `SamsungDex` |  |  |  |  |
| `ShellAnswer` |  |  |  |  |
| `Verdict` |  |  |  |  |
| `package-info` |  |  |  |  |

### `childlimit`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `ChildProcessLimit` |  |  |  | 상류에서 옴 |
| `ChildProcessLimitKeeper` |  |  |  |  |
| `package-info` |  |  |  |  |

### `clip`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `ClipRelay` |  |  |  |  |
| `ClipboardHub` |  |  |  |  |
| `ShellClip` |  |  |  |  |
| `package-info` |  |  |  |  |

### `command`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `ApprovalLimit` |  |  |  |  |
| `BackupCommands` |  |  |  |  |
| `Call` |  |  |  |  |
| `Command` |  |  |  |  |
| `CommandCatalog` |  |  |  |  |
| `CommandSocket` |  |  |  |  |
| `CommandStatus` |  |  |  |  |
| `CommandToken` |  |  |  |  |
| `Commands` |  |  |  |  |
| `DeveloperCommands` |  |  |  |  |
| `Entrance` |  |  |  |  |
| `Exchange` |  |  |  |  |
| `Exit` |  |  |  |  |
| `FileCommands` |  |  |  |  |
| `Gate` |  |  |  |  |
| `Grade` |  |  |  |  |
| `GuestCommands` |  |  |  |  |
| `GuestPath` |  |  |  |  |
| `Help` |  |  |  |  |
| `HomeCommands` |  |  |  |  |
| `Jobs` |  |  |  |  |
| `LogCommands` |  |  |  |  |
| `MediaCommands` |  |  |  |  |
| `MonitorCommands` |  |  |  |  |
| `MoonlightCommands` |  |  |  |  |
| `NotCommands` |  |  |  |  |
| `NotifyCommands` |  |  |  |  |
| `PacesetterCommands` |  |  |  |  |
| `Phone` |  |  |  |  |
| `RemoteCommands` |  |  |  |  |
| `Reply` |  |  |  |  |
| `ScreenCalls` |  |  |  |  |
| `ScreenPorts` |  |  |  |  |
| `ScreenTakeLimit` |  |  |  |  |
| `SettingsCommands` |  |  |  |  |
| `UbuntuFacts` |  |  |  |  |
| `UpdateCommands` |  |  |  |  |
| `WorkCommands` |  |  |  |  |
| `package-info` |  |  |  |  |

### `connectrace`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `ClipDoor` |  |  |  |  |
| `ConnectRace` |  |  |  |  |
| `ConnectRaceMain` |  |  |  | `class.getName()` 으로 상주를 띄우고 찾음 |
| `DoorAuth` |  |  |  |  |
| `Hal` |  |  |  |  |
| `HalFailure` |  |  |  |  |
| `HalMode` |  |  |  |  |
| `ModePick` |  |  |  |  |
| `QtiDisplayConfig` |  |  |  |  |
| `RaceLoop` |  |  |  |  |
| `RaceShell` |  |  |  |  |
| `RaceTrial` |  |  |  |  |
| `Rehearsal` |  |  |  |  |
| `Residents` |  |  |  |  |
| `SamsungPlugHint` |  |  |  |  |
| `ShellClipboard` |  |  |  |  |
| `package-info` |  |  |  |  |

### `failure`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `FailureText` |  |  |  |  |
| `ShownFailure` |  |  |  |  |
| `package-info` |  |  |  |  |

### `favourite`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidFavouritePort` |  |  |  |  |
| `Favourite` |  |  |  |  |
| `FavouriteRuns` |  |  |  |  |
| `Favourites` |  |  |  |  |
| `Shortcut` |  |  |  |  |

### `guest`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `Backup` | `backup` | 2 | 백업 파일 쓰기·풀기·복원 |  |
| `BackupCipher` | `backup` | 2 | 백업 암호화 |  |
| `BackupEntries` | `backup` | 2 | 백업 안의 이름 규칙 |  |
| `BackupPrefs` | `backup` | 2 | 백업의 앱 설정 |  |
| `BackupRunner` | `backup` | 2 | 백업 진행 (프로세스에 하나) |  |
| `DesktopPack` |  |  |  |  |
| `Fetch` |  |  |  |  |
| `GlibcPatch` |  |  |  |  |
| `GuestFiles` |  |  |  |  |
| `GuestInstall` |  |  |  |  |
| `GuestManifest` |  |  |  |  |
| `GuestNameLookups` |  |  |  |  |
| `GuestNameProtocol` |  |  |  | 상류에서 옴 |
| `GuestNameServer` |  |  |  | 상류에서 옴 |
| `GuestNames` |  |  |  | 상류에서 옴 |
| `GuestScripts` |  |  |  |  |
| `GuestSize` |  |  |  |  |
| `GuestSocket` |  |  |  |  |
| `GuestState` |  |  |  |  |
| `GuestStop` |  |  |  |  |
| `GuestTar` | `backup` | 2 | 백업의 우분투 칸을 tar 로 |  |
| `GuestTimeZone` |  |  |  |  |
| `GuestWork` |  |  |  |  |
| `ImportPrefs` | `backup` | 2 | 다른 앱 백업의 설정 옮기기 |  |
| `ImportSwap` |  |  |  |  |
| `JobRecord` |  |  |  |  |
| `LastBackup` | `backup` | 2 | 마지막 백업 날짜 |  |
| `LinuxRuntime` |  |  |  |  |
| `MarkedProcesses` |  |  |  |  |
| `OldMcpEntries` |  |  |  |  |
| `OneGzip` |  |  |  |  |
| `Relocation` | `backup` | 2 | 백업 안 우분투를 이 앱 자리로 |  |
| `RetiredFiles` |  |  |  |  |
| `TarExtract` |  |  |  |  |
| `TarReader` |  |  |  |  |
| `Trees` |  |  |  |  |
| `TurnipUpdate` |  |  |  |  |
| `WineFinish` |  |  |  |  |
| `package-info` |  |  |  |  |

### `gui`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AudioOut` |  |  |  |  |
| `CompositorHold` |  |  |  |  |
| `DesktopLeftovers` |  |  |  |  |
| `DesktopLife` |  |  |  |  |
| `DesktopOwner` |  |  |  |  |
| `DesktopRestarts` |  |  |  |  |
| `GuiClient` |  |  |  |  |
| `GuiCommands` |  |  |  |  |
| `GuiLink` |  |  |  |  |
| `GuiService` |  |  | 진입점 (매니페스트, `:wayland`) | 매니페스트 |
| `OutputRefresh` |  |  |  |  |
| `PaceSetting` |  |  |  |  |
| `package-info` |  |  |  |  |

### `input`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `HangulComposer` |  |  |  |  |
| `HangulInput` |  |  |  |  |
| `HangulKeys` |  |  |  |  |
| `KeyLocations` |  |  |  |  |
| `KeyStroke` |  |  |  |  |
| `KeyboardGlyphs` |  |  |  | 상류에서 옴 |
| `KeyboardLayout` |  |  |  |  |
| `KeyboardLayoutMatch` |  |  |  |  |
| `MouseCircle` |  |  |  |  |
| `MouseController` |  |  |  |  |
| `MouseLag` |  |  |  |  |
| `package-info` |  |  |  |  |

### `media`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `BlockReasons` |  |  |  |  |
| `MediaInUse` |  |  |  |  |
| `MediaPermission` |  |  |  |  |
| `Mic` |  |  |  |  |
| `MicChoice` |  |  |  |  |
| `MicDemand` |  |  |  |  |
| `MicIn` |  |  |  |  |
| `MicWatch` |  |  |  |  |
| `package-info` |  |  |  |  |

### `memory`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `MemoryKeeper` |  |  |  |  |
| `MemoryTrim` |  |  |  |  |
| `package-info` |  |  |  |  |

### `moonlight`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidLans` |  |  |  |  |
| `AndroidStreamEngine` |  |  |  |  |
| `BadSpell` |  |  |  |  |
| `DecoderStall` |  |  |  | 상류에서 옴 |
| `FramePacer` |  |  |  |  |
| `FrameTrace` |  |  |  |  |
| `KeyTiming` |  |  |  |  |
| `MoonlightStream` |  |  |  |  |
| `PcCursorLook` |  |  |  |  |
| `RelaunchDecision` |  |  |  |  |
| `StreamAudio` |  |  |  |  |
| `StreamFailure` |  |  |  |  |
| `StreamInput` |  |  |  |  |
| `StreamKeys` |  |  |  |  |
| `StreamLans` |  |  |  |  |
| `StreamLog` |  |  |  |  |
| `StreamMenu` |  |  |  |  |
| `StreamNames` |  |  |  |  |
| `StreamPc` |  |  |  |  |
| `StreamRoute` |  |  |  |  |
| `StreamSettings` |  |  |  |  |
| `StreamUsage` |  |  |  |  |
| `StreamWay` |  |  |  |  |
| `VpnLoss` |  |  |  |  |
| `WifiNap` |  |  |  |  |
| `package-info` |  |  |  |  |

### `notice`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidNotices` |  |  |  |  |
| `AndroidUnlock` |  |  |  |  |
| `ModalRule` |  |  |  |  |
| `MonitorModal` | `screen.notice` | 10 | 모니터 모달의 뷰 |  |
| `MonitorModalFlow` |  |  |  |  |
| `MonitorModalRule` |  |  |  |  |
| `NoticePhone` |  |  |  |  |
| `Notices` |  |  |  |  |
| `Outcome` |  |  |  |  |
| `PastNotices` |  |  |  |  |
| `PhoneModal` | `screen.notice` | 10 | 폰 모달의 뷰 |  |
| `PocketopRequest` |  |  |  |  |
| `SecretCard` | `screen.notice` | 10 | 비밀값 입력 카드 |  |
| `SecretStay` |  |  |  |  |
| `SystemNotice` |  |  |  |  |
| `UnlockSkip` |  |  |  |  |
| `package-info` |  |  |  |  |

### `notify`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidPhoneNotify` |  |  |  |  |
| `Notifier` |  |  |  |  |
| `NotifyFlood` |  |  |  |  |
| `SideAlerts` |  |  |  |  |
| `package-info` |  |  |  |  |

### `pacesetter`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `ActualRefresh` |  |  |  |  |
| `ActualRefreshFeed` |  |  |  |  |
| `AdbCommands` |  |  |  |  |
| `AdbPorts` |  |  |  |  |
| `AndroidKeyExpiry` |  |  |  |  |
| `AndroidWirelessReturn` |  |  |  |  |
| `BeatMeter` |  |  |  |  |
| `DiscoveryLog` |  |  |  |  |
| `GuestAdb` |  |  |  |  |
| `KeyExpiry` |  |  |  |  |
| `LocalAdbd` |  |  |  |  |
| `Monitor` |  |  |  |  |
| `MonitorFeed` |  |  |  |  |
| `MonitorPacesetter` |  |  |  |  |
| `MonitorRate` |  |  |  |  |
| `PacesetterFlow` |  |  |  |  |
| `PacesetterStatus` |  |  |  |  |
| `PairingPrefs` |  |  |  |  |
| `PairingReceiver` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `PairingRecord` |  |  |  |  |
| `PhoneCommand` |  |  |  |  |
| `PhoneLink` |  |  |  |  |
| `PhoneLinkFeed` |  |  |  |  |
| `PhoneShell` |  |  |  |  |
| `SecureSettingsGrant` |  |  |  |  |
| `ServiceSearch` |  |  |  |  |
| `SfDump` |  |  |  |  |
| `WirelessDebugging` |  |  |  |  |
| `WirelessReturn` |  |  |  |  |
| `package-info` |  |  |  |  |

### `remote`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidRemote` |  |  |  |  |
| `RemoteTunnel` |  |  |  |  |
| `package-info` |  |  |  |  |

### `report`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidCrash` |  |  |  |  |
| `AndroidNames` |  |  |  |  |
| `AndroidReport` |  |  |  |  |
| `Crash` |  |  |  |  |
| `CrashBox` |  |  |  |  |
| `CrashText` |  |  |  |  |
| `GuestLogs` |  |  |  |  |
| `KnownNames` |  |  |  |  |
| `LogPick` | `log` | 1 | 보고에 담을 로그 태그 표. 로그를 남기는 기능이 본다 |  |
| `Masked` | `log` | 1 | 로그에 사람·기기 이름 가리기. 기능 넷이 이것 하나로 `report` 와 물린다 |  |
| `Redactor` |  |  |  |  |
| `Report` |  |  |  |  |
| `package-info` |  |  |  |  |

### `settings`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AskToTurnOn` |  |  |  |  |
| `CommandLocked` |  |  |  |  |
| `DeviceValues` |  |  |  |  |
| `HomeSlots` |  |  |  |  |
| `PocketopSettings` |  |  |  |  |
| `RetiredAppFiles` |  |  |  |  |
| `SettingEffects` |  |  |  |  |
| `SettingsFile` |  |  |  |  |
| `SettingsTransfer` |  |  |  |  |
| `TileIcons` |  |  |  |  |
| `package-info` |  |  |  |  |

### `setup`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `DesktopStep` |  |  |  |  |
| `Guide` |  |  |  |  |
| `GuideViews` | `screen.guide` | 10 | 설치 가이드의 뷰 |  |
| `PermissionRows` | `screen.guide` | 10 | 권한 줄 뷰 |  |
| `SetupActivity` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `UbuntuStep` |  |  |  |  |
| `WirelessStep` |  |  |  |  |
| `package-info` |  |  |  |  |

### `shellinput`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `DeviceCatalog` |  |  |  |  |
| `DownTimes` |  |  |  |  |
| `Evdev` |  |  |  |  |
| `EvdevKeys` |  |  |  | 상류에서 옴 |
| `ExternalDevices` |  |  |  |  |
| `FieldHold` |  |  |  |  |
| `HoldRule` |  |  |  |  |
| `InputClient` |  |  |  |  |
| `InputDoor` |  |  |  |  |
| `InputLink` |  |  |  |  |
| `InputRelay` |  |  |  |  |
| `InputShell` |  |  |  |  |
| `InputTally` |  |  |  |  |
| `InputWire` |  |  |  |  |
| `KeyInjector` |  |  |  |  |
| `KeySnapshot` |  |  |  |  |
| `LoopGuard` |  |  |  |  |
| `PhoneKeys` |  |  |  |  |
| `ShellInput` |  |  |  |  |
| `ShellInputMain` |  |  |  | `class.getName()` 으로 상주를 띄우고 찾음 |
| `ShellKeyboard` |  |  |  |  |
| `ShellMouse` |  |  |  |  |

### `shellworker`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `ShellWorker` |  |  |  |  |
| `ShellWorkerMain` |  |  |  | `class.getName()` 으로 상주를 띄우고 찾음 |
| `WorkerDoor` |  |  |  |  |
| `WorkerJobs` |  |  |  |  |
| `WorkerLimits` |  |  |  |  |
| `WorkerRequest` |  |  |  |  |
| `WorkerShell` |  |  |  |  |
| `WorkerVerb` |  |  |  |  |
| `package-info` |  |  |  |  |

### `terminal`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `Backlog` |  |  |  |  |
| `GhosttyBackend` |  |  |  |  |
| `GhosttyView` | `screen.terminal` | 9 | 터미널 뷰 (기능 패키지 안의 뷰) |  |
| `GlyphWidths` |  |  |  |  |
| `TermLook` |  |  |  |  |
| `TermRows` |  |  |  |  |
| `TermTheme` |  |  |  |  |
| `TerminalBackend` |  |  |  |  |
| `TerminalGrid` |  |  |  |  |
| `package-info` |  |  |  |  |

### `text`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `GuestLanguage` |  |  |  |  |
| `NotShown` |  |  |  |  |
| `ShownText` |  |  |  |  |
| `Texts` |  |  |  |  |
| `package-info` |  |  |  |  |

### `ui`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `BatteryView` |  |  |  |  |
| `BufferLayer` |  |  |  |  |
| `CursorPicture` |  |  |  |  |
| `FontChoice` |  |  |  |  |
| `Fonts` |  |  |  |  |
| `GuestCursor` |  |  |  |  |
| `IdleView` |  |  |  |  |
| `KeyRows` |  |  |  |  |
| `MonitorDraw` |  |  |  |  |
| `Palette` |  |  |  |  |
| `PocketopArrow` |  |  |  |  |
| `PocketopColors` |  |  |  |  |
| `PocketopLook` |  |  |  |  |
| `Theme` |  |  |  |  |
| `TileGrid` |  |  |  |  |
| `TileLayout` |  |  |  |  |
| `TileMarquee` |  |  |  |  |
| `TileTouch` |  |  |  |  |
| `UsageView` |  |  |  |  |
| `Wallpaper` |  |  |  |  |
| `WrapRow` |  |  |  |  |
| `package-info` |  |  |  |  |

### `update`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `ApkCache` |  |  |  |  |
| `ApkInstaller` |  |  |  |  |
| `Channel` |  |  |  |  |
| `GitHubHttp` |  |  |  |  |
| `GitHubReleases` |  |  |  |  |
| `GitHubSource` |  |  |  |  |
| `InstallResult` |  |  |  |  |
| `InstallResultReceiver` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `Installed` |  |  |  |  |
| `MainRunner` |  |  |  |  |
| `Release` |  |  |  |  |
| `ReleaseSource` |  |  |  |  |
| `Runner` |  |  |  |  |
| `SavedToken` |  |  |  |  |
| `SystemInstaller` |  |  |  |  |
| `TokenExpiry` |  |  |  |  |
| `TokenOffer` |  |  |  |  |
| `UpdateFailure` |  |  |  |  |
| `UpdateOffer` |  |  |  |  |
| `UpdateState` |  |  |  |  |
| `UpdateToken` |  |  |  |  |
| `Updater` |  |  |  |  |
| `package-info` |  |  |  |  |

### `usage`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `Battery` |  |  |  |  |
| `BatteryBadge` |  |  |  |  |
| `ShellUsage` |  |  |  |  |
| `UsageMath` |  |  |  |  |
| `UsageRows` |  |  |  |  |
| `UsageSampler` |  |  |  |  |
| `UsageSnapshot` |  |  |  |  |
| `package-info` |  |  |  |  |

### `vt`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `GhosttyVt` |  |  |  | JNI 이름 |
| `Pty` |  |  |  | JNI 이름 |
| `VtSelfTest` |  |  |  |  |
| `VtTestActivity` |  |  | 진입점 (debug 매니페스트) | 매니페스트 |
| `package-info` |  |  |  |  |

### `web`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `BrowserOpen` |  |  |  |  |
| `GuestOpen` |  |  |  |  |
| `WebUrls` |  |  |  |  |
| `package-info` |  |  |  |  |

### `widget`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `BuiltinWidgets` |  |  |  |  |
| `SharedSources` |  |  |  |  |
| `Widget` |  |  |  |  |
| `WidgetEngine` |  |  |  |  |
| `WidgetRows` |  |  |  |  |
| `WidgetValue` |  |  |  |  |

### `wine`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidWineOpenings` |  |  |  |  |
| `WineOpenings` |  |  |  |  |
| `package-info` |  |  |  |  |

### 상류 (`com.*`)

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `com.droiddeck.launcher.wayland.WaylandCompositor` | | | DroidDeck 컴포지터의 Java 쪽 | 상류에서 옴, JNI 이름 |
| `com.limelight.*` (모듈 `:moonlight`) | | | Moonlight 상류 ([UPSTREAM.md](../android/moonlight/UPSTREAM.md)) | 상류에서 옴, JNI 이름 |
