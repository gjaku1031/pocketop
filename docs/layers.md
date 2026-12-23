# 층과 패키지

앱 Java(`io.github.gjaku1031.pocketop` 아래)가 어느 층에 있고 어느 쪽으로 부르는지 적은 표다 ([ADR-0072](adr/0072-screen-command-feature-and-comments.md), [코딩 기준](../CODING_STANDARDS.md)의 "한 방향").
`tools/ci/layer-check.py` 가 이 파일의 표 넷(층·패키지·클래스·허용)을 그대로 읽는다: 표를 고치면 검사가 따라간다. 표의 꼴(`## 제목` 아래 첫 표, 이름은 `` ` `` 로 두름)은 바꾸지 않는다.

```
조립 ─▶ 화면 ─▶ 명령 ─▶ 기능 ─▶ 기반
 └──────┴───────┴───────┴──▶ (아래 층은 모두 부를 수 있다)
```

- 위가 아래를 부른다. 아래는 위를 모른다: 기능이 `PocketopApp` 으로 캐스트하거나 `PocketopService` 를 부르면 어긋남이다.
- 설정 페이지가 값을 **바꾸는** 길은 명령을 지난다. 다른 화면은 명령과 같은 기능 코드를 바로 부르고(쓰기를 모두 명령으로 지나게 하는 것은 하지 않았다, ADR-0072 결정 2), **읽기**는 기능에서 바로 한다. 그래서 화면 → 기능도 허용한다.
- 기능끼리는 부를 수 있으나 물리지 않는다: 두 패키지가 서로를 부르거나, 셋 이상이 돌아가며 부르면(a → b → c → a) 어긋남이다.
- 정말 남겨야 하는 어긋남은 [허용](#허용) 표에 까닭과 함께 적는다. 고치면 그 줄을 지운다 (검사가 맞는 부름이 없는 줄을 알린다).
- 검사는 CI 에서 막는다 (`--strict`): 방향 어긋남, 서로 물린 기능 패키지, 셋 이상의 고리, 맞는 부름이 없는 허용 줄이 하나라도 있으면 실패한다.

## 경계를 지키는 법

**왜 한 방향인가.** 아래 층은 위 층이 바뀌어도 그대로 있어야 한다. 기능(카메라, 기준 화면)은 폰 화면이 없을 때도, 게스트의 `pocketop` 명령으로도 돌아야 한다.
그런데 기능이 `PocketopApp`·`PocketopActivity` 를 부르면, 그 기능을 읽거나 시험하려면 앱 전체를 알아야 하고 화면을 고칠 때마다 기능이 흔들린다.
방향을 하나로 두면 어느 파일이든 "이것은 아래만 안다" 고 믿고 읽을 수 있다. 위의 일이 꼭 필요하면 **아래가 무엇이 필요한지 인터페이스로 말하고, 위가 그것을 구현해 꽂는다** (의존 뒤집기).
아래 꼴마다 고치는 법을 하나로 정했다. 새 코드도 이 꼴을 따른다.

**1. 로그 태그·작은 상수를 위에서 빌림** → 제 자리에 둔다. 태그는 글 그대로 (로그는 같다).
```java
// 전: input/InputCapture.java
private static final String TAG = PocketopActivity.TAG;
// 후
private static final String TAG = "Pocketop";   // 폰 화면과 같은 태그 (로그 고르기가 이 이름을 본다)
```

**2. 프로세스에 하나인 것을 `PocketopApp` 캐스트로 꺼냄** → 만드는 데 기능의 것만 쓰면 기능이 스스로 쥔다. 위의 것(서비스·여러 기능을 잇는 일)이 필요하면 기능 쪽에 `Host` 인터페이스를 두고 `PocketopApp` 이 구현한다.
```java
// 전: pacesetter/MonitorFeed.java
public static MonitorFeed of(Context c) { return ((PocketopApp) c.getApplicationContext()).monitor(); }
// 후: 기능이 쥔다 (PocketopApp 에서는 지운다)
public static MonitorFeed of(Context c) { return MonitorParts.monitor(c); }
```

**3. 기능이 조립의 일(서비스 띄우기)을 부름** → 기능 쪽 인터페이스, 앱이 구현.
```java
// 전: camera/CameraFeed.java
io.github.gjaku1031.pocketop.PocketopService.mediaOpening(app);
// 후: media/MediaHost.java 가 "카메라·마이크를 열기 전에 포그라운드를 다시 걸어 달라" 고 말하고, PocketopApp 이 구현한다
MediaHost.opening(app);
```

**4. 포트의 구현이 엉뚱한 층에 있음** → 구현을 그것이 만지는 것의 층으로 옮긴다. 명령이 화면에 닿아야 하면, 명령 쪽에 포트를 두고 **화면이 구현해 꽂는다** (`attach`).
```java
// 전: command/PocketopCommands.java 가 화면을 쥔다
private PocketopActivity activity;   … activity.toast(kind, text);
// 후: 명령 쪽 포트 command/CommandScreen. 화면 층의 screen/ScreenFeatures 가 구현해 앱이 넘기고, PocketopActivity 는 거기에 attach(this)
private final CommandScreen phoneScreen;   … phoneScreen.toast(kind, text);
```

**5. 화면 패키지에 있는 순수 모델을 아래가 씀** → 모델을 그것을 쓰는 가장 아래 패키지로 옮긴다. 뷰를 아래에서 만들어야 하면 위가 만드는 길(공장)을 넘긴다.
```java
// 전: session/Session.java → screen.phone.PhoneHeadline (뷰가 없는 머리줄 목록)
// 후: headline/PhoneHeadline (기능). 폰 화면은 그것을 읽어 그린다
```

**6. 기반이 기능을 앎** → 기반에서 그 부분을 지우거나(쓰는 곳이 없으면) 기능 패키지로 옮긴다.

**7. 기능끼리 서로 물림** → 한쪽만 남긴다. 둘이 같이 쓰는 작은 조각은 아래 쪽 패키지로 내리고, 거꾸로 알려야 하는 것은 콜백으로 받는다.
```java
// 전: guest → backup (백업이 도는지), backup → guest (런타임·tar)
// 후: guest 는 GuestWork.PROCESS 로 "도는 일" 만 본다. backup 이 그 일을 거기 건다
```
셋 이상이 도는 고리도 같다. 가장 밑이어야 할 쪽의 부름을 끊는다: `settings` 는 다른 기능을 부르지 않고, 저장한 글을 푸는 일은 그 기능이 한다 (`favourite.Favourites#of`).

**8. 설정 페이지가 값을 바꿈** → 명령을 지난다 (`command/ScreenCalls`, 설정 화면의 길). 다른 화면(소리 출력, 타일, 즐겨찾기 등)은 명령과 같은 기능 코드를 바로 부른다: 누르는 일에 명령의 허용 창이 생기면 동작이 바뀌어서다 (ADR-0072 결정 2 는 하지 않음). 검사는 둘을 가르지 못하므로 리뷰에서 본다.

## 층

| 층 | 무엇 | 부를 수 있는 층 |
|---|---|---|
| 조립 | 안드로이드가 이름으로 부르는 진입점 가운데 화면이 없는 것(Application·Service·Receiver·작업, 다시 띄우기 Activity)과, 프로세스에 하나인 것을 만들어 잇는 곳 | 조립, 화면, 명령, 기능, 기반 |
| 화면 | 폰 화면·설정 화면·모니터 화면·모달의 뷰와, 무엇을 보일지 정하는 순수 클래스 | 화면, 명령, 기능, 기반 |
| 명령 | 명령 코어(`command`), 그 입구(게스트 소켓·원격 통로·adb·설정 화면), 명령이 기능에 닿는 포트의 구현 | 명령, 기능, 기반 |
| 기능 | 한 가지 일을 하는 패키지. 판단은 순수 자바, 기기 일은 `Port` 뒤 | 기능, 기반 |
| 기반 | 어디서나 쓰는 작은 것: 화면 글 꺼내기, 실패 글, 기기 능력표, 로그 가리기 | 기반 |

## 패키지

패키지의 층은 그 아래 패키지에도 간다 (`screen` 이면 `screen.phone` 도). 맨 위 패키지(`(맨 위)`)만 물려주지 않는다.
패키지 안의 파일이 맡은 일은 클래스의 Javadoc 과, 있으면 그 폴더의 `package-info.java` 에 있다.

| 패키지 | 층 | 맡은 일 |
|---|---|---|
| `(맨 위)` | 조립 | 진입점과 조립. 층이 다른 클래스는 아래 클래스 표에 적는다 |
| `screen` | 화면 | 화면: `screen.phone`(폰 화면)·`screen.settings`·`screen.monitor`(모니터 창·커서)·`screen.moonlight`·`screen.terminal`·`screen.notice`(모달의 뷰)·`screen.guide`(설치 가이드의 뷰) |
| `ui` | 화면 | 그리기 부품: 타일 격자, 색·글꼴, 커서 그림, 배터리·사용량 뷰 |
| `command` | 명령 | 명령 코어와 입구, 명령의 포트 |
| `camera` | 기능 | 폰 카메라 → 게스트의 가짜 웹캠 |
| `childlimit` | 기능 | 자식 프로세스 32 개 한도 풀기 |
| `clip` | 기능 | 클립보드 허브 (폰 ↔ 데스크탑 ↔ 스트림 PC) |
| `connectrace` | 기능 | 셸 uid 상주: 모니터를 꽂는 순간 고주사율 |
| `door` | 기능 | 셸 uid 상주 셋(`connectrace`·`shellinput`·`shellworker`)이 함께 쓰는 문: 상대 확인·서명·키, 상주 하나만 돌게, 앞 판 상주 갈아 치우기 |
| `favourite` | 기능 | 즐겨찾기 타일의 값과 실행 |
| `guest` | 기능 | 게스트 우분투: 런타임·설치·tar·게스트 파일 |
| `gui` | 기능 | `:wayland` 컴포지터 서비스와 메인 쪽 연결, 데스크탑 수명, 소리 내기 |
| `headline` | 기능 | 폰 머리줄에 보일 것 (잠깐 알림·카메라·마이크·알릴 것): 뷰가 없는 목록 |
| `input` | 기능 | 마우스·한글 조합·키보드 배열 |
| `media` | 기능 | 마이크, 쓰는 중 표시, 권한 |
| `memory` | 기능 | 모니터가 꽂히면 메모리 정리 |
| `moonlight` | 기능 | 게임 스트리밍 |
| `notice` | 기능 | Pocketop 알림의 줄과 규칙 |
| `notify` | 기능 | `pocketop notify` 의 폰 알림, 알림 목록 |
| `pacesetter` | 기능 | 모니터 판단, 기준 화면, 무선 디버깅 연결, 도는 주사율 |
| `phonefiles` | 기능 | 우분투에서 폰 파일 쓰기: 스위치, 안드로이드의 저장소 권한 |
| `panel` | 기능 | 셸 uid 쪽에서 폰 패널만 끄고 되살리기: 지킴이 프로세스, 전원을 바꾸는 짧은 프로세스, 상주 안의 자리 |
| `phonescreen` | 기능 | 모니터로 일하는 동안 폰 화면을 끄거나 어둡게: 메인 쪽 규칙 |
| `remote` | 기능 | 원격 통로 |
| `report` | 기능 | 문제 보고 (모으기·가리기), 죽은 자리 |
| `settings` | 기능 | 설정 항목 정의와 저장, 설정 파일, 타일 자리, 터미널 색 테마. 다른 기능을 부르지 않는다 |
| `setup` | 기능 | 설치 가이드의 단계 판단 |
| `shellinput` | 기능 | 셸 uid 입력 상주와 메인 쪽 받기 |
| `shellworker` | 기능 | 셸 uid 일꾼 상주와 메인 쪽 맡기기 |
| `phoneoutput` | 기능 | 폰 화면을 데스크탑의 둘째 출력으로 쓰는 규칙: 언제 켜고 끄나, 크기, 두 출력에 걸친 마우스 자리. 폰 화면을 덮는 일은 `screen.phone.PhoneOutput` |
| `terminal` | 기능 | 폰 터미널의 엔진과 셸 |
| `update` | 기능 | 앱 업데이트 |
| `usage` | 기능 | 폰 사용량, 배터리 |
| `vt` | 기능 | libghostty-vt JNI (이름 고정) |
| `web` | 기능 | 게스트가 연 주소 → 브라우저 |
| `widget` | 기능 | 폰 화면 위젯의 구성과 값 |
| `wine` | 기능 | Wine 이 창을 여는 동안의 폰 알림 |
| `session` | 기능 | 세션, 종료, 꺼둠 |
| `monitorapp` | 기능 | 모니터 앱: 데스크탑과 문라이트 가운데 앞에 둘 것 |
| `backup` | 기능 | Pocketop 백업과 가져오기, 설정 내보내기·가져오기와 그 규칙 |
| `capability` | 기반 | 기기 능력표, DeX 감시, API 판 |
| `failure` | 기반 | 예외 → 화면의 실패 글 |
| `text` | 기반 | 화면 글 꺼내기, 게스트 언어 |
| `log` | 기반 | 로그와 보고에서 이름·비밀 가리기 |
| `evdev` | 기반 | 리눅스 키 번호 → 안드로이드 키코드 표 |

## 클래스

패키지의 층과 다른 클래스다. 층이 다른 클래스를 새로 두면 여기 적거나, 맞는 패키지로 옮긴다.
진입점은 매니페스트가 이름으로 찾아 자리를 옮기지 않는다. 화면이 없는 진입점은 패키지와 상관없이 조립이고, 화면을 가진 Activity 는 화면의 뿌리라 화면 층이다.

| 클래스 | 층 | 까닭 |
|---|---|---|
| `PocketopActivity`, `GuideActivity` | 화면 | 폰 화면과 설치 가이드의 뿌리 Activity. 맨 위 패키지에 있는 것은 매니페스트 이름 때문이다 |
| `PocketopDebugWords` | 화면 | 디버그 낱말을 폰 화면(`PocketopActivity`)의 일에 잇는다 |
| `setup.SetupActivity`, `vt.VtTestActivity` | 화면 | 매니페스트의 진입점이면서 화면 (권한 단계, 터미널 시험 화면) |
| `capability.DexWatch` | 기능 | DeX 가 모니터를 가져가면 Pocketop 알림을 세우는 지킴이 (알림·모니터·일꾼 상주를 쓴다). 같은 패키지의 DeX 읽기(`SamsungDex`·`DexSigns`·`Readings.Found`)가 패키지 안에서만 보여서 패키지는 그대로 둔다: 옮기면 기반의 읽기 열한 곳을 공개해야 한다 |
| `R`, `BuildConfig` | 기반 | 빌드가 만드는 클래스 (리소스 번호, 빌드 값). 저장소에 파일이 없다 |

## 허용

검사가 세지 않는 부름이다. 고치는 쪽이 전보다 읽기 어려울 때만 둔다. 줄마다 까닭 한 마디.
이름이 대문자로 끝나면 클래스(맨 위 패키지는 클래스 이름만), 아니면 패키지와 그 아래다.

| 부르는 곳 | 받는 것 | 까닭 |
|---|---|---|
| `terminal.GhosttyBackend` | `screen.terminal.GhosttyView` | 터미널 엔진이 제 그림 뷰를 만들고 다시 그리게 한다(`TerminalBackend.createView`). 뷰와 엔진은 칸 크기·커서·글꼴을 함께 쓰는 한 짝이라, 인터페이스로 가르면 구현이 하나뿐인 메서드 여덟 개짜리 추상이 된다 |
| `backup.AndroidBackupPort` | `command.GuestPath` | 백업 복원이 명령으로 받은 게스트 경로를 명령과 같은 규칙으로 푼다. 빈 경로는 명령의 '인자 잘못'(`Call.BadArgs`, 끝 코드 2)이라, 규칙을 기능 쪽으로 내리면 그 끝 코드를 기능이 알아야 한다 |
| `PocketopActivity`, `GuideActivity`, `screen.AndroidPocketopQuit` | `PocketopService`, `WatchdogJob`, `RestartActivity` | 화면의 수명(열림·다시 보임·종료 타일)에서 앱의 서비스·감시 작업을 걸고 내리고, 반쯤 꺼진 프로세스를 다시 띄운다. 안드로이드에서 서비스는 그것을 쓰는 화면이 띄운다. 앱(`PocketopApp`)을 거치게 하면 한 줄짜리 메서드만 옮겨질 뿐 방향을 뒤집는 일이 없다 |
| `shellworker` | `pacesetter.PhoneCommand`, `pacesetter.Monitor`, `pacesetter.WirelessAutoOff` | 일꾼 상주는 기준 화면의 폰 셸 연결(`PhoneCommand`: 무선 디버깅 페어링·다시 확인까지 기준 화면의 것)로 띄우고, 모니터를 따라 깨우며, 띄운 직후 무선 디버깅 스스로 끄기에 알린다. 기준 화면은 그 상주에 셸 일을 맡긴다(반대 방향). 폰 셸 연결을 떼려면 페어링 기록과 `MonitorPacesetter` 를 함께 갈라야 해서 이 방향을 둔다 |
| `pacesetter.PairingReceiver` | `session.PocketopOff` | 알림의 페어링 코드 단추(매니페스트의 진입점)가 종료 타일로 꺼 둔 표시를 본다. 자동 시작·감시 작업이 보는 표시와 같은 것이다 |
