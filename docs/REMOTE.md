# 원격 통로: 서버에서 폰의 `pocketop` 부르기

폰 안 우분투의 `pocketop` 명령을 다른 컴퓨터(서버)에서 부르게 하는 통로다. 폰이 서버로 `ssh -R` 을 걸어 서버에 소켓 하나를 열고, 서버의 작은 클라이언트가 그 소켓으로 명령을 보낸다. 명령 목록과 등급은 [COMMANDS](COMMANDS.md).

## 쓰는 법

폰의 우분투 터미널에서:

```sh
pocketop remote open dev                  # ~/.ssh/config 의 Host dev 로, 닫을 때까지 (폰에서 허용)
pocketop remote open dev --minutes 180    # 180분 뒤 스스로 닫힘 (1~720)
pocketop remote status
pocketop remote close
```

서버에서:

```sh
~/.pocketop/pocketop help
~/.pocketop/pocketop notify "빌드 끝" "테스트 통과"
```

- `remote open` 은 개발자 옵션이 켜져 있어야 하고, 폰에 뜬 창에서 '허용'(지문·화면 잠금)을 눌러야 열린다. 창에는 서버 이름, 언제까지(닫을 때까지 또는 몇 분), 실제로 닿을 곳(`ssh -G` 로 읽은 `user@hostname:port`, 거쳐 가는 곳)이 나온다. 허용한 뒤 그 값이 바뀌었으면(그 사이 config 를 고침) 열지 않는다.
- 폰 알림이 꺼져 있으면(알림 권한, Pocketop 의 "원격 통로" 채널) 열지 않는다: 열려 있는 동안 늘 보여야 한다.
- 기본은 **시간 한도 없이 닫을 때까지** 열려 있다. `--minutes N` 을 줄 때만 N 분 뒤 스스로 닫힌다. 한도 없이 열린 통로를 잊지 않게, 열려 있는 동안 폰 알림에 "서버 dev와 통로가 열려 있음 · 닫을 때까지" 가 늘 떠 있다(지우지 못하는 알림, **닫기** 단추). 안드로이드 14 부터는 그런 알림도 밀어 지울 수 있는데, 밀어 지우면 통로도 닫힌다: 보이지 않는 통로는 남지 않는다.
- 닫기(알림의 단추, `pocketop remote close`)·알림 밀어 지우기·시간 한도(준 때)·연결 끊김·개발자 옵션 끄기·폰 다시 켜기 가운데 먼저 오는 것에 닫힌다. 앱이 꺼지면 통로 토큰이 메모리에서 사라져 남은 통로로도 들어오지 못한다.
- 서버와의 연결이 끊겨서 닫히면 폰에 "서버 dev와의 통로가 끊김" 알림 하나를 남긴다(망이 끊긴 뒤 1분쯤: ssh 가 알아채는 데 45초쯤 걸린다). 밀어 지우면 되고, 다시 열면 사라진다. 사람이 닫거나, 시간 한도가 되거나, 앱을 종료한 것에는 뜨지 않는다.
- 끊겨도 다시 붙지 않고, 앱을 다시 띄워도 저절로 열지 않는다. 다시 여는 것은 사람이 한다. 한 번에 통로 하나만 연다. 한 서버 계정에는 폰 하나만 통로를 연다(`~/.pocketop/remote` 하나를 쓴다).
- 서버가 보낸 알림(`notify`)은 제목 앞에 "서버 dev:" 가 붙는다. `--icon` 은 서버의 PNG 파일이다: 서버의 `pocketop` 이 읽어 내용만 보내고, 앱은 경로를 받지 않아 폰의 파일은 열리지 않는다. 누르면 돌 명령(`--tap`)은 서버에서 달 수 없다(끝 코드 8).

## 서버 셸을 이어 가기

통로와 따로, 폰의 우분투에서 서버로 `ssh` 해 일하다 망이 끊겨도 하던 셸로 돌아가는 길이다. 앱이 하는 일은 없고 서버와 우분투의 프로그램을 쓴다. 둘 다 우분투 26.04 컨테이너에서 해 본 것이다 (폰에서는 아직 해 보지 않았다).

- **tmux** (서버에 설치): `ssh -t dev "tmux new -A -s main"`. 끊긴 뒤 같은 줄을 다시 치면 그 셸로 돌아간다 (ssh 를 죽였다 다시 붙어 확인).
- **mosh** (서버와 폰의 우분투에 `sudo apt install mosh`): `mosh dev`. 망이 돌아오면 다시 치지 않아도 이어진다 (망을 20초 끊었다 이어 확인). 서버의 UDP 60000~61000 이 열려 있어야 한다.

## 서버에서 되는 것

