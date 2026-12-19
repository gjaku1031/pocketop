# 진단

폰에서 무엇이 일어나는지 보는 법이다. 증상과 원인은 [FINDINGS](FINDINGS.md), 구조는 [ARCHITECTURE](ARCHITECTURE.md) 에 있다.

## 도구

컴퓨터에서 adb 로 폰에 붙어 돈다. 쓰는 법은 파일마다 머리에 있다.

| 도구 | 하는 일 |
|---|---|
| `tools/dev/deploy.sh install [브랜치]` | CI 시험판(debug 종류)을 받아 덮어 깐다. 직접 빌드한 것은 `install --apk <파일>` |
| `tools/debug/gui.sh <키> "<값>"` | [디버그 명령](#앱-디버그-인텐트)을 보내고 답을 기다린다. 긴 일은 `--until` |
| `tools/debug/logs.sh` | logcat, 죽은 기록, 앱의 로그 파일을 폴더 하나로 받는다. 앱의 파일을 못 받았으면 나머지만 받고 3 으로 끝난다 |
| `tools/debug/shot.sh phone\|monitor` | 화면을 PNG 로 떠 온다 |
| `tools/debug/desktop-count.sh` | 데스크탑이 한 벌만 떠 있는지 센다 |
| `tools/debug/monitor-jank.sh [초]` | [데스크탑](#데스크탑)의 끊김 |
| `tools/debug/moon-frames.sh [초]` | [게임 스트리밍](#게임-스트리밍)의 끊김이 난 자리 |
| `tools/debug/sound-test.sh app\|mic` | 시험음을 틀고 녹음해 소리가 나는지, 언제 얼마나 끊겼는지 잰다. 영상 소리는 `app --any` |
| `tools/debug/key-count.sh latin\|hangul\|mixed\|stuck [몇 번]` | 가상 USB 키보드로 데스크탑에 사람이 치듯 넣고, 터미널이 받은 것을 기대 글과 견줘 빠짐·더 들어감·자리 바뀜을 센다 (F-54·F-55). 터미널 대신 Qt 입력란은 `--qt`, Chrome 의 입력란은 `--chrome` |

**어느 폰인지 먼저 정한다.** 정하지 않으면 하나만 붙어 있어도 멈춘다.

```bash
adb pair 192.0.2.10:<페어링 포트> <코드>        # 무선이면 처음 한 번
export POCKETOP_ADB_SERIAL=192.0.2.10         # 무선은 주소만 (포트는 찾는다), USB 는 adb devices 의 이름
tools/debug/gui.sh gui monitor
```

- 늘 같은 폰이면 저장소 밖 `~/.config/pocketop/adb-serial` 에 한 줄로 적어 둔다.
- 브랜치 빌드의 APK 는 GitHub 에 3일만 남는다. 없으면 `deploy.sh` 가 다른 받는 길을 알려 준다.
- 깔린 앱과 서명이 다르면 `deploy.sh` 는 폰을 그대로 두고 멈춘다. 갈아타려면 앱을 지워야 하고, 우분투와 설정도 지워지니 백업부터 한다.
- 폰 하나를 여럿이 쓰면 `tools/dev/phone-lock.sh` 로 잡는다. 남이 잡은 폰에는 명령이 가지 않는다.
- `logs.sh` 가 받은 것에는 다른 앱의 로그와 주소가 들어 있다. 이슈에는 필요한 줄만 가려서 붙인다.

## 로그

앱의 파일은 `adb shell run-as io.github.gjaku1031.pocketop cat files/<경로>` 로 읽는다 (debug 종류만).
안정판과 개발판은 release 종류라 `run-as` 가 안 된다. 개발자 옵션을 켜고 `tools/debug/logs.sh` 를 쓰거나, `gui "files"` 로 아래 로그를 `/sdcard/Android/data/io.github.gjaku1031.pocketop/files/debug/` 에 복사해 읽는다 ([ADR-0039](adr/0039-two-channels-release-builds.md)). 개발자 옵션을 끄면 그 복사본은 지워진다.

| 파일 (`files/` 아래) | 내용 |
|---|---|
| `gui/wayland.log` | 컴포지터. 10초마다 `stats`(프레임 수), `perf`(버퍼 반납 지연), `pace`(모니터 박자와 끊김) |
| `gui/app.log` | 데스크탑과 게스트 앱의 출력 (KWin, plasmashell, pocketop-ime) |
| `gui/browser.log` | 주소를 열 때의 출력 |
| `gui/chrome.log` | 0.5.4 전의 `gui/browser.log` 이름. 이미 깐 폰에 남아 있지만 더는 쓰이지 않는다 (#191) |
| `gui/cmd.log` | `guicmd` 의 결과 |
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
| `PocketopShellInput` | 입력을 셸에서 읽는 길: 앱 쪽과 입력 상주가 같은 태그를 쓴다 (상주는 셸 uid 라 `--pid` 로 거르면 안 보인다). 친 키는 남기지 않는다 |
| `PocketopMcp`, `PocketopGuestInstall`, `PocketopBackup`, `PocketopUpdate` | MCP, 우분투 설치, 백업, 업데이트 |
| `PocketopMic`, `PocketopCamera`, `PocketopAudio`, `PocketopClip`, `PocketopWeb` | 마이크, 카메라, 소리, 클립보드, 주소 열기 |

폰만 있을 때는 MCP 의 `log_read` 가 같은 것을 준다.

## 앱 디버그 인텐트

앱은 adb 로 명령을 받는다. 런처 화면은 다른 앱도 부를 수 있어서, 안정판과 개발판은 설정의 **개발자 옵션**이 켜져 있을 때만 받고 아니면 `실패: … 개발자 옵션을 켜야 받음` 한 줄을 남긴다. 폰에서 시험하는 debug 종류는 늘 받는다.

```bash
tools/debug/gui.sh gui 'app ubuntu'
# 도구 없이
adb shell "am start -n io.github.gjaku1031.pocketop/.PocketopActivity --es gui 'app ubuntu'"
adb logcat -d -s Pocketop | grep -F ' → ' | tail -1
```

- 도구 없이 보낼 때 명령에 빈칸이 있으면 위처럼 따옴표를 두 겹으로 쓴다. 한 겹이면 adb 가 벗겨 첫 낱말만 간다.
- 명령마다 답이 한 줄 남는다: `<키> <첫 낱말> → <답>`. 못 한 일은 `모르는 명령:`, `쓰는 법:`, `모르는 값:`, `실패:` 로 시작한다.
- 컴포지터로 가는 명령의 답은 "보냈다" 까지다. 실제로 한 일은 `PocketopGui` 에 남는다.
- 인텐트는 앱을 앞으로 가져온다. 설정의 페어링 창을 열어 둔 동안 보내면 그 창이 닫힌다.

| 키 | 무엇 | 낱말이 있는 곳 |
|---|---|---|
| `gui` | 모니터 앱 바꾸기, 누르기, 박자, 설치, 백업, 폰 화면 상태 | `DebugCommands.GUI_WORDS`, 해석은 `DebugWords` |
| `guicmd` | 게스트 명령을 `:wayland` 에서 실행 (GPU 와 Wayland 가 되는 환경) | |
| `moon` | 스트리밍 | `MoonlightStream.debug` |
| `pocketop` | MCP 와 같은 명령. 목록은 `pocketop "help"` | `mcp.Commands` |
| `race` | 연결 순간 경주: `status`, `on [Hz] [폴링us]`, `off` | `connectrace/RaceShell` |
| `web`, `font`, `mouse` | 주소 열기, 폰 터미널 글꼴, 커서 옮기기 | `PocketopDebugWords` |
| `ext` | 확장: `install <게스트 경로의 tar.gz> [함께 깔 권하는 의존의 id…]`, `plan <id>`, `remove <id> [with-dependents] [purge] [keep]`, `services`, `cancel`, `list`, `recover`, `again`(우분투가 바뀌었으면 다시 깔지 묻기), `theme [<id>/<테마>\|off] [keep]`(테마를 입히고 해제하기. 말이 없으면 지금 것과 있는 것). 끝나야 답한다 | `Extensions.debug`, `services` 는 `PocketopDebugWords` |

자주 쓰는 것:

| 명령 | 하는 일 |
|---|---|
| `gui "monitor"` | 모니터에 무엇이 떠 있는지 한 줄 |
| `gui "monitor help"` | 폰에 케이블 안내 창을 띄운다 (모니터가 없을 때만) |
| `gui "page home"` | 그 페이지로 가서 그린 타일을 칸 차례로. 홈의 빈칸은 `(빈칸)`, 알림 타일의 강조색과 배지는 `강조·배지 3`, 사람이 아이콘 이미지를 고른 타일은 `이미지` |
| `gui "page market"` | 마켓을 열고 답한다: 칸, 확장마다 `id\|상태\|할 수 있는 일\|까닭`, 하는 일, 묻고 있는 것, 지난 결과. 목록을 받는 중이면 앞서 받아 둔 것이니 조금 뒤 한 번 더 부른다 |
| `gui "guest status"` | 우분투가 어디까지 깔렸는지. `guest reinstall` 은 홈을 두고 다시 깐다. **`reinstall wipe` 는 홈까지 지운다**. `guest free 100` 은 남은 자리가 100 MB 인 척한다 (`guest free off` 나 앱이 다시 뜰 때까지) |
| `gui "guide"` | 설치 가이드가 어디까지 갔는지 (`step=UBUNTU pending=true …`). `guide open` 은 지금 띄우고, `guide reset` 은 다음에 앱을 열 때 처음부터 뜨게 한다 (우분투가 있으면 그래도 뜨지 않는다). 다른 디버그 명령을 보내면 떠 있던 가이드가 닫히니 그 뒤에 `guide open` 으로 다시 띄운다 |
| `gui "crash"` | 크래시 자동 보고: 동의, 기다리는 보고, 오늘 만든 보고, 보낸 보고의 수와 보낼 곳. `crash java` 와 `crash native` 는 **앱을 죽인다**. `crash look` 은 한 시간을 기다리지 않고 지금 본다. `crash server http://127.0.0.1:<포트>` 는 로컬 서버로 보내고 `off` 로 되돌린다 (debug 종류만, 컴퓨터의 서버는 `adb reverse tcp:<포트> tcp:<포트>`). 하는 일은 로그 태그 `PocketopReport`. 같은 크래시는 하루에 한 건이다 |
| `pocketop "settings reset"` | 게스트가 망가져 MCP 가 안 될 때 설정 되돌리기 |
| `moon "stats"`, `moon "monitor"` | 스트리밍 통계, 잰 모니터 주사율 |
| `gui "capture"` | 키보드·마우스 잡기 상태 |
| `gui "shellinput status"` | 입력을 셸에서 읽는 길([ADR-0037](adr/0037-input-read-in-shell.md), 기본 끔): 켰는지, 입력 상주에 붙었는지, 상주의 상태(쉼·쥠·지켜봄), 바란 종류, 키보드와 마우스가 지금 가는 곳. `shellinput on` 은 상주를 띄우고 붙고(무선 디버깅이 되어야 한다), `off` 는 내린다. 설정 › 키보드와 마우스의 '다른 앱을 열어도 모니터로' 와 같은 값이다 |
| `gui "shellinput stats"` | 그 길의 사건 수와 걸린 시간을 단계마다: 상주가 보냄, 연결이 받음, 키보드·마우스가 냄. 붙어 있으면 답은 조금 뒤 `PocketopShellInput` 의 `shellinput stats →` 줄에 나온다. `stats reset` 은 지금부터 다시 센다. 키의 수가 드러나니 비밀번호를 친 뒤의 답은 남에게 보이지 않는다 |
| `gui "notice"` | Pocketop 알림: 기다리는 요청 수, 떠 있는 폰 모달(`modal=`)과 모니터 모달(`monitor=`), 지난 알림. `notice open` 은 알림 타일을 누른 것과 같다. `notice skip on` 은 앱이 다시 뜰 때까지 생체 확인을 건너뛴다 (debug 종류만, 폰에 화면 잠금은 있어야 한다). `SECRET ENDING` 은 비밀값 요청이 저절로 끝나 치던 나머지를 버리는 중이다. 모달은 뜨고 0.7초 동안 누름을 받지 않으니 `input tap` 은 그 뒤에 보낸다 |
| `gui "keyboard"` | 데스크탑 키보드 배열 (#30): 지금 다시 읽고 답한다. `고른 값 auto, 바깥 키보드 1개 (de) → de` 꼴: 설정에서 고른 값, 바깥 키보드마다 안드로이드의 배열에서 알아낸 것(못 알아냈으면 `모름`), 데스크탑에 넘긴 XKB 배열. 로그 태그 `PocketopKeyboard`(정해진 것이 바뀔 때만 한 줄), 데스크탑에 넣은 것은 `PocketopGui` 의 `키보드 배열을 데스크탑에 넣음` 줄(안 되면 `넣지 못함` 과 도우미의 출력)과 게스트의 `~/.config/kxkbrc`·`~/.config/pocketop/keyboard-layout` |
| `gui "widget"` | 놓인 위젯과 값, 우분투가 켜졌는지. `widget first`·`before` 는 처음 설치의 배치와 위젯이 생기기 전의 배치, `widget on\|off <id>` 는 하나만 켜고 끈다. `widget side on\|off` 는 오른쪽 칸을 칸째로 켜고 끈다 (끈 동안 놓인 위젯에 그 칸의 것이 없어야 한다. 마켓에 있는 동안에도 없고 "비켜 줌" 으로 나온다). `widget try text 5 echo hi` 는 그 게스트 명령을 글 위젯으로 끼워 본다 (`try top chip …` 은 머리줄 끝에, `try off` 로 뺀다). 배치 화면에 보일 것은 `gui "page widgets"`. 실패한 까닭은 로그 태그 `PocketopWidget`, 확장의 선언을 못 읽은 까닭은 `PocketopExtension` |
| `gui "desktop-bar"` | 데스크탑 막대의 칩과 창, 마지막으로 쓴 때, 바탕 위 위젯이 도는지와 쉬는 까닭(놓이지 않음, 데스크탑이 뒤, 창이 덮음). `desktop-bar json` 은 게스트에 쓴 값 그대로 (바탕의 카드는 `desk`) |
| `gui "extension"` | 확장이 홈에 붙인 타일과 설정 줄 모두. 쉬는 타일은 그 까닭, 막 실패한 타일은 `실패`, 친 글은 글자 수만. `extension tile <확장>/<타일>` 은 그 타일을 누르고, `extension setting <확장>/<항목>` 은 그 줄을 누른다 (스위치는 뒤집고, 고르기와 글은 창을 띄운다). 뒤에 값을 주면 그 값으로 바꾼다: `extension setting example.notes/keep 10`. 모두 화면에서 누른 것과 같은 길이라 `apply` 도 돈다. 띄우고 끝난 것은 `PocketopExtRun` 태그에, 프로그램의 출력은 아래의 `log/` 에 `tile-<이름>.log`·`setting-<이름>.log` 로 남는다 |
| `gui "notice ask <종류>"` | 아무 일도 하지 않는 시험 요청을 줄에 세운다. 종류는 `act`(모니터에서 ⏎ 로 끝난다), `offer`(조용한 권유: `waiting` 만 늘고 폰에도 모니터에도 안 뜬다. `notice open` 뒤에 폰에 뜬다), `approve`·`secret`(모니터에는 "폰에서 …" 만), `show`(모니터에 안 뜬다). 끝은 `Pocketop` 의 `디버그 요청의 끝:` |

**확장 깔아 보기** ([ADR-0041](adr/0041-extension-model-one-consent-gate.md)). 예제는 `extensions/examples/` 의 `hello`, `notes`(타일의 세 동작과 설정), `ssh`(폰 모달과 공유 시트), `water`(타일과 위젯) 다. `ext` 키와 건너뛰기는 debug 종류에만 있다: 안정판과 개발판은 개발자 옵션을 켜도 받지 않는다 (거기서는 마켓의 '파일에서 깔기' 로 고른다. 점 없는 id 는 깔 수 없다).

```bash
tar -C extensions/examples -czf hello.tar.gz hello
adb push hello.tar.gz /sdcard/Download/
tools/debug/gui.sh gui 'notice skip on'        # 생체 확인 없이 허용하려면
tools/debug/gui.sh ext 'install /sdcard/Download/hello.tar.gz' --wait 600   # 확인창에서 답하고 다 깔릴 때까지 답이 없다
```

- 확인창에서 하는 일: 목록을 끝까지 내리면 '더 보기' 가 '허용' 이 된다. 5분 안에 답하지 않으면 거둔다.
- 앱 쪽의 차례는 `PocketopExtension` 태그에 남는다 (`확인을 기다림`, `엔진 install → 0 DONE`). 설치 스크립트의 출력은 게스트의 `~/.local/state/pocketop/ext/<id>/log/` 에 있다.
- 업데이트: `version` 을 올려 묶은 tar.gz 를 같은 명령으로 넣는다. 파일로 넣은 것은 확인 안 된 확장이라 올릴 때마다 묻는다.
- 의존이 있으면 그 묶음을 같은 폴더에 `<id>.tar.gz` 로 둔다.
- tar 의 맨 위에는 폴더가 하나 있어야 한다 (위의 명령이나 `tar -C <묶음> -czf x.tar.gz .`). GitHub 이 저장소를 묶어 주는 꼴과 같고, 푸는 코드도 하나다.
- 깐 것 보기: `ext 'list'`. 지우기: `ext 'plan example.hello'` 로 함께 지워질 것과 물을 것을 보고 `ext 'remove example.hello'`. `purge` 는 설정과 데이터까지, `keep` 은 바뀐 파일을 되돌리지 않고. 폰 터미널에서 엔진을 바로 부르지 않는다: 그 확장의 서비스가 뜬 채로 지워진다.
- 저절로 도는 프로그램: `ext 'services'` 가 하나에 한 칸씩 `service:<id>/<이름> RUNNING 1번째` 로 답한다 (`WAITING` 다시 띄우기를 기다림, `ENDED` 끝남, `BROKEN` 거듭 죽어 멈춤). 띄우고 끝난 때와 끝 코드는 `PocketopExtRun` 태그에, 프로그램의 출력은 위의 `log/` 에 `service-<이름>.log` 로 남는다.
- 명령은 `/opt/pocketop/bin/hello-example` 로 부른다.

**한계**
- `gui "click"`·`key`·`combo` 는 컴포지터로 바로 간다. 한글 조합과 키 갈래는 거치지 않는다.
- `adb shell input` 은 가상 장치라 외부 키보드 길(`InputCapture`, 키 잡기)을 타지 않는다. 그 길은 `adb shell uinput` 으로 만든 가상 키보드로 시험한다 (`tools/debug/key-count.sh` 가 그렇게 넣는다).
- 모니터 모달의 답(`PocketopNotice` 의 `모니터 모달의 답`)도 그 길로만 간다. 창이 바뀌거나 다른 키를 친 뒤 0.7초는 ⏎·Esc 를 받지 않는다. 닫힐 때 `모니터 모달 닫힘: 그동안 받은 키 N개` 가 남는다: 그만큼이 모니터 앱으로 가지 않았다.
- `guicmd` 에는 KDE 세션의 D-Bus 가 없다. 기본 `WAYLAND_DISPLAY` 도 컴포지터(`wayland-0`)다. 데스크탑 안에 창을 띄우려면 `wayland-1` 을 준다. 안 주면 창이 데스크탑 밖에 뜬다.
- `guicmd` 로 띄운 프로그램은 SIGTERM 이 막힌 채 뜬다 (`/proc/<pid>/status` 의 `SigBlk`). 끝낼 때는 `pkill -KILL` 로.

## 끊김과 지연 재기

**재기 전에 세 가지를 확인한다.** 하나라도 다르면 수를 믿지 않는다 ([F-02](FINDINGS.md#f-02)).

```bash
adb shell dumpsys SurfaceFlinger --scheduler | grep -i pacesetter      # 기준 화면이 모니터인가
adb shell dumpsys SurfaceFlinger --displays | grep -A16 connectionType=External | grep activeMode   # 진짜 주사율
adb shell dumpsys SurfaceFlinger --hwclayers                           # 모니터의 레이어가 모두 DEVICE 인가
```

- `dumpsys SurfaceFlinger --latency` 는 기준 화면의 시각이다. 기준이 폰이면 모니터의 끊김이 0 으로 나온다.
- `CLIENT` 레이어가 있으면 GPU 합성이다. 모니터 창이 빠지지 않았는지 본다 ([F-23](FINDINGS.md#f-23)). 모니터 모달이나 구석 알림이 떠 있는 동안은 모니터 창이 올라와 있는 것이 맞다: 닫힌 뒤에 잰다.
- 조건을 바꾼 뒤 20초는 버리고 30초 넘게 잰다. 재는 동안 마우스를 건드리지 않는다. 마우스가 조건이면 `gui "mouse circle <초>"` 로 일정하게 움직인다.

### 데스크탑

`tools/debug/monitor-jank.sh 30` 이 `wayland.log` 의 `pace` 줄을 모아 센다. `--mouse` 를 주면 커서를 움직이며 잰다. 줄을 직접 읽는 법:

| 줄 | 읽는 법 |
|---|---|
| `모니터 기준 끊김 N` | 새 장이 오지 않은 모니터 vsync 의 수. `근거 release fence: 믿을 수 있음` 일 때만 쓴다 |
| `모니터 표시 … ms` | 잰 모니터 주기. `못 맞춤` 이면 같은 줄의 `release fence 받음` 이 0 인지 본다 (멈춘 화면이거나 복사 경로) |
| `격자 없이 센 release fence` | 위 줄을 못 믿을 때도 맞는 수 |
| `게스트가 보낸 장`, `게스트에 알린 주기` | 주기가 모니터의 절반이면 게스트가 두 배로 그린다 ([F-26](FINDINGS.md#f-26)). 버려진 장은 `모니터 기준 끊김` 에 안 나온다 |

`gui "pace off|on|commit [오프셋us]"` 로 박자 방식을 바꿔 견준다. 기본은 `commit` 이고 값은 다시 띄워도 남으니 끝나면 되돌린다.
`gui "pace raw [초]"` 는 fence 하나하나를 `gui/pace-raw.tsv` 에 적는다. 열의 뜻은 `cpp/pocketoppace/pace_record.h` 에 있다.
같은 기록에 포인터 이동·게스트의 새 장·SurfaceFlinger 로 보낸 때도 들어간다. `tools/debug/content-lag.py <pace-raw.tsv>` 가 창 끌기·호버 같은 게스트 화면이 표시되기까지를 단계로 나눈다 (게스트 장 도착 → 보냄 → 집음 → 표시). 커서 화살표는 아래 `mouse lag` 로 따로 잰다.

#### 한 장 밀림 ([F-80](FINDINGS.md#f-80))

`집음→표시 한 박자 N장 · 두 박자 넘게 M장 (밀림) · 줄에 선 장 K` 줄이 데스크탑의 밀린 장과, 보낸 뒤 한 박자 넘게 못 집힌 장을 10초마다 센다. 기준 화면이 폰이면 이 수도 폰 화면의 것이다 ([F-24](FINDINGS.md#f-24)).

| 볼 것 | 재는 법 |
|---|---|
| 데스크탑 | `gui "pace raw 40 12"` → `tools/debug/stuffing.py <pace-raw.tsv>` |
| 커서 레이어 | `gui "mouse lag 40 12"` → `tools/debug/stuffing.py <mouse-lag.tsv>` (안드로이드 15 부터) |
| 문라이트 영상 | `tools/debug/moon-frames.sh` 의 `집힌 뒤 표시까지` 줄 |

따로 확인하려면 SF 통계(`dumpsys SurfaceFlinger --timestats`)의 `droiddeck_wayland_game` 레이어를 본다. `latch2present` 가 밀림, `post2present` 에서 그것을 뺀 것이 줄이다.

밀림은 아무것도 안 바꿔도 있다 없다 한다. 두 가지를 견줄 때는 번갈아 여러 번 재고, `stuffed_time_pct` 만이 아니라 `holes`(멈춤)와 `lost`(건너뛴 장)까지 본다.

### 게임 스트리밍

프레임은 `스트림 PC → 망 → 디코더 → SurfaceFlinger → 모니터` 로 간다. 어디서 끊겼는지부터 가른다.

지난 일은 날짜별 기록에서 `나빠짐:` 줄을 찾는다. 앱이 10초마다 망·PC·디코더·표시로 가르고, 그때의 와이파이 세기·속도·채널, VPN, 열 상태(0 보통, 3 부터 느려진다)와 프레임 기록 파일 이름을 함께 적는다. 와이파이 이름과 공유기 주소는 적지 않는다. 와이파이로 이어져 있는데 `와이파이 모름` 이면 `ACCESS_WIFI_STATE` 권한이 빠진 빌드다.
문턱과 그 근거는 `BadSpell` 에 있다. 화면이 멈춰 있으면 PC 가 드물게 보내므로 프레임이 80% 넘게 온 10초만 본다 (손실과 디코더는 늘 본다).
`stats` 줄의 `키프레임요청` 은 손실 뒤 화면을 새로 받으려 청한 수, `되살린묶음` 은 잃었다가 오류 정정으로 되살린 영상 패킷 수다. 되살린 묶음만 많으면 망이 나쁘지만 화면은 멀쩡했다. 화면이 뭉개졌으면 같은 10초에 손실과 키프레임 요청이 있다.
`프레임 흐름` 줄의 `탓:` 은 벌어지거나 몰린 간격을 프레임마다 가른 수다 ([F-105](FINDINGS.md#f-105)). `PC 늦음` 은 PC 가 그 장을 만드는 데 더 걸린 것, `디코더에 막힘` 은 디코더가 자리를 내주지 않아 다음 장을 늦게 받은 것이다. 둘 다 받은 간격만 보면 망이 늦은 것과 같다.
VPN 을 지났는지는 연결을 시작할 때의 `스트림 길:` 줄에도 있다.

지금 일어나는 것은 이렇게 잰다.

PC 에 계속 움직이는 화면을 띄우고 `tools/debug/moon-frames.sh 30` 을 돌린다 (60초까지).
SurfaceFlinger 의 `--timestats` 와 `moon "frames"` 의 기록(최근 68초의 프레임마다 시각, `moonlight/frames.csv`)을 같은 구간으로 맞춰 분석한다.

| 보이는 것 | 뜻 |
|---|---|
| PC 가 찍은 간격이 길다 | PC 가 건너뛰었다. 폰에서는 고칠 수 없다 |
| PC 간격은 고른데 받은 간격이 길거나 몰린다 | 망. 날짜별 기록에 `와이파이 쉼` 이 있으면 [F-36](FINDINGS.md#f-36), `VPN 을 지난다` 가 있으면 [F-52](FINDINGS.md#f-52) |
| 받은 것은 고른데 내보낸 간격이 길다 | 디코더나 페이서 |
| timestats 의 `droppedFrames` | 한 박자에 두 장이 들어갔다 ([F-22](FINDINGS.md#f-22)) |
| timestats 의 `present2present` 에 두 박자 칸 | 같은 장이 두 박자 보였다 |

- 영상은 fps 가 모니터와 달라 두 박자가 정상일 수 있다. PC 간격과 견준다 ([F-34](FINDINGS.md#f-34)).
- 앱은 실제로 표시된 시각을 모른다. 디코더의 표시 알림은 요청한 시각을 되돌려 줄 뿐이다.
- 화질은 `moon "set <키> [값]"` 으로 바꾸고, 값을 비우면 기본으로 돌아간다. 다음 연결부터 듣는다. 주사율은 PC 세션을 끝내야(`quit`) 바뀐다.

### 마우스

`gui "mouse lag [초] [기다림초]"` 는 이동마다 사건 → 받음 → 내보냄 → 모니터 표시의 시각을 `mouse-lag.tsv` 에 적는다.

- 사건→받음이 길면 메인 스레드가 바쁘다. 내보냄→표시가 길면 기준 화면과 레이어를 본다.
- `mouse circle` 은 입력 줄을 거치지 않아 사건→받음은 뜻이 없다.
- `adb shell uinput` 의 가상 마우스는 폰이 바쁘면 사건을 늦게 낸다. 그 둘레의 흔들림은 앱 탓이 아니다.
- 스트리밍 중의 커서는 PC 가 그린 영상이라 여기서 재지 못한다.

## 기준 화면

`PocketopPacesetter` 의 끝 줄이 `APPLIED` 면 걸렸다.

| 끝 줄 | 할 일 |
|---|---|
| `NOT_PAIRED` | 페어링이 풀렸다. 다시 페어링한다 ([F-47](FINDINGS.md#f-47)) |
| 포트를 못 찾음, `Connection refused` | 무선 디버깅이 꺼졌거나 포트가 바뀌었다. 껐다 켠다. 앱은 mDNS 로 듣고, 안 들리면 127.0.0.1 을 훑는다 (로그 `PocketopPacesetter` 의 `127.0.0.1 훑기`) |
| `sfdo` 없음 | 이 폰은 안 된다 (Android 17 계열에만 있다) |

손으로 풀기: `adb shell sfdo reset-forced-pacesetter`.

## 무선 디버깅 연결

앱은 이 폰에 하나만 붙고, 모니터가 꽂힌 동안 끊지 않는다 ([F-153](FINDINGS.md#f-153)).

| 볼 것 | 명령 | 뜻 |
|---|---|---|
| 붙고 끊은 때 | logcat `PocketopPacesetter` 의 `무선 디버깅에 붙음`·`무선 디버깅 연결을 닫음` | 모니터를 꽂은 뒤 한 번 붙고, 뺀 뒤 30초쯤에 닫는다 |
| 알림이 뜬 횟수 | `adb logcat -b events -d -v time -s notification_enqueue` 에서 `android,62,` 가 든 줄 | 62 가 "무선 디버깅 연결됨" 의 번호다 (AOSP 의 `NOTE_ADB_WIFI_ACTIVE`). 줄 끝의 `0` 은 새로 뜬 것이다 |
| 키가 풀리는 시간 | `adb shell settings get global adb_allowed_connection_time` | `0` 이면 안 풀린다. 앱이 넣으면 `adb 키가 풀리는 시간 … → 0` 이 남는다 |

개발 컴퓨터가 무선으로 붙어 있으면 그 키도 같은 모음에 든다. 모음이 비지 않으므로 앱이 붙었다 끊어도 알림이 뜨지 않는다: 알림을 셀 때는 USB 로 붙거나 떼어 두고 나중에 기록을 읽는다.

## 연결 순간 경주

모니터가 60Hz 로 붙으면 `race "status"` 와 `PocketopConnectRace` 를 본다 ([ADR-0030](adr/0030-connect-race-resident-shell-process.md)).

| 로그 | 뜻 |
|---|---|
| `상주 없음` | 무선 디버깅이나 페어링이 없어 못 띄웠다 |
| `이미 연결돼 있음` | 꽂은 뒤에 떴다. 뽑았다 다시 꽂는다 |
| `이김` | SurfaceFlinger 가 목표 주사율로 읽었다 |
| `짐` | 늦게 걸었다. `setActiveConfig 끝 +N ms` 와 `직전 폴링` 을 본다. `race "on 120 0"` 은 쉬지 않고 물어 더 빠르다 |
| `목표 없음` | 그 모니터에 같은 해상도의 그 주사율이 없다 |
| HAL 모드와 SF 모드가 다름 | 패널만 바뀌었다. 다시 꽂는다 |

- `DisplayManager` 와 앱의 `Display` 는 이겨도 60Hz 라고 한다 ([F-39](FINDINGS.md#f-39)).
- 화면이 검으면 `race "off"` 뒤 다시 꽂는다. 앱이 안 뜨면 `adb shell "pkill -f 'ConnectRaceMai[n] run'"`.

## 기본 데스크탑

새로 깐 데스크탑은 KDE 기본이어야 한다: 아래 패널 하나, Breeze Dark, 터미널은 Konsole, Welcome Center 없음. 브라우저는 없다: 확장 `starter` 가 Chrome 을 깔고 기본 브라우저로 둔다.

- 예전 손질(맥 배치·상단바)을 쓰던 홈도 0.5.5 부터는 KDE 기본으로 뜬다 (#187). 그 모양은 확장 `starter` 를 깔면 돌아온다. 손질 파일이 남아 있으면 내용이 바뀐 것이다: `retired-files.list` 는 낸 적이 있는 판만 지운다.
- 주소 열기: 폰 터미널에서 `pocketop-open https://example.com`. 안 열리면 `gui/browser.log` 와 게스트의 `/run/pocketop/pocketop-session-env` 가 있는지 본다. KDE 가 '앱 고르기' 창을 띄우면 그 파일에 `XDG_CONFIG_DIRS` 가 빠진 것이다.
- Chrome 이 뜨지 않으면 `~/.local/share/applications/google-chrome.desktop` 의 `Exec=` 줄마다 `--no-sandbox` 가 있는지 본다 (게스트는 root 로 돈다). 스타터를 다시 깔면 다시 쓴다.
- 폰 없이: `tools/rootfs/desktop-default-test.sh`.

## 데스크탑이 갑자기 꺼질 때: 자식 프로세스 한도

안드로이드 12 부터 시스템은 앱의 자식 프로세스를 기기 전체에서 32개까지만 두고, 넘으면 오래된 것부터 죽인다. 앱은 `PocketopChildLimit` 로그대로 모니터가 꽂힐 때 이 감시를 끈다.

| 볼 것 | 명령 | 뜻 |
|---|---|---|
| 풀렸나 | `adb shell settings get global settings_enable_monitor_phantom_procs` | `false` 면 죽이지 않는다. 안드로이드 12 는 `adb shell device_config get activity_manager max_phantom_processes` |
| 앱이 한 일 | logcat `PocketopChildLimit` | `풀었음`, `꺼져 있음`, 또는 `풀지 못함` 과 까닭(페어링 없음, 무선 디버깅 꺼짐). `계기` 는 `MONITOR`(모니터 꽂힘)·`PAIRED`·`APPLIED`(위 기준 화면 표) |
| 시스템이 죽였나 | logcat `ActivityManager` 의 `Trimming phantom processes` | 이 줄이 있으면 한도에 걸린 것이다 |
| 지금 세는 수 | `adb shell dumpsys activity processes` 의 `All Active App Child Processes` | 시스템이 자식으로 세는 프로세스 |

- 설정은 폰에 남는다. 한 번 풀리면 무선 디버깅이 꺼져 있어도 그대로다.
- 손으로 되돌리기: `adb shell settings put global settings_enable_monitor_phantom_procs true`.
- 안드로이드 14 부터는 개발자 옵션의 "하위 프로세스 제한 사용 중지" 가 같은 값이다.

## 기기 능력표와 DeX

태그 `PocketopCapability`. 앱이 뜰 때 판정 한 줄(`능력표: MONITOR_PACING=NO …`)과 까닭이 붙은 표를 적는다. 무선 디버깅에 처음 붙으면 `셸이 본 능력 …` 이 이어진다.

- 셸에 다시 묻게 하기(debug 종류만): `adb shell run-as io.github.gjaku1031.pocketop rm shared_prefs/pocketop-capability.xml` 뒤 앱을 다시 띄운다. "확인 안 된 기기" 줄도 다시 나온다.
- DeX: 화면이 바뀌고 4초 뒤 `DeX 켜짐, 앱이 쓰는 모니터 없음` 이면 Pocketop 알림이 뜬다. 앱이 뜰 때 `DeX 가 있는 폰: 새 DeX, 종류 …, 앱이 읽은 상태 …` 한 줄이 나온다 (DeX 가 없는 폰에는 없다). 새 DeX 의 상태가 `UNKNOWN` 이면 앱이 설정값을 읽지 못하는 폰이라 셸에 묻고, 무선 디버깅이 안 되면 `DeX 모름` 이고 알리지 않는다. 셸로는 `adb shell settings get system dex_on_external_display` (1 = DeX 가 모니터에서 돎).

## 직접 시스템 콜 받기 끄기

게스트의 훅은 프로그램이 libc 를 거치지 않고 부르는 경로 시스템 콜(Claude Code·Bun·rustix 의 Rust)을 메모리에서 고쳐 받는다 ([F-37](FINDINGS.md#f-37)). 이 때문에 게스트 프로그램이 뜨자마자 죽거나 멈추는 것 같으면 새 훅 없이 끌 수 있다.

- 모두 끄기: 우분투 터미널에서 `sudo mkdir -p /etc/pocketop && sudo touch /etc/pocketop/rawsys-off`. 새로 뜨는 프로그램부터 듣는다 (떠 있는 것은 다시 띄운다). 되돌리기는 `sudo rm /etc/pocketop/rawsys-off`.
- 한 번만 끄기: `DDNATV_RAW_PATHS=0 <프로그램>`.
- 끄면 사라지는 것: 직접 부른 경로 호출이 rootfs 로 바뀌지 않는다. Claude Code 가 `~/.claude.json`·MCP 설정·작업 폴더의 파일을 못 찾고, Bun 스크립트와 `cargo add` 도 게스트 경로를 못 연다. libc 를 거치는 프로그램(bash, git, 데스크탑)과 Go 프로그램은 그대로다. 예전의 Bun 전용 덫은 이제 없어 대신 받는 것도 없다.
- 끄기 전에 볼 것: 게스트의 `/var/log/pocketop-rawsys.log` (Bun 실행 파일의 새 판을 훅이 다 받지 못할 때 남는 줄), `DDNATV_RAW_LOG=/tmp/raw.log <프로그램>` 의 `patch … ok=0` (메모리를 고치지 못함). 이 줄들을 문제 보고에 붙인다.

## 그 밖의 확인

- 실시간 스케줄링 한도: `run-as … cat /proc/<pid>/limits | grep realtime` (debug 종류만) ([F-04](FINDINGS.md#f-04)).
- KWin 이 쓰는 GPU 드라이버: `/proc/<kwin pid>/maps` 에 `dd-turnip` 이 있는지.
- 게스트에서 MCP 가 닿는지: `pocketop-mcp --check`.
- 서버의 에이전트가 MCP 에 닿지 않으면: 앱 로그의 태그 `PocketopMcpLink` (서버마다 `통로를 엶`·`통로가 끊김 (까닭)`). 까닭 낱말은 `away`(닿지 않음), `denied`(로그인·호스트 키), `no-python`(서버에 python3 없음), `forward`(서버에 남은 소켓). 개발자 옵션이 켜져 있는지, 우분투 `~/.ssh/config` 에 그 서버의 Host 가 있고 비밀번호 없이(`BatchMode`) 붙는지(`ssh -o BatchMode=yes <이름> true`) 본다. 서버에서는 `python3 -c 'import socket;s=socket.socket(socket.AF_UNIX);s.connect("'$HOME'/.pocketop/mcp.sock")'` 로 소켓이 살아 있는지.
- 브라우저가 주소를 안 열면: `gui/browser.log`, 게스트의 `/run/pocketop/pocketop-session-bus` 가 있는지.
- 죽은 기록: `tools/debug/logs.sh` 의 `crash.txt` 와 `tombstone.txt`. crash 버퍼가 비어 있고 tombstone 에만 남는 폰이 있다.
