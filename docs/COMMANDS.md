# 명령 목록

> 이 파일은 손으로 고치지 않는다. 명령의 선언(`command/*`)을 고치고 `tools/dev/commands-doc.sh` 로 다시 만든다.
> CI 의 단위 시험 `CommandsDocTest` 가 선언에서 그린 글과 이 파일을 견준다.

폰 안 우분투의 터미널에서 `pocketop <명령> [인자…]` 로 부른다. 같은 목록을 `pocketop help` 가 영어로 보이고 (터미널 글은 언어 설정과 상관없이 영어다), `pocketop help <명령>` 이 인자를 설명한다.
인자는 차례대로 주거나 `--이름 값`·`이름=값` 으로 준다. 마지막 인자는 남은 낱말을 다 받는다. 개발 컴퓨터의 adb 디버그 인텐트도 같은 명령을 받는다: `adb shell am start -n io.github.gjaku1031.pocketop/.PocketopDebug --es pocketop "<명령>"` (답은 logcat 태그 `Pocketop`, [DEBUGGING](DEBUGGING.md)).

다른 컴퓨터(서버)에서는 `pocketop remote open <Host>` 로 연 통로로 서버의 `~/.pocketop/pocketop` 이 같은 명령을 같은 등급으로 부른다 ([REMOTE](REMOTE.md)). 다만 서버에서는 허용 목록의 명령만 된다 (아래 표의 '서버' 칸이 '됨'). 나머지는 끝 코드 8 로 거절한다.

## 등급

| 등급 | 누가 언제 |
|---|---|
| 늘 | 게스트의 아무 프로그램. 개발자 옵션과 상관없다 |
| 개발자 옵션 | 폰의 설정 › 업데이트와 정보 › 개발자 옵션이 켜져 있을 때 |
| 개발자 옵션 + 폰에서 허용 | 개발자 옵션 + 그때마다 폰 모달의 '허용'(지문·화면 잠금). 5분 안에 답이 없으면 거절 |
| 명령 없음 (폰 화면에서만) | 어떤 명령으로도 하지 못한다. 폰 화면에서 사람이 한다 (아래 표) |

등급은 실수로 부르는 것을 막는 문턱이다. 우분투(게스트)는 앱과 같은 사용자(uid)로 돌아 앱의 파일을 직접 읽고 고칠 수 있다. 그래서 뜻을 품은 프로그램까지 막는 것은 폰에서 사람이 누르는 '허용'(지문·화면 잠금)과 폰 화면뿐이다. adb 디버그 인텐트는 shell 만 가진 권한(DUMP)을 단 입구 `.PocketopDebug` 로만 받아, 폰의 다른 앱은 보내지 못한다.

## 명령