서버의 입구는 **기본 거부**다. 명령 선언에 서버 허용 표시(`Command.fromServer`)가 있는 명령만 폰 우분투에서와 같은 등급으로 돌고, 나머지는 끝 코드 8 로 거절한다. 새로 더하는 명령도 표시를 달기 전에는 서버에서 안 된다. [COMMANDS](COMMANDS.md) 의 명령 표에서 '서버' 칸이 '됨' 인 것이 허용 목록이다:

| 묶음 | 명령 |
|---|---|
| 읽기 (폰의 기록·개인 정보를 돌려주지 않는 상태) | `help`, `status`, `settings list`·`settings get`, `update status`, `ubuntu status`, `stream status`, `pacesetter status`, `remote status`, `capture status`, `second-screen status`, `tile list`, `monitor status`, `camera status`·`mic status`·`audio status`, `job list`, `wine status` |
| 알림·통로 | `notify`(제목 앞에 "서버 dev:"), `remote close` |
| 바꾸기 (일을 잃지 않고, 폰에 창을 띄우지 않고, 폰이 밖으로 붙지 않는 것) | `settings set`·`settings reset`(아래의 열쇠 빼고), `stream set`, `pacesetter apply`, `desktop open`, `stream open`·`stream close`, `terminal close`, `second-screen off`, `camera off`·`mic off`, `audio use`·`audio volume`, `side`, `job stop`, `ubuntu replace stop`, `developer off` |

허용 표시는 선언에 둔다. 표시를 달 수 없는 선언이 있다: 폰 허용이 필요한 명령(`dangerous`·등급 개발자 옵션 + 폰에서 허용)과 경로 인자(`Command.path`/`optPath`)가 있는 명령이다. 달면 선언할 때 오류가 나고, 시험 `FromServerTest` 가 허용 목록을 못 박고 표시 없는 모든 명령이 서버에서 끝 8 인지 돈다. 새 명령이 경로·주소를 글 인자로 받으면 같은 시험이 잡는다(인자 이름·설명).

### 서버에서 안 되는 것과 까닭

| 명령 | 까닭 |
|---|---|
| 폰에서 허용이 필요한 명령 전부 (`settings reset-all`, `ubuntu replace`, `ubuntu desktop remove`, `backup export`·`backup import`·`backup packages`, `remote open`, `camera on`·`mic on`, `phone-files on`, `favourite add`, `screen shot`) | 서버에서는 폰에 허용·입력 창을 띄우지 않는다. 폰 앞의 사람이 모르는 사이에 뜬 창을 습관처럼 누르게 하지 않으려고, 그리고 통로가 열린 동안 창을 쏟아 사람의 화면을 빼앗지 못하게 |
| `settings export`·`settings import`, `tile icon`, `appimage open` | 폰 우분투의 아무 파일을 쓰거나 읽거나 돌린다 |
| `appimage list`·`appimage remove`, `phone-files status`·`phone-files off` | 폰에 있는 프로그램과 파일의 일이다: 목록은 사람이 연 프로그램을 드러내고, 제거와 끄기는 쓰던 것을 멈춘다 |
| `log read`·`log export`, `notices list`·`notices clear`, `backup check`, `backup result`, `debug` | 폰의 기록(경로·이름·앱 출력, 받은 요청)을 내보내거나 지운다 |
| `vm status`·`vm start`·`vm stop`·`vm swap`·`vm gpu`·`vm log` | 통로가 지나는 우분투를 켜고 끄고 그 메모리를 바꾸고, 그 콘솔을 내보낸다 |
| `port status`·`port open`·`port close` | 폰에 다른 문을 열고 닫고, 폰의 주소를 내보낸다 |
| `only status`·`only list`·`only on`·`only off`·`only keep`·`only unkeep` | 폰에 깔린 앱의 이름을 내보내고, 폰의 다른 앱을 끈다 |
| `stream pair`·`stream address`, `pacesetter pair` | 서버가 고른 곳으로 폰이 밖에 붙거나 짝을 맺는다 |
| `update check`·`update download`·`update install` | 업데이트·채널은 폰 앞의 사람이: 확인하면 업데이트 창이 뜰 수 있고, 받는 것은 설치로 이어진다 |
| `ubuntu refresh`·`ubuntu desktop install` | 오래 도는 설치·갱신이고 데스크톱을 닫거나 연다 (닫으면 일을 잃는다) |
| `video-decode status` | 켜고 끄는 설정(`videoDecode`)이 서버에서 안 된다: 폰 앞의 사람이 본다 |
| `cursor-blur status`·`cursor-blur measure` | 모니터 앞에서 마우스를 움직이는 사람이 본다 |
| `stream pc remove`·`stream session quit` | 사람이 맺은 짝을 지우거나 PC 의 게임 세션을 끝낸다 |
| `stream pc select` | 사람이 고른 PC 를 바꾸고, 하던 스트림을 끊는다 |
| `monitor retry`, `phone-screen on`·`phone-screen off`·`phone-screen status` | 모니터 모드를 다시 걸고, 잠기지 않은 폰의 화면을 켜고 끈다. 상태도 폰 앞에 사람이 있는지를 말한다 |
| `input key`·`input combo`·`input click`·`input move` | 사람이 쓰는 데스크톱에 키와 마우스를 넣는다: 셸을 주는 것과 같다 |
| `pacesetter wireless remind` | 폰에 무선 디버깅 알림을 띄운다 |
| `desktop close`·`terminal open`·`second-screen on`·`capture mouse`·`capture keyboard`·`quit`·`tile press`·`open` | 사람의 화면·입력을 빼앗거나 저장 안 한 일을 잃게 한다. 명령 타일은 셸 명령을 돌리고, `open` 은 사람이 로그인한 브라우저에 서버가 고른 주소를 띄운다 |
| `favourite remove`·`tile icon-reset` | 되돌릴 수 없이 사람이 만든 것을 지운다 |

