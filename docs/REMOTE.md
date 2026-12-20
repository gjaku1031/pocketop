# 원격 통로: 서버에서 폰의 `pocketop` 부르기

폰 안 우분투의 `pocketop` 명령을 다른 컴퓨터(서버)에서 부르게 하는 통로다. 폰이 서버로 `ssh -R` 을 걸어 서버에 소켓 하나를 열고, 서버의 작은 클라이언트가 그 소켓으로 명령을 보낸다. 명령 목록과 등급은 [COMMANDS](COMMANDS.md).

## 쓰는 법

폰의 우분투 터미널에서:

```sh
pocketop remote open dev        # ~/.ssh/config 의 Host dev 로, 60분 (폰에서 허용)
pocketop remote open dev 180    # 180분 (1~720)
pocketop remote status
pocketop remote close
```

서버에서:

```sh
~/.pocketop/pocketop help
~/.pocketop/pocketop notify "빌드 끝" "테스트 통과"
```

- `remote open` 은 개발자 옵션이 켜져 있어야 하고, 폰에 뜬 창에서 '허용'(지문·화면 잠금)을 눌러야 열린다. 창에는 서버 이름, 시간, 실제로 닿을 곳(`ssh -G` 로 읽은 `user@hostname:port`, 거쳐 가는 곳)이 나온다. 허용한 뒤 그 값이 바뀌었으면(그 사이 config 를 고침) 열지 않는다.
- 폰 알림이 꺼져 있으면(알림 권한, Pocketop 의 "원격 통로" 채널) 열지 않는다: 열려 있는 동안 늘 보여야 한다.
- 열려 있는 동안 폰 알림에 "서버 dev와 통로가 열려 있음" 이 떠 있고, 알림의 **닫기** 로 닫는다. 닫기·시간 한도·연결 끊김·개발자 옵션 끄기 가운데 먼저 오는 것에 닫힌다. 앱이 꺼지면 통로 토큰이 메모리에서 사라져 남은 통로로도 들어오지 못한다.
- 끊겨도 다시 붙지 않고, 앱을 다시 띄워도 저절로 열지 않는다. 다시 여는 것은 사람이 한다. 한 번에 통로 하나만 연다. 한 서버 계정에는 폰 하나만 통로를 연다(`~/.pocketop/remote` 하나를 쓴다).
- 서버가 보낸 알림(`notify`)은 제목 앞에 "서버 dev:" 가 붙는다.

## 서버에서 안 되는 것

등급은 폰 우분투에서와 같다. 다만 **폰의 파일과 기록을 다루는 명령, 서버가 준 주소로 폰이 밖에 붙는 명령은 서버에서 부를 수 없다**(끝 코드 8). 경로는 서버가 아니라 폰 우분투의 경로로 풀리고, 로그에는 폰의 경로·이름·앱 출력이 실리며, 주소를 받으면 서버가 폰을 다른 곳에 붙게 할 수 있기 때문이다. [COMMANDS](COMMANDS.md) 의 명령 표에서 '서버' 칸이 '안 됨' 인 것이다:

| 명령 | 까닭 |
|---|---|
| `settings export`·`settings import`·`font import`·`theme import` | 폰 우분투의 아무 파일을 쓰거나 읽는다 |
| `backup export`·`backup import`·`backup check` | 폰의 백업 파일을 만들고 읽는다 |
| `log read`·`log export` | 폰의 기록(경로·이름·앱 출력)을 내보낸다 |
| `stream pair`·`stream address` | 서버가 고른 주소로 폰이 밖에 붙게 된다 (문라이트 PC) |
| `remote open` | 통로로 통로를 열거나 옮기지 못하게 |
| `wallpaper set`·`tile icon` | 폰 우분투의 그림 파일을 읽는다 |
| `screen shot` | 폰 화면을 찍어 폰에 파일을 만든다 |
| `camera on`·`mic on` | 폰의 카메라·마이크를 켜는 일은 폰 앞의 사람만 |
| `favourite add`·`tile press` | 명령 타일은 폰에서 셸 명령을 돌린다: 서버가 심지도, 고른 때에 누르지도 못하게 |
| `notices list`·`notices clear` | 폰이 받은 요청의 기록이다: 서버가 읽거나 지우지 못하게 |
| `open` | 사람이 로그인한 브라우저에 서버가 고른 주소를 띄우지 못하게 |
| `desktop close`·`terminal open`·`capture mouse`·`capture keyboard`·`quit` | 사람의 화면·입력을 빼앗거나 저장 안 한 일을 잃게 한다 |
| `favourite remove`·`wallpaper clear`·`tile icon-reset` | 되돌릴 수 없이 사람이 만든 것을 지운다 |

폰 화면의 기능에 닿는 명령(`command/ScreenPorts`)은 **허용 목록**이다: `ScreenPorts.SERVER_OK` 에 있는 것(읽기, `desktop open`·`stream open`·`stream close`·`terminal close`, `camera off`·`mic off`, `audio use`·`audio volume`, `side`, `job stop`)만 서버에서 되고, 새로 더하는 화면 명령은 저절로 안 된다.