| 명령 | 등급 | 서버 | 오래·예약 | 하는 일 |
|---|---|---|---|---|
| `help [topic]` | 늘 | 됨 |  | 명령 목록 |
| `status` | 늘 | 됨 |  | Pocketop 상태 |
| `notify <title> [text] [--group <group>] [--icon <icon>] [--tap <tap>]` | 늘 | 됨 |  | 폰 알림 보내기 |
| `settings list` | 늘 | 됨 |  | 설정 목록 |
| `settings get <key>` | 늘 | 됨 |  | 설정 보기 |
| `settings set <key> <value>` | 개발자 옵션 | 됨 |  | 설정 바꾸기 |
| `settings reset <key>` | 개발자 옵션 | 됨 |  | 설정 기본값으로 |
| `settings reset-all` | 개발자 옵션 + 폰에서 허용 |  |  | 모든 설정 기본값으로 |
| `log read <source> [lines] [grep]` | 개발자 옵션 |  |  | 로그 읽기 |
| `log export` | 개발자 옵션 |  |  | 로그 내보내기 |
| `settings export <path>` | 개발자 옵션 |  |  | 설정 내보내기 |
| `settings import <path>` | 개발자 옵션 |  | 예약 | 설정 가져오기 |
| `update status` | 늘 | 됨 |  | 업데이트 상태 |
| `update check` | 늘 |  |  | 업데이트 확인 |
| `update download` | 개발자 옵션 |  | 오래 | 업데이트 받기 |
| `update install` | 개발자 옵션 |  | 예약 | 업데이트 설치 |
| `ubuntu status` | 늘 | 됨 |  | 우분투 상태 |
| `ubuntu refresh [close_desktop]` | 개발자 옵션 |  | 오래 | 우분투 갱신 |
| `ubuntu desktop install` | 개발자 옵션 |  | 오래 | 우분투 데스크톱 설치 |
| `ubuntu desktop remove` | 개발자 옵션 + 폰에서 허용 |  | 예약 | 우분투 데스크톱 삭제 |
| `vm status` | 늘 |  |  | 가상 머신 상태 |
| `vm start [memory]` | 개발자 옵션 |  | 오래 | 가상 머신 켜기 |
| `vm stop [--force]` | 개발자 옵션 |  | 오래 | 가상 머신 끄기 |
| `vm swap [use]` | 개발자 옵션 |  |  | 폰 메모리를 스왑으로 사용 |
| `vm gpu [driver]` | 개발자 옵션 |  |  | GPU 드라이버 |
| `vm log [lines] [--previous]` | 개발자 옵션 |  |  | 가상 머신 콘솔 |
| `video-decode status` | 늘 |  |  | 영상 하드웨어 해독 상태 |
| `cursor-blur status` | 늘 |  |  | 커서 모션 블러 상태 |
| `cursor-blur measure [seconds]` | 개발자 옵션 |  | 오래 | 커서 모션 블러 재기 |
| `port status` | 늘 |  |  | 열린 포트 |
| `port open <port> [phone]` | 개발자 옵션 + 폰에서 허용 |  |  | 다른 기기에 SSH 포트 열기 |
| `port close [port]` | 늘 |  |  | 다른 기기에 연 포트 닫기 |
| `only status` | 늘 |  |  | 데스크톱 전용 모드 상태 |
| `only list` | 개발자 옵션 |  |  | 데스크톱 전용 모드의 앱 |
| `only on` | 개발자 옵션 + 폰에서 허용 |  |  | 데스크톱 전용 모드 |
| `only off` | 개발자 옵션 |  |  | 데스크톱 전용 모드 끄기 |
| `only keep <app>` | 개발자 옵션 |  |  | 앱 남기기 |
| `only unkeep <app>` | 개발자 옵션 |  |  | 앱 남기기 취소 |
| `backup result` | 개발자 옵션 |  |  | 백업에서 가져온 결과 |
| `backup packages [--skip <skip>]` | 개발자 옵션 + 폰에서 허용 |  | 오래 | 백업의 패키지 설치 |
| `ubuntu replace <keep_home>` | 개발자 옵션 + 폰에서 허용 |  | 예약 | 우분투 다시 설치 |
| `ubuntu replace stop` | 개발자 옵션 | 됨 |  | 우분투 다시 설치 멈추기 |
| `backup export` | 개발자 옵션 + 폰에서 허용 |  | 오래 | Pocketop 백업 내보내기 |
| `backup import [path]` | 개발자 옵션 + 폰에서 허용 |  | 예약 | Pocketop 백업 가져오기 |
| `backup check` | 개발자 옵션 |  | 오래 | 백업 시험 풀기 |
| `stream status` | 늘 | 됨 |  | 게임 스트리밍 상태 |
| `stream set <key> [value]` | 개발자 옵션 | 됨 |  | 게임 스트리밍 화질 바꾸기 |
| `stream address <action> [address]` | 개발자 옵션 |  |  | 스트림 PC 주소 |
| `stream pc select <pc>` | 개발자 옵션 |  |  | 스트림 PC 고르기 |
| `stream pc remove <pc>` | 개발자 옵션 |  |  | 스트림 PC 지우기 |
| `stream session quit` | 개발자 옵션 |  |  | PC 세션 끝내기 |
| `stream pair <address>` | 개발자 옵션 |  | 오래 | 스트림 PC 페어링 |
| `pacesetter status` | 늘 | 됨 |  | 기준 화면 상태 |
| `pacesetter apply` | 개발자 옵션 | 됨 |  | 기준 화면 다시 걸기 |
| `pacesetter pair` | 개발자 옵션 |  | 오래 | 무선 디버깅 페어링 |
| `pacesetter wireless remind` | 개발자 옵션 |  |  | 무선 디버깅 켜기 알림 |
| `developer off` | 개발자 옵션 | 됨 |  | 개발자 옵션 끄기 |
| `remote open <host> [minutes]` | 개발자 옵션 + 폰에서 허용 |  |  | 서버와 원격 통로 열기 |
| `remote close` | 늘 | 됨 |  | 원격 통로 닫기 |
| `remote status` | 늘 | 됨 |  | 원격 통로 상태 |
| `phone-files status` | 늘 |  |  | 폰 파일 상태 |
| `phone-files on` | 개발자 옵션 + 폰에서 허용 |  |  | 우분투에서 폰 파일 쓰기 |
| `phone-files off` | 개발자 옵션 |  |  | 우분투에서 폰 파일 쓰지 않기 |
| `desktop open` | 개발자 옵션 | 됨 |  | 데스크톱 열기 |
| `desktop close` | 개발자 옵션 |  |  | 데스크톱 끄기 |
| `stream open [pc]` | 개발자 옵션 | 됨 |  | 게임 스트리밍 연결 |
| `stream close` | 개발자 옵션 | 됨 |  | 게임 스트리밍 연결 끊기 |
| `terminal open` | 개발자 옵션 |  |  | 폰 터미널 열기 |
| `terminal close` | 개발자 옵션 | 됨 |  | 폰 터미널 닫기 |
| `second-screen on` | 개발자 옵션 |  |  | 폰을 둘째 화면으로 |
| `second-screen off` | 개발자 옵션 | 됨 |  | 둘째 화면 끄기 |
| `second-screen status` | 늘 | 됨 |  | 둘째 화면 상태 |
| `capture status` | 늘 | 됨 |  | 입력 잡기 상태 |
| `capture mouse [state]` | 개발자 옵션 |  |  | 마우스 잡기 |
| `capture keyboard [state]` | 개발자 옵션 |  |  | 키보드 잡기 |
| `quit` | 개발자 옵션 |  | 예약 | Pocketop 종료 |
| `tile list` | 늘 | 됨 |  | 타일 목록 |
| `tile press <tile>` | 개발자 옵션 |  |  | 타일 누르기 |
| `monitor status` | 늘 | 됨 |  | 모니터 상태 |
| `monitor retry` | 개발자 옵션 |  |  | 주사율 다시 시도 |
| `phone-screen off` | 개발자 옵션 |  |  | 폰 화면 끄기 |
| `phone-screen on` | 늘 |  |  | 폰 화면 켜기 |
| `phone-screen status` | 늘 |  |  | 폰 화면 상태 |
| `camera status` | 늘 | 됨 |  | 카메라 상태 |
| `camera on [camera]` | 개발자 옵션 + 폰에서 허용 |  |  | 카메라 켜기 |
| `camera off` | 개발자 옵션 | 됨 |  | 카메라 끄기 |
| `mic status` | 늘 | 됨 |  | 마이크 상태 |
| `mic on [device]` | 개발자 옵션 + 폰에서 허용 |  |  | 마이크 켜기 |
| `mic off` | 개발자 옵션 | 됨 |  | 마이크 끄기 |
| `audio status` | 늘 | 됨 |  | 소리 상태 |
| `audio use <target>` | 개발자 옵션 | 됨 |  | 소리 출력 고르기 |
| `audio volume <level>` | 개발자 옵션 | 됨 |  | 미디어 음량 |
| `favourite add <kind> <value> [--name <name>]` | 개발자 옵션 + 폰에서 허용 |  |  | 즐겨찾기 타일 추가 |
| `favourite remove <tile>` | 개발자 옵션 |  |  | 즐겨찾기 타일 삭제 |
| `notices list` | 늘 |  |  | 알림 목록 |
| `notices clear` | 개발자 옵션 |  |  | 알림 모두 지우기 |
| `side <state>` | 개발자 옵션 | 됨 |  | 오른쪽 칸 |
| `tile icon <tile> <path>` | 개발자 옵션 |  |  | 타일 아이콘 이미지 |
| `tile icon-reset <tile>` | 개발자 옵션 |  |  | 기본 타일 아이콘 |
| `open <url>` | 늘 |  |  | 주소 열기 |
| `job list` | 늘 | 됨 |  | 진행 중인 작업 |
| `job stop` | 개발자 옵션 | 됨 |  | 진행 중인 작업 중지 |
| `wine status` | 늘 | 됨 |  | Wine 상태 |
| `screen shot [screen] [path]` | 개발자 옵션 + 폰에서 허용 |  |  | 화면 찍기 |
| `input key <key> [--real]` | 개발자 옵션 |  |  | 키 넣기 |
| `input combo <keys> [--real]` | 개발자 옵션 |  |  | 키 조합 넣기 |
| `input click <x> <y> [button]` | 개발자 옵션 |  |  | 마우스 누르기 |
| `input move <x> <y>` | 개발자 옵션 |  |  | 마우스 옮기기 |
| `debug <area> [words]` | 개발자 옵션 |  |  | 진단 낱말 돌리기 (adb 에서만) |
| `appimage open <path>` | 개발자 옵션 |  |  | AppImage 열기 |
| `appimage list` | 늘 |  |  | 풀어 둔 AppImage |
| `appimage remove <id>` | 개발자 옵션 |  |  | 풀어 둔 AppImage 제거 |

