# 층과 패키지

앱 Java(`io.github.gjaku1031.pocketop` 아래)가 어느 층에 있고 어느 쪽으로 부르는지 적은 표다 ([ADR-0072](adr/0072-screen-command-feature-and-comments.md), [코딩 기준](../CODING_STANDARDS.md)의 "한 방향").
`tools/ci/layer-check.py` 가 이 파일의 표 셋을 그대로 읽는다: 표를 고치면 검사가 따라간다. 표의 꼴(`## 제목` 아래 첫 표, 이름은 `` ` `` 로 두름)은 바꾸지 않는다.

```
조립 ─▶ 화면 ─▶ 명령 ─▶ 기능 ─▶ 기반
 └──────┴───────┴───────┴──▶ (아래 층은 모두 부를 수 있다)
```

- 위가 아래를 부른다. 아래는 위를 모른다: 기능이 `PocketopApp` 으로 캐스트하거나 `PocketopService` 를 부르면 어긋남이다.
- 화면이 값을 **바꾸는** 길은 명령을 지난다. **읽기**는 기능에서 바로 한다 (ADR-0072 결정 2). 그래서 화면 → 기능도 허용한다: 그 부름이 쓰기인지는 검사가 가르지 못해 리뷰에서 본다.
- 기능끼리는 부를 수 있으나 서로 물리지 않는다 (두 패키지가 서로를 부르면 어긋남).
- 지금은 검사가 세어 보고만 한다. 옮기기가 끝나면 `--strict` 로 막는다.

## 층

| 층 | 무엇 | 부를 수 있는 층 |
|---|---|---|
| 조립 | 안드로이드가 이름으로 부르는 진입점(Activity·Service·Receiver·Application)과, 프로세스에 하나인 것을 만들어 잇는 곳 | 조립, 화면, 명령, 기능, 기반 |
| 화면 | 폰 화면·설정 화면·모니터 화면·모달의 뷰와, 무엇을 보일지 정하는 순수 클래스 | 화면, 명령, 기능, 기반 |
| 명령 | 명령 코어(`command`), 그 입구(게스트 소켓·adb·설정 화면), 명령이 기능에 닿는 포트의 구현 | 명령, 기능, 기반 |
| 기능 | 한 가지 일을 하는 패키지. 판단은 순수 자바, 기기 일은 `Port` 뒤 | 기능, 기반 |
| 기반 | 어디서나 쓰는 작은 것: 화면 글 꺼내기, 실패 글, 기기 능력표, 로그 가리기 | 기반 |

## 패키지

패키지의 층은 그 아래 패키지에도 간다 (`screen` 이면 `screen.phone` 도). 맨 위 패키지(`(맨 위)`)만 물려주지 않는다.
아직 없는 패키지(`screen`·`session`·`monitorapp`·`backup`·`log`)는 옮길 곳으로 미리 적어 둔다 ([패키지 지도](package-map.md)).

| 패키지 | 층 | 맡은 일 |
|---|---|---|
| `(맨 위)` | 조립 | 진입점과 조립. 층이 다른 클래스는 아래 클래스 표에 적는다 (옮기기 전까지) |
| `screen` | 화면 | 화면 (옮길 곳: `screen.phone`·`screen.settings`·`screen.monitor`·`screen.moonlight`·`screen.terminal`·`screen.notice`·`screen.guide`) |
| `ui` | 화면 | 그리기 부품: 타일 격자, 색·글꼴, 커서 그림, 배터리·사용량 뷰 |
| `command` | 명령 | 명령 코어와 입구, 명령의 포트 |
| `camera` | 기능 | 폰 카메라 → 게스트의 가짜 웹캠 |
| `childlimit` | 기능 | 자식 프로세스 32 개 한도 풀기 |
| `clip` | 기능 | 클립보드 허브 (폰 ↔ 데스크탑 ↔ 스트림 PC) |
| `connectrace` | 기능 | 셸 uid 상주: 모니터를 꽂는 순간 고주사율 |
| `favourite` | 기능 | 즐겨찾기 타일의 값과 실행 |
| `guest` | 기능 | 게스트 우분투: 런타임·설치·tar·게스트 파일 |
| `gui` | 기능 | `:wayland` 컴포지터 서비스와 메인 쪽 연결, 데스크탑 수명, 소리 내기 |
| `input` | 기능 | 마우스·한글 조합·키보드 배열 |
| `media` | 기능 | 마이크, 쓰는 중 표시, 권한 |
| `memory` | 기능 | 모니터가 꽂히면 메모리 정리 |
| `moonlight` | 기능 | 게임 스트리밍 |
| `notice` | 기능 | Pocketop 알림의 줄과 규칙 |
| `notify` | 기능 | `pocketop notify` 의 폰 알림, 알림 목록 |
| `pacesetter` | 기능 | 모니터 판단, 기준 화면, 무선 디버깅 연결, 도는 주사율 |
| `remote` | 기능 | 원격 통로 |
| `report` | 기능 | 문제 보고 (모으기·가리기), 죽은 자리 |
| `settings` | 기능 | 설정 항목 정의와 저장, 설정 파일, 타일 자리 |
| `setup` | 기능 | 설치 가이드의 단계 판단 |
| `shellinput` | 기능 | 셸 uid 입력 상주와 메인 쪽 받기 |
| `shellworker` | 기능 | 셸 uid 일꾼 상주와 메인 쪽 맡기기 |
| `terminal` | 기능 | 폰 터미널의 엔진과 셸 |
| `update` | 기능 | 앱 업데이트 |
| `usage` | 기능 | 폰 사용량, 배터리 |
| `vt` | 기능 | libghostty-vt JNI (이름 고정) |
| `web` | 기능 | 게스트가 연 주소 → 브라우저 |
| `widget` | 기능 | 폰 화면 위젯의 구성과 값 |
| `wine` | 기능 | Wine 이 창을 여는 동안의 폰 알림 |
| `session` | 기능 | (옮길 곳) 세션, 종료, 꺼둠 |
| `monitorapp` | 기능 | (옮길 곳) 모니터 앱: 데스크탑과 문라이트 가운데 앞에 둘 것 |
| `backup` | 기능 | (옮길 곳) Pocketop 백업과 가져오기 |
| `capability` | 기반 | 기기 능력표, DeX 감시, API 판 |
| `failure` | 기반 | 예외 → 화면의 실패 글 |
| `text` | 기반 | 화면 글 꺼내기, 게스트 언어 |
| `log` | 기반 | (옮길 곳) 로그와 보고에서 이름·비밀 가리기 |

## 클래스

패키지의 층과 다른 클래스다. 대부분 옮길 곳이 정해진 것이고, [패키지 지도](package-map.md)의 묶음대로 옮기면 이 줄을 지운다 (남아 있으면 검사가 알린다).
진입점은 어느 패키지에 있든 조립이다: 매니페스트가 이름으로 찾아 옮기지 않는다.

| 클래스 | 층 | 까닭 (옮길 곳) |
|---|---|---|
| `setup.SetupActivity`, `vt.VtTestActivity` | 조립 | 매니페스트의 진입점 |
| `R`, `BuildConfig` | 기반 | 빌드가 만드는 클래스 (리소스 번호, 빌드 값). 저장소에 파일이 없다 |
| `AudioPage`, `CableHelp`, `FavouriteDesk`, `GuestPictures`, `MonitorStatusPopup`, `MonitorSummary`, `NoticeBoard`, `NoticePage`, `PhoneHeadline`, `PhoneScreen`, `PhoneScreenGather`, `PhoneScreenPages`, `PhoneScreenState`, `PhoneScreenTiles`, `AndroidPhoneScreenSources`, `PhoneWallpaper`, `PhoneWidgets`, `RateWindow`, `TileIconImages`, `UsbPlug` | 화면 | 폰 화면 (`screen.phone`) |
| `SettingsPage`, `SettingsView`, `SettingsUbuntu`, `UbuntuInfo`, `ReportPage`, `LicensePage`, `Legal` | 화면 | 설정 화면 (`screen.settings`) |
| `MonitorPresentation`, `OverlayView`, `PocketopCursor`, `CursorLayer`, `CursorSprite`, `MonitorShow` | 화면 | 모니터 화면 (`screen.monitor`) |
| `MoonlightPage` | 화면 | 문라이트 페이지 (`screen.moonlight`) |
| `PhoneTerminal`, `terminal.GhosttyView` | 화면 | 폰 터미널 화면 (`screen.terminal`) |
| `notice.PhoneModal`, `notice.MonitorModal`, `notice.SecretCard` | 화면 | 모달의 뷰 (`screen.notice`) |
| `setup.GuideViews`, `setup.PermissionRows` | 화면 | 설치 가이드의 뷰 (`screen.guide`) |
| `PocketopCommands`, `ScreenFeatures`, `DebugCommands`, `DebugWords` | 명령 | 명령 코어를 세우고 포트를 잇는 것, adb 디버그 입구 (`command`) |
| `Session`, `AndroidSessionPlatform`, `SessionNotice`, `KeepAwake`, `PocketopOff`, `PocketopQuit`, `AndroidPocketopQuit`, `QuitLater`, `QuitWait`, `TimeZoneWatch` | 기능 | 세션과 종료 (`session`) |
| `MonitorApps`, `MonitorApp`, `MonitorModes`, `DesktopApp`, `MoonlightApp`, `MonitorNotice` | 기능 | 모니터 앱 (`monitorapp`) |
| `InputCapture`, `KeyRoute`, `RouteTally`, `KeyGrab`, `AndroidKeyGrab`, `KeyboardLayoutWatch`, `DesktopText`, `MouseLagProbe` | 기능 | 입력 (`input`) |
| `AndroidBackupPort` | 기능 | 백업의 기기 쪽 (`backup`) |
| `WidgetSources`, `SideClock` | 기능 | 위젯 원천 (`widget`) |
| `TileIconFiles` | 기능 | 타일 아이콘 파일 (`settings`) |
| `DebugFiles` | 기능 | 진단 로그 복사 (`report`) |
| `LogRedact`, `report.Masked`, `report.LogPick` | 기반 | 로그 가리기 (`log`) |
