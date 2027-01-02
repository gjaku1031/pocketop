# 진단

폰에서 무엇이 일어나는지 보는 법이다. 증상과 원인은 [FINDINGS](FINDINGS.md), 구조는 [ARCHITECTURE](ARCHITECTURE.md) 에 있다.

## 도구

컴퓨터에서 adb 로 폰에 붙어 돈다. 쓰는 법은 파일마다 머리에 있다.

| 도구 | 하는 일 |
|---|---|
| `tools/dev/deploy.sh install [브랜치]` | CI 시험판(debug 종류)을 받아 덮어 깐다. 직접 빌드한 것은 `install --apk <파일>` |
| `tools/debug/gui.sh "<명령>"` | `pocketop` 명령을 [adb 디버그 입구](#앱-디버그-인텐트)로 보내고 답을 기다린다. 긴 일은 `--until` |
| `tools/debug/logs.sh` | logcat, 죽은 기록, 앱의 로그 파일을 폴더 하나로 받는다. 앱의 파일을 못 받았으면 나머지만 받고 3 으로 끝난다 |
| `tools/debug/shot.sh phone\|monitor` | 화면을 PNG 로 떠 온다 |
| `tools/debug/desktop-count.sh` | 데스크탑이 한 벌만 떠 있는지 센다 |
| `tools/debug/monitor-jank.sh [초]` | [데스크탑](#데스크탑)의 끊김 |
| `tools/debug/moon-frames.sh [초]` | [게임 스트리밍](#게임-스트리밍)의 끊김이 난 자리 |
| `tools/debug/sound-test.sh app\|mic` | 시험음을 틀고 녹음해 소리가 나는지, 언제 얼마나 끊겼는지 잰다. 영상 소리는 `app --any` |
| `tools/debug/zink-desync.sh [Mesa 판]` | 폰 없이, 그 판의 zink 가 렌더 패스 정보를 밀려서 주는지 본다 (F-191). `ZINK_DEBUG=norp` 를 걷어도 되는지 정할 때 쓴다 |
| `tools/debug/hardlink-check.py` | 우분투 안에서 돌린다: `ssh <폰> python3 -B - < tools/debug/hardlink-check.py`. 서로의 하드 링크로 보이지만 내용이나 크기가 다른 묶음의 수를 센다 ([U-28](UPSTREAM.md)). 읽기만 하고, 파일의 이름과 내용은 찍지 않는다 |
| `tools/debug/key-count.sh latin\|hangul\|mixed\|stuck [몇 번]` | 가상 USB 키보드로 데스크탑에 사람이 치듯 넣고, 터미널이 받은 것을 기대 글과 견줘 빠짐·더 들어감·자리 바뀜을 센다 (F-54·F-55). 터미널 대신 Qt 입력란은 `--qt`, Chrome 의 입력란은 `--chrome` |

**어느 폰인지 먼저 정한다.** 정하지 않으면 하나만 붙어 있어도 멈춘다.

```bash
adb pair 192.0.2.10:<페어링 포트> <코드>        # 무선이면 처음 한 번
export POCKETOP_ADB_SERIAL=192.0.2.10         # 무선은 주소만 (포트는 찾는다), USB 는 adb devices 의 이름
tools/debug/gui.sh "debug monitor"
```

- 늘 같은 폰이면 저장소 밖 `~/.config/pocketop/adb-serial` 에 한 줄로 적어 둔다.
- 브랜치 빌드의 APK 는 GitHub 에 3일만 남는다. 없으면 `deploy.sh` 가 다른 받는 길을 알려 준다.
- 깔린 앱과 서명이 다르면 `deploy.sh` 는 폰을 그대로 두고 멈춘다. 갈아타려면 앱을 지워야 하고, 우분투와 설정도 지워지니 백업부터 한다.
- 폰 하나를 여럿이 쓰면 `tools/dev/phone-lock.sh` 로 잡는다. 남이 잡은 폰에는 명령이 가지 않는다.
- `logs.sh` 가 받은 것에는 다른 앱의 로그와 주소가 들어 있다. 이슈에는 필요한 줄만 가려서 붙인다.

## 로그

앱의 파일은 `adb shell run-as io.github.gjaku1031.pocketop cat files/<경로>` 로 읽는다 (debug 종류만).
안정판과 개발판은 release 종류라 `run-as` 가 안 된다. 개발자 옵션을 켜고 `tools/debug/logs.sh` 를 쓰거나, `pocketop "debug files"` 로 아래 로그를 `/sdcard/Android/data/io.github.gjaku1031.pocketop/files/debug/` 에 복사해 읽는다 ([ADR-0039](adr/0039-two-channels-release-builds.md)). 개발자 옵션을 끄면 그 복사본은 지워진다.

| 파일 (`files/` 아래) | 내용 |
|---|---|
| `gui/wayland.log` | 컴포지터. 10초마다 `stats`(프레임 수), `perf`(버퍼 반납 지연), `pace`(모니터 박자와 끊김) |
| `gui/app.log` | 데스크탑과 게스트 앱의 출력 (KWin, plasmashell, pocketop-ime) |
| `gui/browser.log` | 주소를 열 때의 출력 |
| `gui/cmd.log` | `debug guicmd` 의 결과 |
| `guest-install.log` | 우분투 설치 |
| `moonlight/log/<날짜>.log` | 스트리밍: 연결, 10초 통계, 나빠진 까닭. 14일치. PC 이름과 주소는 가려져 있다 (`StreamNames`) |
| `moonlight/log/bad/<시각>-<까닭>.csv` | 나빠진 때의 프레임마다 시각 (앞 68초). 최근 20개. 까닭은 `net`·`pc`·`decoder`·`display`·`dropped` |

logcat 태그는 대부분 `Pocketop` 으로 시작한다.

| 태그 | 무엇 |
|---|---|
| `Pocketop` | 디버그 명령의 답, 앱 전반 |
| `PocketopGui`, `DroidDeckWayland` | 데스크탑과 컴포지터 |
| `PocketopMonitor`, `PocketopPresentation`, `PocketopRefresh` | 모니터 연결, 모니터 화면, 도는 주사율 |
| `PocketopPacesetter`, `PocketopConnectRace` | 기준 화면, 연결 순간 경주 (경주는 셸 uid 라 `--pid` 로 거르면 안 보인다) |
| `PocketopMoonlight`, `com.limelight.LimeLog`, `moonlight-common-c` | 스트리밍: 우리 쪽, 상류 Java, 상류 네이티브 |
| `PocketopKeys`, `PocketopKeyGrab` | 키가 간 곳, 키 잡기 |
| `PocketopShellInput` | 입력을 셸에서 읽는 길: 앱 쪽과 입력 상주가 같은 태그를 쓴다 (상주는 셸 uid 라 `--pid` 로 거르면 안 보인다). 상주의 시작과 끝난 까닭은 `/data/local/tmp/pocketop-input.log` 에도 남는다 (지난 실행은 `.log.prev`, 셸만 읽는다). 친 키는 남기지 않는다 |
| `PocketopCommand`, `PocketopGuestInstall`, `PocketopBackup`, `PocketopUpdate` | 명령, 우분투 설치, 백업, 업데이트 |
| `PocketopMic`, `PocketopCamera`, `PocketopAudio`, `PocketopClip`, `PocketopWeb` | 마이크, 카메라, 소리, 클립보드, 주소 열기 |
| `PocketopWine`, `PocketopRemote`, `PocketopChildLimit`, `PocketopCapability` | Windows 프로그램을 여는 중, 원격 통로, 자식 프로세스 한도, 기기 능력표 |

폰만 있을 때는 우분투의 `pocketop log read <원천>` 이 같은 것을 준다 (개발자 옵션). 원천은 `app`·`terminal`·`desktop`·`moonlight`·`moonlight_file`·`update`·`pacesetter`·`command`·`ubuntu_install`·`desktop_apps`·`compositor`·`display` 이고, 태그나 위 파일을 고른다. `display` 만 파일이 아니다: 문제 보고의 "모니터 연결 기록" 묶음을 그때 모은다 (일꾼 상주가 셸 권한으로 읽은 시스템 화면 로그, 모드 표, 상주들의 이번·지난 실행, 뽑을 때의 강제 기준 화면). 묶음이 길면 `pocketop log read display 2000`.

## 명령줄로 보기

앱의 상태는 명령으로 묻는다. 우분투 터미널에서는 `pocketop <명령>`, 개발 컴퓨터에서는 같은 명령을 adb 입구로 보낸다 (아래 [앱 디버그 인텐트](#앱-디버그-인텐트)의 `pocketop` 키). 답은 영어다 (터미널 글, 결정 128). 등급과 인자는 [COMMANDS](COMMANDS.md).

| 명령 | 보는 것 |
|---|---|
| `status` | 한눈에: 버전, 모니터 앱, 우분투, 업데이트, 기준 화면, 게임 스트리밍, 기다리는 요청, 마지막 예약 일의 결과 |
| `monitor status`, `pacesetter status` | 모니터와 앞의 모니터 앱, 기준 화면 |
| `ubuntu status`, `wine status`, `job list` | 우분투·데스크탑·Windows 프로그램 준비, 지금 도는 우분투 일 |
| `capture status`, `camera status`, `mic status`, `audio status` | 잡기, 카메라·마이크를 누가 쓰는지, 소리 출력 |
| `notices list`, `remote status`, `update status` | 기다리는 요청과 지난 알림, 원격 통로, 업데이트 |
| `log read <원천> [줄 수] [거를 글]` | 위 로그 (개발자 옵션) |

- 끝 코드의 뜻은 [COMMANDS](COMMANDS.md#끝-코드). 5 면 앱의 소켓(`/run/pocketop/pocketop.sock`)에 닿지 못한 것이다.
- 개발자 옵션이 필요한 명령은 설정 › 업데이트와 정보 › 개발자 옵션을 켜야 돈다. 위험한 명령은 그때마다 폰에 허용 창이 뜬다.

## 앱 디버그 인텐트

앱은 adb 로 `pocketop` 명령을 받는다 (명령의 입구 넷 가운데 `ADB`). 받는 곳은 `.PocketopDebug` 이고 shell 만 가진 권한(DUMP)을 걸어 폰의 다른 앱은 보내지 못한다. 키는 `pocketop` 하나이고 우분투의 명령줄과 같은 명령 코어로 가서 같은 등급을 지난다 ([COMMANDS](COMMANDS.md), PRD 결정 110). 설정의 **개발자 옵션**이 켜져 있을 때만 받고 아니면 `실패: … 개발자 옵션을 켜야 받음` 한 줄을 남긴다. debug 종류도 같다.

```bash
tools/debug/gui.sh 'desktop open'
tools/debug/gui.sh 'debug monitor'
# 도구 없이
adb shell "am start -n io.github.gjaku1031.pocketop/.PocketopDebug --es pocketop 'debug monitor'"
adb logcat -d -s Pocketop | grep -F ' → ' | tail -1
```

- 도구 없이 보낼 때 명령에 빈칸이 있으면 위처럼 따옴표를 두 겹으로 쓴다. 한 겹이면 adb 가 벗겨 첫 낱말만 간다.
- 명령마다 답이 한 줄 남는다: `pocketop <첫 낱말> → <답>`. 못 한 일은 `실패:` 로 시작하고 줄 끝에 `(끝 N)` 이 붙는다.
- 컴포지터로 가는 명령의 답은 "보냈다" 까지다. 실제로 한 일은 `PocketopGui` 에 남는다.
- 인텐트는 앱을 앞으로 가져온다. 설정의 페어링 창을 열어 둔 동안 보내면 그 창이 닫힌다.
- 한 인텐트에 명령은 하나다. `;` 로 잇지 않는다.

**진단 낱말** `pocketop "debug <낱말> [글]"`: 명령으로 둘 일이 아닌 개발용 진단이다. 등급은 개발자 옵션이고 **adb 에서만** 된다 (우분투의 명령줄과 서버에서는 거절하고 도움말에도 보이지 않는다). 답은 한국어 로그 줄이다.

| 낱말 | 무엇 | 해석이 있는 곳 |
|---|---|---|
| `guicmd <셸 줄>` | 게스트 명령을 `:wayland` 에서 실행 (GPU 와 Wayland 가 되는 환경). 셸 줄 안의 따옴표는 adb 줄에서 벗겨지니 따옴표가 필요하면 스크립트 파일로 | `DebugWords.guicmd` |
| `moon <명령>` | 스트리밍 진단 (`stats`·`monitor`·`frames`·`set`) | `MoonlightStream.debug` |
| `font thicken <px>` | 폰 터미널 글자 굵기 | `PocketopActivity.fontDebug` |
| `race status\|on [Hz] [폴링us]\|off` | 연결 순간 경주 | `connectrace/RaceShell` |
| `pocketopquit` | 종료 타일의 시험용 길. 무선 디버깅은 끄지 않는다 (`quit` 은 끈다) | `DebugWords.pocketopQuit` |
| `wireless [초]` | 무선 디버깅 타일을 누른 것. 초를 주면 그만큼 뒤에 다시 켠다 (꺼진 것은 켜지 않는다) | `DebugWords.wireless` |
| `pace`, `mouse` | 컴포지터 박자, 마우스 재기 ([끊김과 지연 재기](#끊김과-지연-재기)) | `GuiClient.pace`, `DebugWords.mouse` |
| `guest`, `guide`, `crash` | 우분투 바탕, 설치 가이드, 꺼진 기록 (아래 표) | `PocketopDebugWords` |
| `usage`, `headline`, `toast`, `page`, `monitor`, `notice`, `widget` | 폰 화면의 상태와 가짜 머리줄·창 (아래 표) | `PhoneScreen.attachDebug` |
| `mic`, `camera`, `clip`, `keyboard`, `files`, `shellinput` | 마이크·카메라 고르기, 클립보드, 키보드 배열, 로그 복사, 셸에서 읽는 입력 | `PocketopDebugWords` |

0.6.0 에서 없앤 옛 키(`debug app …`, `gui "<낱말>"` 등)를 보내면 돌리지 않고 옮긴 곳을 답한다.

자주 쓰는 것:

| 명령 | 하는 일 |
|---|---|
| `debug monitor` | 모니터에 무엇이 떠 있는지 한 줄 |
| `debug monitor help` | 폰에 케이블 안내 창을 띄운다 (모니터가 없을 때만) |
| `debug page home` | 그 페이지로 가서 그린 타일을 칸 차례로. 홈의 빈칸은 `(빈칸)`, 알림 타일의 강조색과 배지는 `강조·배지 3`, 사람이 아이콘 이미지를 고른 타일은 `이미지` |
| `debug guest base` | 우분투 바탕(rootfs)의 상태. `guest free 100` 은 남은 자리가 100 MB 인 척한다 (`guest free off` 나 앱이 다시 뜰 때까지). 다시 설치·지우기는 `ubuntu replace` (폰 허용) |
| `debug guide` | 설치 가이드가 어디까지 갔는지 (`step=UBUNTU pending=true …`). `guide open` 은 지금 띄우고, `guide reset` 은 다음에 앱을 열 때 처음부터 뜨게 한다 (우분투가 있으면 그래도 뜨지 않는다). 다른 디버그 명령을 보내면 떠 있던 가이드가 닫히니 그 뒤에 `guide open` 으로 다시 띄운다 |
| `debug crash` | 폰에 남은 꺼진 기록의 수 (`files/crash/raw`, 가장 새것 다섯). `crash java` 와 `crash native` 는 **앱을 죽인다**. 남은 기록은 문제 보고의 '앱이 꺼진 기록' 묶음에서 본다. |
| `pocketop "settings reset-all"` | 게스트가 망가져 명령줄이 안 될 때 설정 되돌리기 (폰에서 허용). 하나만은 `settings reset <키>` |
| `debug moon stats`, `debug moon monitor` | 스트리밍 통계, 잰 모니터 주사율 |
| `debug moon throttle off` | 안드로이드 17 부터: 영상 Surface 의 프레임 넣는 쪽 늦추기를 끈다 (본가 문라이트는 늘 끈다). 빨라지는지 재 보려는 스위치라 저장하지 않는다. 스트림 중에 바로 듣고, `throttle on` 이 기본. 켬과 끔을 같은 장면으로 [F-22](FINDINGS.md#f-22) 처럼 잰다 |
| `capture status` | 키보드·마우스 잡기 상태 |
| `debug shellinput status` | 입력을 셸에서 읽는 길([ADR-0037](adr/0037-input-read-in-shell.md), 기본 끔): 켰는지, 입력 상주에 붙었는지, 상주의 상태(쉼·쥠·지켜봄), 바란 종류, 키보드와 마우스가 지금 가는 곳. `shellinput on` 은 상주를 띄우고 붙고(무선 디버깅이 되어야 한다), `off` 는 내린다. 설정 › 키보드와 마우스의 '다른 앱을 열어도 모니터로' 와 같은 값이다 |
| `debug shellinput stats` | 그 길의 사건 수와 걸린 시간을 단계마다: 상주가 보냄, 연결이 받음, 키보드·마우스가 냄. 붙어 있으면 답은 조금 뒤 `PocketopShellInput` 의 `shellinput stats →` 줄에 나온다. `stats reset` 은 지금부터 다시 센다. 키의 수가 드러나니 비밀번호를 친 뒤의 답은 남에게 보이지 않는다 |
| `debug notice` | Pocketop 알림: 기다리는 요청 수, 떠 있는 폰 모달(`modal=`)과 모니터 모달(`monitor=`), 지난 알림. `notice open` 은 알림 타일을 누른 것과 같다. `notice skip on` 은 앱이 다시 뜰 때까지 생체 확인을 건너뛴다 (debug 종류만, 폰에 화면 잠금은 있어야 한다). `SECRET ENDING` 은 비밀값 요청이 저절로 끝나 치던 나머지를 버리는 중이다. 모달은 뜨고 0.7초 동안 누름을 받지 않으니 `input tap` 은 그 뒤에 보낸다 |
| `debug keyboard` | 데스크탑 키보드 배열 (#30): 지금 다시 읽고 답한다. `고른 값 auto, 바깥 키보드 1개 (de) → de` 꼴: 설정에서 고른 값, 바깥 키보드마다 안드로이드의 배열에서 알아낸 것(못 알아냈으면 `모름`), 데스크탑에 넘긴 XKB 배열. 로그 태그 `PocketopKeyboard`(정해진 것이 바뀔 때만 한 줄), 데스크탑에 넣은 것은 `PocketopGui` 의 `키보드 배열을 데스크탑에 넣음` 줄(안 되면 `넣지 못함` 과 도우미의 출력)과 게스트의 `~/.config/kxkbrc`·`~/.config/pocketop/keyboard-layout` |
| `debug widget` | 오른쪽 칸이 보이는지와 놓인 위젯마다 값. `widget side on\|off` 는 오른쪽 칸을 칸째로 열고 닫는다 (닫으면 머리줄에 시계와 배터리가 나온다) |
| `debug notice ask <종류>` | 아무 일도 하지 않는 시험 요청을 줄에 세운다. 종류는 `act`(모니터에서 ⏎ 로 끝난다), `offer`(조용한 권유: `waiting` 만 늘고 폰에도 모니터에도 안 뜬다. `notice open` 뒤에 폰에 뜬다), `approve`·`secret`(모니터에는 "폰에서 …" 만), `show`(모니터에 안 뜬다). 끝은 `Pocketop` 의 `디버그 요청의 끝:` |

**한계**
- `input key`·`input combo`·`input click` 은 바깥 키보드·마우스와 같은 앱의 입력 입구를 탄다 (한글 조합·키 갈래·단축키). 게임 스트리밍 PC 와 모니터의 창에는 넣지 않는다. `--real` 은 폰의 셸로 안드로이드에 넣는다 (폰에서 허용). Pocketop 이 앞이고 기다리는 폰 허용 요청이 없는지를 셸에 붙은 뒤 보내기 바로 전에 다시 보지만, 셸이 키를 넣는 그 순간(수십 ms)에 다른 창이 앞에 오면 그 창이 받는다 (알려진 한계). meta 는 안드로이드의 시스템 단축키가 될 수 있어 받지 않는다.
- `adb shell input` 은 가상 장치라 외부 키보드 길(`InputCapture`, 키 잡기)을 타지 않는다. 그 길은 `adb shell uinput` 으로 만든 가상 키보드로 시험한다 (`tools/debug/key-count.sh` 가 그렇게 넣는다).
- 모니터 모달의 답(`PocketopNotice` 의 `모니터 모달의 답`)도 그 길로만 간다. 창이 바뀌거나 다른 키를 친 뒤 0.7초는 ⏎·Esc 를 받지 않는다. 닫힐 때 `모니터 모달 닫힘: 그동안 받은 키 N개` 가 남는다: 그만큼이 모니터 앱으로 가지 않았다.
- `debug guicmd` 에는 KDE 세션의 D-Bus 가 없다. 기본 `WAYLAND_DISPLAY` 도 컴포지터(`wayland-0`)다. 데스크탑 안에 창을 띄우려면 `wayland-1` 을 준다. 안 주면 창이 데스크탑 밖에 뜬다.
- `debug guicmd` 로 띄운 프로그램은 SIGTERM 이 막힌 채 뜬다 (`/proc/<pid>/status` 의 `SigBlk`). 끝낼 때는 `pkill -KILL` 로.

## 끊김과 지연 재기

**재기 전에 세 가지를 확인한다.** 하나라도 다르면 수를 믿지 않는다 ([F-02](FINDINGS.md#f-02)).

```bash
adb shell dumpsys SurfaceFlinger --scheduler | grep -i pacesetter      # 기준 화면이 모니터인가
adb shell dumpsys SurfaceFlinger --displays | grep -A16 connectionType=External | grep activeMode   # 진짜 주사율
adb shell dumpsys SurfaceFlinger --hwclayers                           # 모니터의 레이어가 모두 DEVICE 인가
```

- `dumpsys SurfaceFlinger --latency` 는 기준 화면의 시각이다. 기준이 폰이면 모니터의 끊김이 0 으로 나온다.
- `CLIENT` 레이어가 있으면 GPU 합성이다. 모니터 창이 빠지지 않았는지 본다 ([F-23](FINDINGS.md#f-23)). 모니터 모달이나 구석 알림이 떠 있는 동안은 모니터 창이 올라와 있는 것이 맞다: 닫힌 뒤에 잰다.
- 조건을 바꾼 뒤 20초는 버리고 30초 넘게 잰다. 재는 동안 마우스를 건드리지 않는다. 마우스가 조건이면 `debug mouse circle <초>` 로 일정하게 움직인다.

### 데스크탑

`tools/debug/monitor-jank.sh 30` 이 `wayland.log` 의 `pace` 줄을 모아 센다. `--mouse` 를 주면 커서를 움직이며 잰다. 줄을 직접 읽는 법:

| 줄 | 읽는 법 |
|---|---|
| `모니터 기준 끊김 N` | 새 장이 오지 않은 모니터 vsync 의 수. `근거 release fence: 믿을 수 있음` 일 때만 쓴다 |
| `모니터 표시 … ms` | 잰 모니터 주기. `못 맞춤` 이면 같은 줄의 `release fence 받음` 이 0 인지 본다 (멈춘 화면이거나 복사 경로) |
| `격자 없이 센 release fence` | 위 줄을 못 믿을 때도 맞는 수 |
| `게스트가 보낸 장`, `게스트에 알린 주기` | 주기가 모니터의 절반이면 게스트가 두 배로 그린다 ([F-26](FINDINGS.md#f-26)). 버려진 장은 `모니터 기준 끊김` 에 안 나온다 |

`debug pace off|on|commit [오프셋us]` 로 박자 방식을 바꿔 견준다. 기본은 `commit` 이고 값은 다시 띄워도 남으니 끝나면 되돌린다.
`debug pace raw [초]` 는 fence 하나하나를 `gui/pace-raw.tsv` 에 적는다. 열의 뜻은 `cpp/pocketoppace/pace_record.h` 에 있다.
같은 기록에 포인터 이동·게스트의 새 장·SurfaceFlinger 로 보낸 때도 들어간다. `tools/debug/content-lag.py <pace-raw.tsv>` 가 창 끌기·호버 같은 게스트 화면이 표시되기까지를 단계로 나눈다 (게스트 장 도착 → 보냄 → 집음 → 표시). 커서 화살표는 아래 `mouse lag` 로 따로 잰다.

#### avf 판의 데스크탑

`debug pace` 와 `wayland.log` 는 지금 판의 것이다. avf 판은 `:gpu` 프로세스가 스스로 센 것을 서비스의 dump 로 준다. 물을 때마다 지난번에 물은 뒤의 것만 나온다(마지막 2048장까지).

```bash
adb shell dumpsys activity service io.github.gjaku1031.pocketop.avf/io.github.gjaku1031.pocketop.gui.GuiService
adb logcat -s PocketopGui PocketopVenus PocketopVm
```

| 나온 것 | 읽는 법 |
|---|---|
| `이음 1920x1080` | 게스트가 그리는 크기. `창` 과 다르면 늘려 보이는 것이다 |
| `그리는 동안 …fps (박자 …ms)` | 움직임이 있던 동안의 장 수와 모니터의 박자. 가만히 있던 때는 빼고 센다 |
| `놓친 박자` | 그리는 도중에 새 장이 없던 박자의 수 |
| `넘긴 뒤 집히기까지` | 게스트의 요청을 읽은 때부터 SurfaceFlinger 가 집은 때까지 |

렌더러만 죽여 보기: `adb shell run-as io.github.gjaku1031.pocketop.avf kill -9 $(adb shell pidof io.github.gjaku1031.pocketop.avf:gpu)`. 우분투는 살아 있고 몇 초 뒤 화면이 돌아와야 한다. 10분 안에 두 번 죽이면 그만두므로 모니터를 다시 꽂거나 데스크탑을 껐다 켠다.

#### 화면의 길 견주기

게스트의 그림을 모니터에 올리는 길은 둘이다 ([vm/venus](../vm/venus/README.md#화면)). 정식은 복사 길이고, 바로 그리는 길은 견줄 때만 켠다. 둘 다 `adb shell setprop` 으로만 바뀌고 폰을 다시 켜면 사라진다.

| 속성 | 값 | 듣는 때 |
|---|---|---|
| `debug.pocketop.screen` | `direct`, 비우면 복사 | 데스크탑을 껐다 켤 때 |
| `debug.pocketop.lead` | 게스트의 vblank 를 화면이 집는 때보다 앞에 두는 만큼(µs), 비우면 1000. 75Hz 까지의 바로 그리는 길만 2000 | 데스크탑을 껐다 켤 때 |
| `debug.pocketop.frames` | 장면의 이름(소문자, 숫자, `-`), 비우면 끔 | 1초 안에 |

`frames` 를 주면 낸 장마다의 때가 앱의 `files/frames/<이름>.csv` 에 쌓인다(CLOCK_MONOTONIC 의 ns, 모르면 0): 게스트가 그리라고 한 때, 낸 때, 다 그려진 때, 안드로이드가 집은 때, 화면에 나타난 때, 화면이 놓은 때, 복사에 든 GPU 시간, 기다린 시간. `input` 으로 시작하는 줄은 입력을 게스트에 보낸 때, `gpu` 로 시작하는 줄은 1초마다 그 사이 GPU 가 끝낸 그리기의 수와 기다린 시간·일한 시간의 합(µs)이다. 첫 줄에 길과 폰의 드라이버가 적힌다.

#### 한 장 밀림 ([F-80](FINDINGS.md#f-80))

`집음→표시 한 박자 N장 · 두 박자 넘게 M장 (밀림) · 줄에 선 장 K` 줄이 데스크탑의 밀린 장과, 보낸 뒤 한 박자 넘게 못 집힌 장을 10초마다 센다. 기준 화면이 폰이면 이 수도 폰 화면의 것이다 ([F-24](FINDINGS.md#f-24)).

| 볼 것 | 재는 법 |
|---|---|
| 데스크탑 | `debug pace raw 40 12` → `tools/debug/stuffing.py <pace-raw.tsv>` |
| 커서 레이어 | `debug mouse lag 40 12` → `tools/debug/stuffing.py <mouse-lag.tsv>` (안드로이드 15 부터) |
| 문라이트 영상 | `tools/debug/moon-frames.sh` 의 `집힌 뒤 표시까지` 줄 |

따로 확인하려면 SF 통계(`dumpsys SurfaceFlinger --timestats`)의 `droiddeck_wayland_game` 레이어를 본다. `latch2present` 가 밀림, `post2present` 에서 그것을 뺀 것이 줄이다.

밀림은 아무것도 안 바꿔도 있다 없다 한다. 두 가지를 견줄 때는 번갈아 여러 번 재고, `stuffed_time_pct` 만이 아니라 `holes`(멈춤)와 `lost`(건너뛴 장)까지 본다.

### 게임 스트리밍

프레임은 `스트림 PC → 망 → 디코더 → SurfaceFlinger → 모니터` 로 간다. 어디서 끊겼는지부터 가른다.

지난 일은 날짜별 기록에서 `나빠짐:` 줄을 찾는다. 앱이 10초마다 망·PC·디코더·표시로 가르고, 그때의 와이파이 세기·속도·채널, VPN, 열 상태(0 보통, 3 부터 느려진다)와 프레임 기록 파일 이름을 함께 적는다. 와이파이 이름과 공유기 주소는 적지 않는다. 와이파이로 이어져 있는데 `와이파이 모름` 이면 `ACCESS_WIFI_STATE` 권한이 빠진 빌드다.
문턱과 그 근거는 `BadSpell` 에 있다. 화면이 멈춰 있으면 PC 가 드물게 보내므로 프레임이 80% 넘게 온 10초만 본다 (손실과 디코더는 늘 본다).
`stats` 줄의 `키프레임요청` 은 손실 뒤 화면을 새로 받으려 청한 수, `되살린묶음` 은 잃었다가 오류 정정으로 되살린 영상 패킷 수다. 되살린 묶음만 많으면 망이 나쁘지만 화면은 멀쩡했다. 화면이 뭉개졌으면 같은 10초에 손실과 키프레임 요청이 있다.
같은 줄의 `소리` 는 연결을 시작할 때부터 센 수다. 묶음 하나는 5ms 다.
- `버림`: 40ms 넘게 밀려 버린 묶음. 한꺼번에 늘면 망이 멈췄다 몰려온 것이고, 하나씩 되풀이해 늘면 밀린 소리가 줄지 않는 것이다.
- `underrun`: 출력이 빈 수. `다듬음`: 밀린 소리를 줄이려고 티 안 나게 뺀 묶음. `여유`: 그때 남겨 두는 양으로, 출력이 비면 는다 (`AudioBacklog`).
- `되살림`: 잃었다가 오류 정정으로 되살린 소리 패킷. `잃은블록`: 되살리지 못해 비운 자리(20ms).

`프레임 흐름` 줄의 `탓:` 은 벌어지거나 몰린 간격을 프레임마다 가른 수다 ([F-105](FINDINGS.md#f-105)). `PC 늦음` 은 PC 가 그 장을 만드는 데 더 걸린 것, `디코더에 막힘` 은 디코더가 자리를 내주지 않아 다음 장을 늦게 받은 것이다. 둘 다 받은 간격만 보면 망이 늦은 것과 같다.
VPN 을 지났는지는 연결을 시작할 때의 `스트림 길:` 줄에도 있다.

지금 일어나는 것은 이렇게 잰다.

PC 에 계속 움직이는 화면을 띄우고 `tools/debug/moon-frames.sh 30` 을 돌린다 (60초까지).
SurfaceFlinger 의 `--timestats` 와 `debug moon frames` 의 기록(최근 68초의 프레임마다 시각, `moonlight/frames.csv`)을 같은 구간으로 맞춰 분석한다.

| 보이는 것 | 뜻 |
|---|---|
| PC 가 찍은 간격이 길다 | PC 가 건너뛰었다. 폰에서는 고칠 수 없다 |
| PC 간격은 고른데 받은 간격이 길거나 몰린다 | 망. 날짜별 기록에 `와이파이 쉼` 이 있으면 [F-36](FINDINGS.md#f-36), `VPN 을 지난다` 가 있으면 [F-52](FINDINGS.md#f-52) |
| 받은 것은 고른데 내보낸 간격이 길다 | 디코더나 페이서 |
| timestats 의 `droppedFrames` | 한 박자에 두 장이 들어갔다 ([F-22](FINDINGS.md#f-22)) |
| timestats 의 `present2present` 에 두 박자 칸 | 같은 장이 두 박자 보였다 |

- 영상은 fps 가 모니터와 달라 두 박자가 정상일 수 있다. PC 간격과 견준다 ([F-34](FINDINGS.md#f-34)).
- 앱은 실제로 표시된 시각을 모른다. 디코더의 표시 알림은 요청한 시각을 되돌려 줄 뿐이다.
- 화질은 `debug moon set <키> [값]` 으로 바꾸고, 값을 비우면 기본으로 돌아간다. 다음 연결부터 듣는다. 주사율은 PC 세션을 끝내야(`quit`) 바뀐다.

### 마우스

`debug mouse lag [초] [기다림초]` 는 이동마다 사건 → 받음 → 내보냄 → 모니터 표시의 시각을 `mouse-lag.tsv` 에 적는다.

- 사건→받음이 길면 메인 스레드가 바쁘다. 내보냄→표시가 길면 기준 화면과 레이어를 본다.
- `mouse circle` 은 입력 줄을 거치지 않아 사건→받음은 뜻이 없다.
- `adb shell uinput` 의 가상 마우스는 폰이 바쁘면 사건을 늦게 낸다. 그 둘레의 흔들림은 앱 탓이 아니다.
- 스트리밍 중의 커서는 PC 가 그린 영상이라 여기서 재지 못한다.

## 기준 화면

`PocketopPacesetter` 의 끝 줄이 `APPLIED` 면 걸렸다.

| 끝 줄 | 할 일 |
|---|---|
| `NOT_PAIRED` | 페어링이 풀렸다. 다시 페어링한다 ([F-47](FINDINGS.md#f-47)) |
| 포트를 못 찾음, `Connection refused` | 무선 디버깅이 꺼졌거나 포트가 바뀌었다. 껐다 켠다. 앱은 mDNS 를 1초 듣고, 안 들리면 127.0.0.1 을 훑고, 그래도 없으면 3초 더 듣는다 (로그 `PocketopPacesetter` 의 `127.0.0.1 훑기`) |
| `sfdo` 없음 | 이 폰은 안 된다 (Android 17 계열에만 있다) |

손으로 풀기: `adb shell sfdo reset-forced-pacesetter`.

## 무선 디버깅 연결

앱은 이 폰에 하나만 붙고, 모니터가 꽂힌 동안 끊지 않는다 ([F-153](FINDINGS.md#f-153)).

| 볼 것 | 명령 | 뜻 |
|---|---|---|
| 붙고 끊은 때 | logcat `PocketopPacesetter` 의 `무선 디버깅에 붙음`·`무선 디버깅 연결을 닫음` | 모니터를 꽂은 뒤 한 번 붙고, 뺀 뒤 30초쯤에 닫는다 |
| 알림이 뜬 횟수 | `adb logcat -b events -d -v time -s notification_enqueue` 에서 `android,62,` 가 든 줄 | 62 가 "무선 디버깅 연결됨" 의 번호다 (AOSP 의 `NOTE_ADB_WIFI_ACTIVE`). 줄 끝의 `0` 은 새로 뜬 것이다 |
| 키가 풀리는 시간 | `adb shell settings get global adb_allowed_connection_time` | `0` 이면 안 풀린다. 앱이 넣으면 `adb 키가 풀리는 시간 … → 0` 이 남는다 |
| 이 폰이 디버깅 설정을 앱에 가리나 | `pocketop status` 의 `Debugging settings as apps see them` (안드로이드 17 이상에만 나온다) | `readable` 은 읽힌다, `hidden` 은 켜져 있는데 앱에는 0 이다. `not known` 은 꺼져 있거나 상주가 없어 가를 수 없다: 그 디버깅을 켠 채 다시 본다 ([ADR-0076](adr/0076-debug-settings-may-be-hidden.md)) |
| 모르는 채 붙어 보기를 쉼 | logcat `PocketopPacesetter` 의 `무선 디버깅이 켜졌는지 모르고 얼마 전에 못 붙었다: 쉬는 중` | 헛되이 두드리지 않게 4초부터 두 배로 1시간까지 쉰다. 무선 디버깅을 껐다 켜거나 모니터를 다시 꽂으면 바로 붙어 본다 |
| Wi-Fi 가 늦게 붙음 | 같은 로그의 `Wi-Fi 가 붙었는데 … 답하지 않음 → 상주를 다시 띄움` | 상주가 다 살아 있으면 아무 줄도 없다 |
| 상주가 뜨자마자 죽음 | 상주마다의 로그에 `띄운 직후 신호 N 로 죽음`·`띄운 직후 끝남 (끝 코드 N)` | 같은 상주가 이미 떠 있어 물러난 것(0)은 남기지 않는다 |

개발 컴퓨터가 무선으로 붙어 있으면 그 키도 같은 모음에 든다. 모음이 비지 않으므로 앱이 붙었다 끊어도 알림이 뜨지 않는다: 알림을 셀 때는 USB 로 붙거나 떼어 두고 나중에 기록을 읽는다.

### 무선 디버깅 스스로 끄기

상주가 다 살아 있으면 앱이 무선 디버깅을 끈다 (PRD 결정 131, [ADR-0073](adr/0073-shell-worker-resident.md) 결정 9). **무선 adb 로 폰을 디버깅하려면 먼저 끈다**: `pocketop settings set wirelessAutoOff off` (개발자 옵션 등급). 다시 켜기는 `… on` 이다. 손으로 켠 무선 디버깅은 10분 동안 두고 그 뒤 끈다.

| 볼 것 | 명령 | 뜻 |
|---|---|---|
| 계기와 결과 | `pocketop log read app 300 스스로` | `무선 디버깅 스스로 끄기 (계기): 끔` 또는 `하지 않음 — 까닭`. 계기는 상주를 띄움·Pocketop 시작·모니터 꽂힘·설정을 켬·다시 띄우려고 켬·사람이 켠 뒤 10분 |
| 다시 띄우려고 켬 | 같은 로그의 `… 가 답하지 않음 → 다시 띄우려고 무선 디버깅을 켬` | 꺼진 동안 상주가 죽었거나 새 APK·새 목표 주사율이라 셸이 필요했다. 45초 뒤 다시 끈다. `N번 잇달아 켰음 → M초 뒤 다시 봄` 은 고리를 막으려 물러선 것이다. 켤 때 머리줄과 모니터 구석에 "셸 상주를 다시 띄우려고 무선 디버깅을 잠깐 켬" 이 뜬다 |
| 끄니 죽음 | `끈 뒤 일꾼 상주 답하지 않음 → 이 폰에 표시` | 듣는 상주가 없음을 3초 사이로 두 번 보았다. 이 폰에서는 더 끄지 않는다. 표시를 지우려면 `settings set wirelessAutoOff off` 뒤 `on` |
| 설정 줄 | 설정 › 연결과 권한 › 무선 디버깅 | 꺼 둔 동안 "준비됨 · 무선 디버깅은 꺼 둠" (스위치는 '쓰기' 라 켜진 채). 폰 설정에서 바꾼 무선·USB 디버깅은 줄이 보이는 동안 바로 비친다 |
| USB 디버깅 꺼짐 | `하지 않음 — USB 디버깅 꺼짐`, `pocketop status` 의 `Wireless debugging: On · kept on because USB debugging is off` | USB·무선 디버깅이 둘 다 꺼지면 안드로이드가 adbd 를 멈추고 셸 상주도 함께 죽는다 (AOSP `AdbService.stopAdbd`, S24U 12-21 에서 사람이 끄자 상주 셋이 새 pid 로 다시 뜸). 그래서 끄지 않고, 사람이 끈 뒤 상주가 죽어도 스스로 켜지 않는다 (`USB 디버깅 꺼짐 → 켜지 않음`). `USB 디버깅이 켜졌는지 모름` 은 안드로이드 17 이 값을 가리고 상주도 답하지 않은 것이다: 이때도 끄지 않는다. 줄은 그냥 "준비됨", 이유는 ⓘ 에만. USB 디버깅을 권하지 않는다 (은행 앱 등이 싫어한다) |

## 연결 순간 경주

모니터가 60Hz 로 붙으면 `debug race status` 와 `PocketopConnectRace` 를 본다 ([ADR-0030](adr/0030-connect-race-resident-shell-process.md)).
상주의 logcat 줄은 셸 uid 라 `pocketop log read app` 에 나오지 않는다. 그래서 앱이 꽂고 8초쯤 뒤 상주가 적은 마지막 결과를 옮겨 적는다: `pocketop log read app 300 경주` 의 `모니터 연결: 상주의 경주 기록 → …` (`RaceRecord`). `느린 폴링` 이 들어 있으면 이른 신호가 늦어 HAL 에 1초마다 묻다가 늦게 본 것이다. `읽지 못함` 은 앞 판 상주(앱이 읽게 두지 않음)이거나 상주가 없는 것이다.

목표(`monitorHz`)가 60 보다 높고 모니터가 그 주사율을 알리는데 박자로 확인된 도는 주사율이 그보다 낮으면, 그 꽂음에 한 번 머리줄과 모니터 구석에 "지금 60Hz · 케이블을 다시 꽂으면 120Hz" 가 경고로 뜬다 (`SlowPlug`). 앱을 끈 채 꽂았으면 폰 화면을 켤 때 뜬다. 로그: `pocketop log read app 300 "붙음"` 의 `60Hz 로 붙음 알림: 지금 …Hz, 목표 …Hz` (모니터가 목표를 알리지 않으면 `알리지 않음`). 물러난 모니터에서는 뜨지 않는다.

고른 주사율을 못 버티는 모니터에서는 상주가 물러난다 ([ADR-0075](adr/0075-back-off-unstable-refresh-rate.md)). 볼 곳: `pocketop monitor status` 의 `Refresh rate lowered`, `debug race status` 의 `물러남: …`, 상주 로그의 `못 버팀 1번`·`물러남: …`, 앱 로그의 `물러남 알림`. 풀기: `pocketop monitor retry` 뒤 다시 꽂는다.

| 로그 | 뜻 |
|---|---|
| `상주 없음` | 무선 디버깅이나 페어링이 없어 못 띄웠다 |
| `이미 연결돼 있음` | 꽂은 뒤에 떴다. 뽑았다 다시 꽂는다 |
| `이김` | SurfaceFlinger 가 목표 주사율로 읽었다 |
| `짐` | 늦게 걸었다. `setActiveConfig 끝 +N ms` 와 `직전 폴링` 을 본다. `debug race on 120 0` 은 쉬지 않고 물어 더 빠르다 |
| `목표 없음` | 그 모니터에 같은 해상도의 그 주사율이 없다 |
| HAL 모드와 SF 모드가 다름 | 패널만 바뀌었다. 다시 꽂는다 |

- `DisplayManager` 와 앱의 `Display` 는 이겨도 60Hz 라고 한다 ([F-39](FINDINGS.md#f-39)).
- 화면이 검으면 `debug race off` 뒤 다시 꽂는다. 앱이 안 뜨면 `adb shell "pkill -f 'ConnectRaceMai[n] run'"`.

## 기본 데스크탑

새로 깐 데스크탑은 KDE 기본이어야 한다: 아래 패널 하나, Breeze Dark, 터미널은 Konsole, Welcome Center 없음. 브라우저는 깔지 않는다: 브라우저와 꾸미기는 사람이 우분투에서 고른다 (ADR-0069).

- 예전 손질을 쓰던 홈도 KDE 기본으로 뜬다. 손질 파일이 남아 있으면 내용이 바뀐 것이다: `retired-files.list` 는 낸 적이 있는 판만 지운다.
- 주소 열기: 폰 터미널에서 `pocketop-open https://example.com`. 안 열리면 `gui/browser.log` 와 게스트의 `/run/pocketop/pocketop-session-env` 가 있는지 본다. KDE 가 '앱 고르기' 창을 띄우면 그 파일에 `XDG_CONFIG_DIRS` 가 빠진 것이다.
- Chromium 계열 브라우저가 뜨지 않으면 실행 항목(예: `~/.local/share/applications/google-chrome.desktop`)의 `Exec=` 줄마다 `--no-sandbox` 가 있는지 본다 (게스트는 root 로 돈다). 앱은 브라우저를 다루지 않는다 (결정 112). `--no-sandbox` 경고 줄이 뜨면 `--test-type` 이 빠진 것이다 ([UBUNTU](UBUNTU.md)).
- 폰 없이: `tools/rootfs/desktop-default-test.sh`.

## 데스크탑이 갑자기 꺼질 때: 자식 프로세스 한도

안드로이드 12 부터 시스템은 앱의 자식 프로세스를 기기 전체에서 32개까지만 두고, 넘으면 오래된 것부터 죽인다. 앱은 `PocketopChildLimit` 태그로 적으며, 모니터가 꽂힐 때 이 감시를 끈다.

| 볼 것 | 명령 | 뜻 |
|---|---|---|
| 풀렸나 | `adb shell settings get global settings_enable_monitor_phantom_procs` | `false` 면 죽이지 않는다. 안드로이드 12 는 `adb shell device_config get activity_manager max_phantom_processes` |
| 앱이 한 일 | logcat `PocketopChildLimit` | 이미 풀려 있음, 받아 둔 `WRITE_SECURE_SETTINGS` 로 앱이 직접 풂, 셸(무선 디버깅)로 풂, 또는 풀지 못함과 까닭 (`ChildProcessLimit.Way`). `계기` 는 `MONITOR`(모니터 꽂힘)·`PAIRED`·`APPLIED`(위 기준 화면 표) |
| 시스템이 죽였나 | logcat `ActivityManager` 의 `Trimming phantom processes` | 이 줄이 있으면 한도에 걸린 것이다 |
| 지금 세는 수 | `adb shell dumpsys activity processes` 의 `All Active App Child Processes` | 시스템이 자식으로 세는 프로세스 |

- 설정은 폰에 남는다. 한 번 풀리면 무선 디버깅이 꺼져 있어도 그대로다. 권한을 받아 둔 폰은 무선 디버깅 없이도 앱이 직접 푼다 (결정 125).
- 손으로 되돌리기: `adb shell settings put global settings_enable_monitor_phantom_procs true`.
- 안드로이드 14 부터는 개발자 옵션의 "하위 프로세스 제한 사용 중지" 가 같은 값이다.

## 기기 능력표와 DeX

태그 `PocketopCapability`. 앱이 뜰 때 판정 한 줄(`능력표: MONITOR_PACING=NO …`)과 까닭이 붙은 표를 적는다. 무선 디버깅에 처음 붙으면 `셸이 본 능력 …` 이 이어진다.

- 셸에 다시 묻게 하기(debug 종류만): `adb shell run-as io.github.gjaku1031.pocketop rm shared_prefs/pocketop-capability.xml` 뒤 앱을 다시 띄운다. "확인 안 된 기기" 줄도 다시 나온다.
- DeX: 화면이 바뀌고 4초 뒤 `DeX 켜짐, 앱이 쓰는 모니터 없음` 이면 Pocketop 알림이 뜬다. 앱이 뜰 때 `DeX 가 있는 폰: 새 DeX, 종류 …, 앱이 읽은 상태 …` 한 줄이 나온다 (DeX 가 없는 폰에는 없다). 새 DeX 의 상태가 `UNKNOWN` 이면 앱이 설정값을 읽지 못하는 폰이라 셸에 묻고, 무선 디버깅이 안 되면 `DeX 모름` 이고 알리지 않는다. 셸로는 `adb shell settings get system dex_on_external_display` (1 = DeX 가 모니터에서 돎).

## Windows 프로그램 (Wine)

Wine 은 데스크탑의 일부다 ([ADR-0071](adr/0071-wine-one-prefix-and-wrapper.md), 까는 법은 [UBUNTU](UBUNTU.md#wine-으로-windows-프로그램-깔기)).

| 볼 것 | 어디 | 뜻 |
|---|---|---|
| 준비됐나 | `pocketop wine status`, 폰 알림 'Windows 프로그램 준비 중' | 데스크탑만 있고 Wine 이 덜 깔린 폰은 앱이 뜰 때 마저 깐다 (`guest/WineFinish`). 그동안 데스크탑 타일과 `desktop open` 은 기다린다. 실패하면 앱의 판마다 세 번까지, 그 뒤는 `pocketop wine finish` 로 |
| 준비의 기록 | `PocketopGuestInstall`, `files/guest-install.log` (`log read ubuntu_install`) | `pocketop-wine-install --finish` 의 출력 |
| 여는 중 | `PocketopWine`, 게스트의 `/run/pocketop/wine-opening/` | 창이 늦게 뜨는 동안 감싸개가 파일을 두고, 앱이 폰 알림으로 보인다 |
| 프로그램이 죽음 | 우분투 터미널에서 `WINEDEBUG=+seh,+loaddll wine <프로그램>` | `c000001d`(잘못된 명령)면 그리기를 의심한다 ([F-175](FINDINGS.md#f-175)). `mimalloc.dll` 의 `c0000005` 는 [F-176](FINDINGS.md#f-176) |

- 그리기는 GPU(zink)가 기본이다. 창이 그려지지 않으면 `POCKETOP_WINE_GPU=0 wine …` 로 CPU 를 견준다 (SVE 가 없는 폰은 softpipe 라 느리다).
- 감싸개가 주는 기본값(`WINEDLLOVERRIDES`, `MIMALLOC_DISABLE_REDIRECT=1` 등)은 사람이 같은 변수를 주면 그대로 둔다. 감싸개를 거치지 않으려면 `/usr/bin/wine` 을 바로 부른다.
- 폰 없이: `tools/rootfs/wine-script-test.sh` (감싸개·설치 스크립트).

## 원격 통로

`pocketop remote status` 가 열렸는지, 서버 이름, 언제까지를 답한다. 열리지 않으면 `PocketopRemote` 를 본다: 개발자 옵션 꺼짐, 폰 알림 권한이나 "원격 통로" 채널 꺼짐, 허용 뒤 `ssh -G` 의 닿을 곳이 바뀜이면 열지 않는다. 서버에서 끝 코드 8 은 서버 허용 목록 밖의 명령이다 ([REMOTE](REMOTE.md)).

## 직접 시스템 콜 받기 끄기

게스트의 훅은 프로그램이 libc 를 거치지 않고 부르는 경로 시스템 콜(Claude Code·Bun·rustix 의 Rust, 나중에 dlopen 한 Go 라이브러리)을 메모리에서 고쳐 받는다. 보호 영상을 푸는 Widevine 모듈(`libwidevinecdm`)은 고치지 않는다 ([F-37](FINDINGS.md#f-37)). 이 때문에 게스트 프로그램이 뜨자마자 죽거나 멈추는 것 같으면 새 훅 없이 끌 수 있다.

- 모두 끄기: 우분투 터미널에서 `sudo mkdir -p /etc/pocketop && sudo touch /etc/pocketop/rawsys-off`. 새로 뜨는 프로그램부터 듣는다 (떠 있는 것은 다시 띄운다). 되돌리기는 `sudo rm /etc/pocketop/rawsys-off`.
- 한 번만 끄기: `DDNATV_RAW_PATHS=0 <프로그램>`.
- 끄면 사라지는 것: 직접 부른 경로 호출이 rootfs 로 바뀌지 않는다. Claude Code 가 `~/.claude.json`·MCP 설정·작업 폴더의 파일을 못 찾고, Bun 스크립트와 `cargo add` 도 게스트 경로를 못 연다. dlopen 한 Go 라이브러리(Electron·Node 의 네이티브 모듈)도 게스트 경로를 못 연다. libc 를 거치는 프로그램(bash, git, 데스크탑)과 Go 실행 파일(gosys 가 따로 맡는다)은 그대로다.
- 끄기 전에 볼 것: 게스트의 `/var/log/pocketop-rawsys.log` (Bun 실행 파일의 새 판을 훅이 다 받지 못할 때 남는 줄), `DDNATV_RAW_LOG=/tmp/raw.log <프로그램>` 의 `patch … ok=0` (메모리를 고치지 못함). 이 줄들을 문제 보고에 붙인다.

## 그 밖의 확인

- 실시간 스케줄링 한도: `run-as … cat /proc/<pid>/limits | grep realtime` (debug 종류만) ([F-04](FINDINGS.md#f-04)).
- KWin 이 쓰는 GPU 드라이버: `/proc/<kwin pid>/maps` 에 `dd-turnip` 이 있는지.
- 브라우저가 주소를 안 열면: `gui/browser.log`, 게스트의 `/run/pocketop/pocketop-session-bus` 가 있는지.
- 죽은 기록: `tools/debug/logs.sh` 의 `crash.txt` 와 `tombstone.txt`. crash 버퍼가 비어 있고 tombstone 에만 남는 폰이 있다.