- 서버: 원격 통로로 온 부름이다. 기본은 거절이고, '됨' 인 명령만 위의 등급 그대로 돈다. 되는 것은 폰의 기록·개인 정보를 돌려주지 않는 읽기, 알림, 통로 닫기, 그리고 일을 잃게 하지 않고 폰에 창을 띄우지 않으며 폰이 밖으로 붙지 않는 바꾸기다. 폰 허용이 필요한 명령(개발자 옵션 + 폰에서 허용)은 서버에서 늘 안 된다. `settings set`·`settings reset` 은 열쇠에 따라 서버에서 거절한다 ([REMOTE](REMOTE.md)).
- 화면이나 입력을 빼앗는 명령(데스크톱·스트리밍·터미널 열기, 잡기, 종료, 타일 누르기, 주소 열기)은 화면 밖 입구마다 60초에 5번까지다. 넘으면 끝 코드 7.
- 오래: 끝날 때까지 기다리며 진행을 한 줄씩 보인다. 명령줄을 끊어도 앱에서 일은 이어진다.
- 예약: 부른 쪽(우분투·Pocketop)을 끝낼 수 있는 일이라 "예약함" 을 먼저 답하고 조금 뒤에 돈다. 결과는 다시 연결한 뒤 `pocketop status` 의 마지막 예약 일.