### 서버에서 바꾸지 못하는 설정 열쇠

`settings set`·`settings reset` 은 서버에서 되지만, 열쇠에 따라 거절한다(끝 코드 8). 거르는 곳은 `settings.ServerLocked` 한 곳이다:

- 명령으로 안 바뀌는 열쇠(`developer`, `wirelessDebugging`): 어디서나처럼 끝 6.
- 켜려면 폰 허용이 필요한 열쇠(`shellInput`, `cameraFacing`, `micDevice`, `phoneFiles`): 서버에서는 허용 창을 띄우지 않으므로 끄는 값도 받지 않는다. 끄는 것은 `camera off`·`mic off`.
- 그 밖의 열쇠: `updateChannel`(개발판을 '업데이트' 로 보이게 한다), `autoStart`(폰을 켤 때의 동작으로 세션 밖까지 남는다), `language`(허용 창을 낯선 말로 읽게 한다), `pacesetter`(무선 디버깅을 쓰는 기능을 켜고 끈다), `monitorHz`(모니터 모드가 바뀌며 화면이 깜빡인다), `wirelessAutoOff`(폰의 무선 디버깅을 끄고 켠다), `phoneScreenOff`(잠기지 않은 폰의 화면을 끄는 일이 세션 밖까지 남는다), `videoDecode`(데스크톱의 프로그램이 영상을 푸는 길이 바뀐다: 폰 앞의 사람이 본다).

판단이 서지 않는 열쇠는 거절 쪽에 둔다. 글자 크기·커서·글꼴·색 같은 모양 열쇠는 된다.

## 서버에 필요한 것

- 폰의 우분투 `~/.ssh/config` 에 그 서버의 `Host` 가 있고, 키로 로그인된다(비밀번호는 묻지 않는다). `Include` 한 파일의 Host 와 와일드카드는 받지 않는다.
- 서버의 호스트 키를 폰의 우분투가 이미 안다: 처음이면 우분투 터미널에서 `ssh dev` 로 한 번 붙어 키를 확인한다. 통로는 호스트 키 확인을 끄지 않는다.
- 서버에 `python3` 가 있다(3.5 부터).
- 서버 sshd 가 소켓 넘기기를 허락한다(`AllowStreamLocalForwarding`, 기본값 yes).
- 그 Host 에 통로 밖의 것이 설정되어 있지 않다: `LocalForward`·`RemoteForward`·`DynamicForward`·`Tunnel`, 배경으로 떨어지기(`ForkAfterAuthentication`), `StdinNull`, `SessionType`. 있으면 열지 않으니 통로용 Host 를 따로 둔다(같은 `HostName` 을 써도 된다).

## 서버에 놓이는 것

모두 서버 계정의 `~/.pocketop/`(0700, 이 계정의 폴더가 아니거나 링크면 쓰지 않는다) 안이다. 그 밖의 파일(셸 설정, `PATH`, `authorized_keys`, 에이전트 설정)은 건드리지 않는다.

| 파일 | 언제 | 무엇 |
|---|---|---|
| `pocketop` | 열 때마다 덮어씀, 닫아도 남음 | 폰 우분투의 `pocketop`(`/run/pocketop/bin/pocketop`)과 같은 파일에서 원격 모드만 켠 클라이언트 (0700) |
| `remote` | 열려 있는 동안만 | 통로 소켓 이름과 통로 토큰 (0600) |
| `r-<무작위>.sock` | 열려 있는 동안만 | ssh 가 연 소켓. 폰의 앱 소켓으로 넘어간다 |

닫으면 `remote` 와 소켓을 지운다. 연결이 갑자기 끊겨 남은 것은 다음에 열 때 치운다. 다 지우려면 서버에서 `rm -r ~/.pocketop`.