명령 선언에서 경로 인자는 `Command.path`/`optPath`, 경로 없이 파일·기록·밖의 주소를 다루는 명령은 `.phoneOnly()` 로 표시하고, 문(`command.Gate`) 한 곳에서 거절한다. 새 명령이 경로·주소를 글 인자로 받으면 시험 `PhoneOnlyTest` 가 잡는다(인자 이름·설명).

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
| `pocketop` | 열 때마다 덮어씀, 닫아도 남음 | 폰 우분투의 `/usr/local/bin/pocketop` 과 같은 파일에서 원격 모드만 켠 클라이언트 (0700) |
| `remote` | 열려 있는 동안만 | 통로 소켓 이름과 통로 토큰 (0600) |
| `r-<무작위>.sock` | 열려 있는 동안만 | ssh 가 연 소켓. 폰의 앱 소켓으로 넘어간다 |

닫으면 `remote` 와 소켓을 지운다. 연결이 갑자기 끊겨 남은 것은 다음에 열 때 치운다. 다 지우려면 서버에서 `rm -r ~/.pocketop`.

## 위협 모형

- **누가 부를 수 있나**: 통로가 열린 동안, 서버에서 그 계정(과 root)으로 도는 프로그램. 소켓과 토큰 파일은 그 계정만 읽는다. 서버가 털리면 통로가 열린 동안 폰의 명령이 그쪽에 열린다: 그래서 사람이 열 때만, 시간 한도를 두고, 알림으로 늘 보인다.
- **무엇을 할 수 있나**: 폰 우분투의 프로그램과 같은 명령, 같은 등급. 통로가 열려 있으면 개발자 옵션은 켜져 있으므로(여는 조건이고, 끄면 닫힌다) 개발자 옵션 등급 명령(설정 바꾸기·우분투 갱신·업데이트 받기 등)은 묻지 않고 돈다: 허용 창에 그렇게 적는다. 위험한 명령은 그때마다 폰에서 허용해야 한다(허용 창은 "서버 dev에서 하려는 작업"). 허용을 기다리는 동안 통로가 닫히면 허용해도 돌지 않는다. 명령이 없는 일(개발자 옵션 켜기, 무선 디버깅 켜기)은 통로로도 못 한다. 비밀값을 묻는 명령은 폰의 입력 창에만 묻고(창에 "서버 dev에서 요청함. 값은 이 폰에만 넣고 서버로 보내지 않음") 값은 서버로 가지 않는다. 허용 창 쏟아짐 한도는 통로에 따로 걸린다.
- **셸과 파일은 주지 않는다**: 통로 끝은 앱의 명령 소켓 하나다. 첫 줄이 통로 토큰이 아니면 앱이 거절하고 닫는다. 폰의 우분투 셸은 열지 않고, 폰의 파일·기록을 다루는 명령은 위의 표대로 거절한다.
- **토큰**: 통로 토큰은 열 때마다 새로 짓고, 우분투에서 서버로 ssh 의 표준 입력으로만 건넨다(프로세스 목록에 보이지 않게). 앱은 닫히면 그 토큰을 버린다. 폰 우분투의 명령 토큰(`/run/pocketop/pocketop.token`)은 서버에 가지 않는다.
- **ssh 쪽**: 서버 이름은 `~/.ssh/config` 의 Host 하나로 좁히고(영문·숫자·`._-`, `-` 로 시작하지 않음) ssh 에 `--` 뒤로 준다. `ProxyCommand` 같은 옵션을 인자로 넣을 수 없다. 키·비밀번호는 인자로 받지 않고 묻지 않는다(BatchMode). 명령줄에서 에이전트·X11 넘기기, `PermitLocalCommand`, `Tunnel`, `RemoteCommand`, 연결 나눠 쓰기(`ControlMaster=no`·`ControlPath=none`·`ControlPersist=no`)를 끈다: 마스터가 배경에 남아 닫은 뒤에도 연결이 살아 있지 않게. config 의 포워딩은 명령줄로 지울 수 없어(`ClearAllForwardings` 는 통로의 `-R` 까지 지운다) `ssh -G` 로 보고 그런 Host 는 열지 않는다. 서버·ssh 가 준 오류 글은 제어 글자를 걷고 줄여서 보인다.
- **남는 한계**: 같은 서버 계정의 프로그램끼리는 가르지 못한다. 폰 우분투의 프로그램은 앱과 같은 uid 라 원래 같은 명령을 부를 수 있다(ADR-0070 의 한계).

## 시험

`tools/rootfs/pocketop-remote-test.py`:
- 끝-끝(sshd 가 있을 때): 이 사용자로 sshd 를 높은 포트에 띄워 서버로 쓰고, 진짜 ssh 로 통로를 열어 명령이 도는지, 셸이 열리지 않는지, 닫으면 끊기고 ssh 가 남지 않는지, 시간 한도, 이름 거절, 모르는 호스트 키, `RemoteForward` 가 있는 Host 거절, `ControlPersist` 가 있어도 마스터가 남지 않는지, 허용한 곳과 다르면 열지 않는지를 본다. CI 러너에는 sshd 가 없어 건너뛴다(경고).
- 가짜 ssh(늘, CI 에서도): ssh 에 주는 옵션과 `--` 자리, 토큰이 표준 입력으로만 가는지, `ssh -G` 로 거절, 이름 거르기, 서버가 준 이상한 홈, 닫으면 ssh 가 끝나는지.

앱 쪽은 단위 시험 `RemoteTunnelTest`·`RemoteCommandsTest`·`PhoneOnlyTest`.
