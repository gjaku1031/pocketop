# 패키지 지도

0.6.0 구조 작업([ADR-0072](adr/0072-screen-command-feature-and-comments.md))에서 앱 Java 파일을 어느 패키지에 두었는지 적은 표다. 층과 방향은 [층과 패키지](layers.md), 검사는 `tools/ci/layer-check.py`.
묶음 열둘을 다 옮긴 뒤의 자리다 (#276~#279). 새 파일은 맡은 일의 패키지에 두고, 층이 다른 것을 맨 위에 두지 않는다.

- 이름은 `io.github.gjaku1031.pocketop` 아래의 것이다. `(맨 위)` 는 그 패키지 자신이다.
- **옮기지 않는 것**: 매니페스트의 진입점(`AndroidManifest.xml` 이 이름으로 찾는다), JNI 함수 이름에 묶인 클래스(네이티브 함수 이름이 `Java_<패키지>_<클래스>_<메서드>` 꼴이다), 상류에서 온 파일(`com.limelight`, `com.droiddeck`, [third-party](third-party.md) 의 옮겨 온 파일). 표의 '표시' 칸에 적었다.
- 옮기는 일은 이름만 바꾼다: package·import·접근 제한자 말고 바뀌는 줄이 없어야 한다. 동작 고침과 섞지 않는다 (ADR-0072 결정 7).

## 옮긴 묶음

1 기반 `log` (#276) · 2 기능 `backup` (#276) · 3 작은 자리 옮김 (#276) · 4 기능 `monitorapp` (#277) · 5 기능 `input` 으로 합치기 (#277) · 6 기능 `session` (#277) · 7 화면 `screen.monitor` (#278) · 8 화면 `screen.settings` (#278) · 9 화면 `screen.moonlight`·`screen.terminal` (#278) · 10 화면 `screen.notice`·`screen.guide` (#278) · 11 화면 `screen.phone` (#279) · 12 명령 `command` (다른 워커 뒤) (#279). 그 파일은 아래 표에서 새 자리에 있다.

## 남은 어긋남

옮기기만 끝냈을 때는 방향 어긋남 77 곳, 서로 물린 기능 패키지 8 쌍이었다 (클래스 표 없이 패키지 표만으로 셈한 값).
경계 고침(#285·#286·#288·#290·#293~)이 끝난 지금은 0 곳·0 쌍이고, 검사가 CI 에서 막는다.
정말 남겨야 하는 부름은 [층과 패키지](layers.md)의 허용 표에 까닭과 함께 있다.

## 파일마다

'갈 곳' 이 비었으면 옮기지 않은 것이다. '묶음' 은 위 '옮긴 묶음' 의 차례다.

### `(맨 위)`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AutoStartReceiver` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `GuideActivity` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `PocketopActivity` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `PocketopApp` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `PocketopDebugWords` |  |  | Activity 에 붙는 디버그 낱말: Activity 를 아는 조립 |  |
| `PocketopService` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `RemoteCloseReceiver` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `RestartActivity` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `Watchdog` |  |  | 감시 작업의 판단, 진입점 곁 |  |
| `WatchdogJob` |  |  | 진입점 (매니페스트·예약 작업) | 매니페스트 |
| `WineDesktopGate` |  |  | Windows 프로그램 준비 동안 데스크톱을 붙잡는 조립 |  |
| `package-info` |  |  |  |  |

### `backup`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidBackupPort` |  |  |  |  |
| `Backup` |  |  |  |  |
| `BackupCipher` |  |  |  |  |
| `BackupEntries` |  |  |  |  |
| `BackupPrefs` |  |  |  |  |
| `BackupRunner` |  |  |  |  |
| `GuestTar` |  |  |  |  |
| `ImportPrefs` |  |  |  |  |
| `LastBackup` |  |  |  |  |
| `Relocation` |  |  |  |  |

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
| `ClipAway` |  |  |  |  |
| `ClipboardHub` |  |  |  |  |
| `ClipRelay` |  |  |  |  |
| `ShellClip` |  |  |  |  |
| `ShellClipWatch` |  |  |  |  |
| `package-info` |  |  |  |  |

### `command`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `ApprovalLimit` |  |  |  |  |
| `BackupCommands` |  |  |  |  |
| `Call` |  |  |  |  |
| `Command` |  |  |  |  |
| `CommandCatalog` |  |  |  |  |
| `Commands` |  |  |  |  |
| `CommandScreen` |  |  | 명령이 닿는 폰 화면의 포트 (구현은 `screen.ScreenFeatures`) |  |
| `CommandSocket` |  |  |  |  |
| `CommandStatus` |  |  |  |  |
| `CommandToken` |  |  |  |  |
| `DebugCommands` |  |  |  |  |
| `DebugWords` |  |  |  |  |
| `DeveloperCommands` |  |  |  |  |
| `Entrance` |  |  |  |  |
| `Exchange` |  |  |  |  |
| `Exit` |  |  |  |  |
| `FileCommands` |  |  |  |  |
| `Gate` |  |  |  |  |
| `Grade` |  |  |  |  |
| `GuestCommands` |  |  |  |  |
| `GuestPath` |  |  | 게스트 경로 풀기 (빈 경로는 명령의 인자 잘못). 백업 복원도 같은 규칙으로 쓴다 |  |
| `Help` |  |  |  |  |
| `HomeCommands` |  |  |  |  |
| `Jobs` |  |  |  |  |
| `LogCommands` |  |  |  |  |
| `MediaCommands` |  |  |  |  |
| `MonitorCommands` |  |  |  |  |
| `MoonlightCommands` |  |  |  |  |
| `NotCommands` |  |  |  |  |
| `NoticePhone` |  |  | 경계 고침: 명령의 포트 `Phone` 의 구현이라 명령 층으로 |  |
| `NotifyCommands` |  |  |  |  |
| `PacesetterCommands` |  |  |  |  |
| `Phone` |  |  |  |  |
| `PhoneFilesCommands` |  |  |  |  |
| `PocketopCommands` |  |  |  |  |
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
| `Backoff` |  |  |  |  |
| `BackoffFiles` |  |  |  |  |
| `ClipDoor` |  |  |  |  |
| `ClipWatch` |  |  |  |  |
| `ConnectRace` |  |  |  |  |
| `ConnectRaceMain` |  |  |  | `class.getName()` 으로 상주를 띄우고 찾음 |
| `DoorKeyProvider` |  |  | 진입점 (매니페스트, 상주에 공개 키를 주는 provider) | 매니페스트 |
| `Hal` |  |  |  |  |
| `HalFailure` |  |  |  |  |
| `HalMode` |  |  |  |  |
| `HeldBack` |  |  |  |  |
| `ModePick` |  |  |  |  |
| `QtiDisplayConfig` |  |  |  |  |
| `RaceLoop` |  |  |  |  |
| `RaceRecord` |  |  |  |  |
| `RaceShell` |  |  |  |  |
| `RaceTrial` |  |  |  |  |
| `Rehearsal` |  |  |  |  |
| `SamsungPlugHint` |  |  |  |  |
| `ShellClipboard` |  |  |  |  |
| `package-info` |  |  |  |  |

### `door`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `DoorAuth` |  |  | 상주 셋이 함께 쓰는 문 |  |
| `DoorKey` |  |  | 상주 셋이 함께 쓰는 문 |  |
| `DoorKeys` |  |  | 상주 셋이 함께 쓰는 문 |  |
| `DumpableCheck` |  |  | 상주 셋이 함께 쓰는 문 |  |
| `LegacyResident` |  |  | 상주 셋이 함께 쓰는 문 |  |
| `ResidentLog` |  |  |  |  |
| `Residents` |  |  | 상주 셋이 함께 쓰는 문 |  |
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
| `DesktopPack` |  |  |  |  |
| `DpkgStatus` |  |  |  |  |
| `Fetch` |  |  |  |  |
| `GlibcPatch` |  |  |  |  |
| `GuestFiles` |  |  |  |  |
| `GuestHosts` |  |  |  |  |
| `GuestInstall` |  |  |  |  |
| `GuestManifest` |  |  |  |  |
| `GuestNameLookups` |  |  |  |  |
| `GuestNameProtocol` |  |  |  | 상류에서 옴 |
| `GuestNames` |  |  |  | 상류에서 옴 |
| `GuestNameServer` |  |  |  | 상류에서 옴 |
| `GuestAppImages` |  |  |  |  |
| `GuestScripts` |  |  |  |  |
| `GuestSize` |  |  |  |  |
| `GuestSocket` |  |  |  |  |
| `GuestState` |  |  |  |  |
| `GuestStop` |  |  |  |  |
| `GuestTimeZone` |  |  |  |  |
| `GuestWork` |  |  |  |  |
| `ImportSwap` |  |  |  |  |
| `JobRecord` |  |  |  |  |
| `LinuxRuntime` |  |  |  |  |
| `MarkedProcesses` |  |  |  |  |
| `OldMcpEntries` |  |  |  |  |
| `OneGzip` |  |  |  |  |
| `PhoneBind` |  |  |  |  |
| `RetiredFiles` |  |  |  |  |
| `TarExtract` |  |  |  |  |
| `TarReader` |  |  |  |  |
| `Trees` |  |  |  |  |
| `TurnipUpdate` |  |  |  |  |
| `WineFinish` |  |  |  |  |
| `WineFinishHold` |  |  |  |  |
| `WineFinishState` |  |  |  |  |
| `package-info` |  |  |  |  |

### `gui`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AudioOut` |  |  |  |  |
| `CompositorHold` |  |  |  |  |
| `CursorPicture` |  |  |  |  |
| `DesktopLeftovers` |  |  |  |  |
| `DesktopLife` |  |  |  |  |
| `DesktopOwner` |  |  |  |  |
| `DesktopRestarts` |  |  |  |  |
| `GuestCursor` |  |  |  |  |
| `GuestGain` |  |  |  |  |
| `GuiClient` |  |  |  |  |
| `GuiCommands` |  |  |  |  |
| `GuiLink` |  |  |  |  |
| `GuiService` |  |  | 진입점 (매니페스트, `:wayland`) | 매니페스트 |
| `OutputRefresh` |  |  |  |  |
| `PaceSetting` |  |  |  |  |
| `package-info` |  |  |  |  |

### `headline`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `PhoneHeadline` |  |  | 경계 고침: 세션·백업·명령이 쓰는 뷰 없는 목록이라 `screen.phone` 에서 옮김 |  |
| `package-info` |  |  |  |  |

### `input`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidKeyGrab` |  |  |  |  |
| `DesktopText` |  |  |  |  |
| `HangulComposer` |  |  |  |  |
| `HangulInput` |  |  |  |  |
| `HangulKeys` |  |  |  |  |
| `InputCapture` |  |  |  |  |
| `KeyboardGlyphs` |  |  |  | 상류에서 옴 |
| `KeyboardLayout` |  |  |  |  |
| `KeyboardLayoutMatch` |  |  |  |  |
| `KeyboardLayoutWatch` |  |  |  |  |
| `KeyGrab` |  |  |  |  |
| `KeyLocations` |  |  |  |  |
| `KeyRoute` |  |  |  |  |
| `KeyStroke` |  |  |  |  |
| `MouseCircle` |  |  |  |  |
| `MouseController` |  |  |  |  |
| `MouseLag` |  |  |  |  |
| `MouseLagProbe` |  |  |  |  |
| `RouteTally` |  |  |  |  |
| `package-info` |  |  |  |  |

### `log`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `DisplayPick` |  |  |  |  |
| `Logcat` |  |  |  |  |
| `LogPick` |  |  |  |  |
| `LogRedact` |  |  |  |  |
| `Masked` |  |  |  |  |

### `media`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `BlockReasons` |  |  |  |  |
| `GuestPulse` |  |  |  |  |
| `GuestVolume` |  |  |  |  |
| `MediaHost` |  |  |  |  |
| `MediaInUse` |  |  |  |  |
| `MediaPermission` |  |  |  |  |
| `Mic` |  |  |  |  |
| `MicChoice` |  |  |  |  |
| `MicDemand` |  |  |  |  |
| `MicIn` |  |  |  |  |
| `PulseWatch` |  |  |  |  |
| `VolumeSync` |  |  |  |  |
| `package-info` |  |  |  |  |

### `memory`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `MemoryKeeper` |  |  |  |  |
| `MemoryTrim` |  |  |  |  |
| `package-info` |  |  |  |  |

### `monitorapp`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `DesktopApp` |  |  |  |  |
| `MonitorApp` |  |  |  |  |
| `MonitorApps` |  |  |  |  |
| `MonitorModes` |  |  |  |  |
| `MonitorNotice` |  |  |  |  |
| `MoonlightApp` |  |  |  |  |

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
| `MonitorModalFlow` |  |  |  |  |
| `MonitorModalRule` |  |  |  |  |
| `Notices` |  |  |  |  |
| `Outcome` |  |  |  |  |
| `PastNotices` |  |  |  |  |
| `PocketopRequest` |  |  |  |  |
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
| `DebugFlag` |  |  |  |  |
| `DebugFlags` |  |  |  |  |
| `DiscoveryLog` |  |  |  |  |
| `EarlyExit` |  |  |  |  |
| `FlagReading` |  |  |  |  |
| `GuestAdb` |  |  |  |  |
| `KeyExpiry` |  |  |  |  |
| `Known` |  |  |  |  |
| `LocalAdbd` |  |  |  |  |
| `Monitor` |  |  |  |  |
| `MonitorFeed` |  |  |  |  |
| `MonitorPacesetter` |  |  |  |  |
| `MonitorParts` |  |  |  |  |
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
| `ShellTries` |  |  |  |  |
| `SlowPlug` |  |  |  |  |
| `UnplugRecord` |  |  |  |  |
| `WifiArrival` |  |  |  |  |
| `WirelessAutoOff` |  |  |  |  |
| `WirelessDebugging` |  |  |  |  |
| `WirelessReturn` |  |  |  |  |
| `package-info` |  |  |  |  |

### `phonefiles`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `PhoneFiles` |  |  |  |  |
| `PhoneFilesSwitch` |  |  |  |  |
| `PhoneStorage` |  |  |  |  |
| `package-info` |  |  |  |  |

### `panel`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `Buzz` |  |  |  |  |
| `PanelDesk` |  |  |  |  |
| `PanelDump` |  |  |  |  |
| `PanelGuard` |  |  |  |  |
| `PanelGuardMain` |  |  |  | `class.getName()` 으로 띄움 |
| `PanelHands` |  |  |  |  |
| `PanelPowerMain` |  |  |  | `class.getName()` 으로 띄움. 일부 상류에서 옴 |
| `PanelState` |  |  |  |  |
| `ResidentPanel` |  |  |  |  |
| `WakeDevices` |  |  |  |  |
| `WakeKeys` |  |  |  | 일부 상류에서 옴 |
| `package-info` |  |  |  |  |

### `phonescreen`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `PhoneDark` |  |  |  |  |
| `PhoneDarkFeed` |  |  |  |  |
| `Ringing` |  |  |  |  |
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
| `DebugFiles` |  |  |  |  |
| `DisplayRecord` |  |  |  |  |
| `GuestLogs` |  |  |  |  |
| `KnownNames` |  |  |  |  |
| `Redactor` |  |  |  |  |
| `Report` |  |  |  |  |
| `package-info` |  |  |  |  |

### `screen`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidPocketopQuit` |  |  | 종료 타일의 기기 쪽: 폰 화면을 닫고 서비스·감시 작업을 내린다 (화면에 매인 일) |  |
| `QuitWait` |  |  | 종료 타일의 기기 쪽(AndroidPocketopQuit)만 쓰는 기다림 상한 |  |
| `ScreenFeatures` |  |  | 명령의 포트를 폰 화면으로 구현한다 (CommandScreen). 명령은 화면을 모른다 |  |

### `screen.guide`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `GuideViews` |  |  |  |  |
| `PermissionRows` |  |  |  |  |

### `screen.monitor`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `CursorLayer` |  |  |  |  |
| `CursorSprite` |  |  |  |  |
| `MonitorPresentation` |  |  |  |  |
| `MonitorShow` |  |  |  |  |
| `OverlayView` |  |  |  |  |
| `PocketopCursor` |  |  |  |  |

### `screen.moonlight`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `MoonlightPage` |  |  |  |  |

### `screen.notice`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `MonitorModal` |  |  |  |  |
| `PhoneModal` |  |  |  |  |
| `SecretCard` |  |  |  |  |

### `screen.phone`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidPhoneScreenSources` |  |  |  |  |
| `AudioPage` |  |  |  |  |
| `CableHelp` |  |  |  |  |
| `FavouriteDesk` |  |  |  |  |
| `GuestPictures` |  |  |  |  |
| `MonitorStatusPopup` |  |  |  |  |
| `MonitorSummary` |  |  |  |  |
| `NoticeBoard` |  |  |  |  |
| `NoticePage` |  |  |  |  |
| `PhoneDarkWords` |  |  |  |  |
| `PhoneScreen` |  |  |  |  |
| `PhoneScreenGather` |  |  |  |  |
| `PhoneScreenPages` |  |  |  |  |
| `PhoneScreenState` |  |  |  |  |
| `PhoneScreenTiles` |  |  |  |  |
| `PhoneWidgets` |  |  |  |  |
| `RateWindow` |  |  |  |  |
| `TileIconImages` |  |  |  |  |
| `UsbPlug` |  |  |  |  |

### `screen.settings`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `ColorPicker` |  |  |  |  |
| `Legal` |  |  |  |  |
| `LicensePage` |  |  |  |  |
| `QuitLater` |  |  | 경계 고침: 미룬 일을 설정 화면과 같은 명령의 길로 돌리고 머리줄·우분투 정보를 고치는 화면의 일 |  |
| `ReportPage` |  |  |  |  |
| `SettingsPage` |  |  |  |  |
| `SettingsUbuntu` |  |  |  |  |
| `SettingsView` |  |  |  |  |
| `UbuntuInfo` |  |  |  |  |
| `WirelessRow` |  |  |  |  |

### `screen.terminal`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `GhosttyView` |  |  |  |  |
| `PhoneTerminal` |  |  |  |  |

### `session`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AndroidSessionPlatform` |  |  |  |  |
| `KeepAwake` |  |  |  |  |
| `PocketopOff` |  |  |  |  |
| `PocketopQuit` |  |  |  |  |
| `Session` |  |  |  |  |
| `SessionNotice` |  |  |  |  |
| `TimeZoneWatch` |  |  |  |  |

### `settings`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `AskToTurnOn` |  |  |  |  |
| `BackgroundColor` |  |  |  |  |
| `CommandLocked` |  |  |  |  |
| `DeviceValues` |  |  |  |  |
| `HomeSlots` |  |  |  |  |
| `PocketopSettings` |  |  |  |  |
| `RetiredAppFiles` |  |  |  |  |
| `ServerLocked` |  |  |  |  |
| `SettingEffects` |  |  |  |  |
| `SettingsFile` |  |  |  |  |
| `SettingsTransfer` |  |  |  |  |
| `TileIconFiles` |  |  |  |  |
| `TileIcons` |  |  |  |  |
| `package-info` |  |  |  |  |

### `setup`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `DesktopStep` |  |  |  |  |
| `Guide` |  |  |  |  |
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
| `DisplayLog` |  |  |  |  |
| `DoorTurns` |  |  |  |  |
| `ShellWorker` |  |  |  |  |
| `ShellWorkerMain` |  |  |  | `class.getName()` 으로 상주를 띄우고 찾음 |
| `WorkerDoor` |  |  |  |  |
| `WorkerJobs` |  |  |  |  |
| `WorkerLimits` |  |  |  |  |
| `WorkerLine` |  |  |  |  |
| `WorkerOutputs` |  |  |  |  |
| `WorkerRequest` |  |  |  |  |
| `WorkerShell` |  |  |  |  |
| `WorkerVerb` |  |  |  |  |
| `package-info` |  |  |  |  |

### `terminal`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `Backlog` |  |  |  |  |
| `GhosttyBackend` |  |  |  |  |
| `GlyphWidths` |  |  |  |  |
| `TerminalBackend` |  |  |  |  |
| `TerminalGrid` |  |  |  |  |
| `TermLook` |  |  |  |  |
| `TermRows` |  |  |  |  |
| `TermTheme` |  |  |  |  |
| `TermWheel` |  |  |  |  |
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
| `Columns` |  |  |  |  |
| `FontChoice` |  |  |  |  |
| `Fonts` |  |  |  |  |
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
| `Installed` |  |  |  |  |
| `InstallResult` |  |  |  |  |
| `InstallResultReceiver` |  |  | 진입점 (매니페스트) | 매니페스트 |
| `MainRunner` |  |  |  |  |
| `Release` |  |  |  |  |
| `ReleaseSource` |  |  |  |  |
| `RetiredUpdateToken` |  |  |  |  |
| `Runner` |  |  |  |  |
| `SystemInstaller` |  |  |  |  |
| `UpdateFailure` |  |  |  |  |
| `UpdateOffer` |  |  |  |  |
| `Updater` |  |  |  |  |
| `UpdateState` |  |  |  |  |
| `package-info` |  |  |  |  |

### `usage`

| 파일 | 갈 곳 | 묶음 | 까닭 | 표시 |
|---|---|---|---|---|
| `Battery` |  |  |  |  |
| `BatteryBadge` |  |  |  |  |
| `ShellUsage` |  |  |  |  |
| `UsageMath` |  |  |  |  |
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
| `SideClock` |  |  |  |  |
| `UsageRows` |  |  | 사용량 표본을 위젯의 막대·줄로 (위젯만 쓴다) |  |
| `Widget` |  |  |  |  |
| `WidgetEngine` |  |  |  |  |
| `WidgetRows` |  |  |  |  |
| `WidgetSources` |  |  |  |  |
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