## 위협 모형

- **누가 부를 수 있나**: 통로가 열린 동안, 서버에서 그 계정(과 root)으로 도는 프로그램. 소켓과 토큰 파일은 그 계정만 읽는다. 서버가 털리면 통로가 열린 동안 폰의 명령이 그쪽에 열린다: 그래서 사람이 열 때만, 알림으로 늘 보이고(지우면 닫힘), 원하면 시간 한도를 둔다. 기본이 한도 없음인 것은 일하는 동안 통로가 끊기지 않게 하려는 사용자의 선택이다(12-20): 대신 알림이 사람에게 늘 열려 있음을 알린다.
- **무엇을 할 수 있나**: 폰 우분투의 프로그램과 같은 명령, 같은 등급. 통로가 열려 있으면 개발자 옵션은 켜져 있으므로(여는 조건이고, 끄면 닫힌다) 허용 목록의 개발자 옵션 등급 명령(설정 바꾸기·데스크톱 열기 등)은 묻지 않고 돈다: 통로를 여는 허용 창에 그렇게 적는다. 다만 허용 목록 안에서만이다(위의 '서버에서 되는 것'). 폰에서 허용이 필요한 명령과 비밀값을 묻는 명령은 서버에서 아예 안 된다: 폰에 허용·입력 창을 띄우지 않는다. 줄을 서는 동안 통로가 닫히면 그 부름은 돌지 않는다. 명령이 없는 일(개발자 옵션 켜기, 무선 디버깅 켜기)은 통로로도 못 한다. 화면을 빼앗는 명령(`desktop open`·`stream open`)의 되풀이 한도는 통로에 따로 걸린다.
- **셸과 파일은 주지 않는다**: 통로 끝은 앱의 명령 소켓 하나다. 첫 줄이 통로 토큰이 아니면 앱이 거절하고 닫는다. 폰의 우분투 셸은 열지 않고, 폰의 파일·기록을 다루는 명령은 위의 표대로 거절한다.
- **토큰**: 통로 토큰은 열 때마다 새로 짓고, 우분투에서 서버로 ssh 의 표준 입력으로만 건넨다(프로세스 목록에 보이지 않게). 앱은 닫히면 그 토큰을 버린다. 폰 우분투의 명령 토큰(`/run/pocketop/pocketop.token`)은 서버에 가지 않는다.
- **ssh 쪽**: 서버 이름은 `~/.ssh/config` 의 Host 하나로 좁히고(영문·숫자·`._-`, `-` 로 시작하지 않음) ssh 에 `--` 뒤로 준다. `ProxyCommand` 같은 옵션을 인자로 넣을 수 없다. 키·비밀번호는 인자로 받지 않고 묻지 않는다(BatchMode). 명령줄에서 에이전트·X11 넘기기, `PermitLocalCommand`, `Tunnel`, `RemoteCommand`, 연결 나눠 쓰기(`ControlMaster=no`·`ControlPath=none`·`ControlPersist=no`)를 끈다: 마스터가 배경에 남아 닫은 뒤에도 연결이 살아 있지 않게. config 의 포워딩은 명령줄로 지울 수 없어(`ClearAllForwardings` 는 통로의 `-R` 까지 지운다) `ssh -G` 로 보고 그런 Host 는 열지 않는다. 서버·ssh 가 준 오류 글은 제어 글자를 걷고 줄여서 보인다.
- **남는 한계**: 같은 서버 계정의 프로그램끼리는 가르지 못한다. 폰 우분투에서는 사용자의 프로그램이면 모두 명령 토큰을 읽으므로 원래 같은 명령을 부를 수 있다(ADR-0070 의 한계).

## 시험

`tools/rootfs/pocketop-remote-test.py`:
- 끝-끝(sshd 가 있을 때): 이 사용자로 sshd 를 높은 포트에 띄워 서버로 쓰고, 진짜 ssh 로 통로를 열어 명령이 도는지, 셸이 열리지 않는지, 닫으면 끊기고 ssh 가 남지 않는지, 시간 한도(가짜 ssh 로는 한도 없음도), 이름 거절, 모르는 호스트 키, `RemoteForward` 가 있는 Host 거절, `ControlPersist` 가 있어도 마스터가 남지 않는지, 허용한 곳과 다르면 열지 않는지를 본다. CI 러너에는 sshd 가 없어 건너뛴다(경고).
- 가짜 ssh(늘, CI 에서도): ssh 에 주는 옵션과 `--` 자리, 토큰이 표준 입력으로만 가는지, `ssh -G` 로 거절, 이름 거르기, 서버가 준 이상한 홈, 닫으면 ssh 가 끝나는지.

앱 쪽은 단위 시험 `RemoteTunnelTest`·`RemoteCommandsTest`·`FromServerTest`.