## 명령 없음

| 일 | 대신 |
|---|---|
| 개발자 옵션 켜기 | 설정 > 업데이트와 정보 > 개발자 옵션 |
| 무선 디버깅 켜기 | 설정 > 연결과 권한 > 무선 디버깅 |
| 비밀값 넣기 (백업 비밀번호) | 명령이 띄운 폰의 입력 창 |
| 마이크 소리 꺼내기 | 우분투 프로그램이 'Pocketop 마이크' 입력을 직접 사용 |

이 일을 켜는 설정 열쇠(`developer`, `wirelessDebugging`)는 명령으로 바뀌지 않는다: `settings set`·`settings reset` 은 값과 상관없이 끝 코드 6으로 거절하고, `settings reset-all`·설정 가져오기·백업 가져오기는 지금 값을 그대로 둔다. 폰 화면에서 사람이 한 가져오기·복원은 그대로 바꾼다.

켜려면 폰 허용이 필요한 설정 열쇠(`cameraFacing`, `micDevice`, `phoneFiles`, `shellInput`)는 명령으로 켜는 것만 개발자 옵션 + 폰 허용 등급이다. 명령으로 시작한 어떤 길도 꺼진 것을 켜지 않는다: 켜는 것은 그 열쇠의 켜기 명령뿐이다 (`cameraFacing` → `camera on`, `micDevice` → `mic on`, `phoneFiles` → `phone-files on`, `shellInput` → `settings set shellInput on`). `settings set` 으로 다른 열쇠의 켜는 값을 쓰면 그 명령으로 안내하며 거절하고, `settings reset`·`settings reset-all`·설정 가져오기·백업 가져오기는 꺼진 열쇠를 지금 값 그대로 두고 답에 적는다. 끄기와 폰 화면에서 켜기는 그대로다.

## 끝 코드

| 코드 | 뜻 |
|---|---|
| 0 | 됨 |
| 1 | 실패 (이유와 할 일은 답의 글) |
| 2 | 사용법이 틀림 (모르는 명령, 빠지거나 맞지 않는 인자) |
| 3 | 개발자 옵션이 꺼져 있음 |
| 4 | 폰에서 거절했거나 답이 없음 |
| 5 | 앱에 연결하지 못함 (Pocketop이 꺼져 있음) |
| 6 | 명령으로 둘 수 없는 일 (폰 화면에서만) |
| 7 | 너무 잦음 (잠시 뒤 다시) |
| 8 | 서버에서는 부를 수 없음 (허용 목록 밖의 명령, 서버에서 바꾸지 못하는 설정) |

## 답의 꼴

기본은 사람이 읽는 글이다: 답은 표준 출력, 진행·기다림·실패의 까닭은 표준 오류. `--json` 을 붙이면 표준 출력에 JSON 한 줄을 낸다:

```json
{"ok": true, "exit": 0, "command": "settings get", "text": "…"}
```

앱과는 게스트의 `/run/pocketop/pocketop.sock` 으로 줄 단위 JSON 을 주고받는다: 첫 줄 `pocketop 1 <토큰>`(토큰은 옆의 `pocketop.token`), 다음 줄 `{"argv": ["settings", "get", "mouseSpeed"]}`, 앱은 `{"progress": "…"}` 를 몇 줄 보낸 뒤 마지막에 위의 꼴 한 줄을 보낸다.
