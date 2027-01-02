# 우분투를 깔고 켜기

앱의 `assets/vm/initrd` 하나에 든다. 가상 머신은 새 디스크 둘과 이것만 있으면 우분투 26.04 와 KDE 를 스스로 받아 깔고, 다음부터는 바로 데스크탑으로 간다. 왜 이렇게 하는지는 [DESIGN.md](../../docs/avf/DESIGN.md) 의 "디스크" 와 "처음 깔 때".

```sh
vm/system/build.sh      # out/initrd, out/system.json. 몇 초
vm/system/test.sh       # QEMU 시험. 단계는 파일 머리에
vm/system/test/cut.sh   # 깔다 끊긴 우분투를 이어 까는 것만, 도커에서 빠르게
vm/system/test/parts.sh # 이미 깐 우분투가 갱신 뒤 목록에 더한 것을 얻고, 그것으로 되는지. 도커
vm/system/sources.sh    # initrd 에 담는 우분투 프로그램의 소스 꾸러미. 쓰는 법은 파일 머리에
```

| 자리 | 무엇 |
|---|---|
| `init` | initrd 의 첫 프로그램: 디스크를 살피고, 없으면 우분투를 받아 풀고, systemd 로 넘어간다 |
| `SOURCE` | 처음 받는 우분투의 판과 해시, 받을 양 |
| `packages/` | 까는 꾸러미. `system.list` 는 뼈대, `desktop.list` 는 데스크탑. 권장 꾸러미는 깔지 않으므로, 일부러 뺀 것을 `recommends-skipped.txt` 에 까닭과 함께 적는다. 어디에도 없는 이름은 `tools/ci/recommends-check.py` 가 알린다 |
| `payload/` | 켤 때마다 `/run/pocketop` 이 된다. 모듈, Venus 드라이버, 영상 해독의 드라이버(gzip), relay 도 여기로 간다 |
| `units/` `user-units/` `network/` `udev/` `conf/` | 켤 때마다 `/run/systemd` 와 `/run/udev` 에 놓는다 |
| `disk/` | 디스크에 놓는 설정. 사람이 고친 것은 우리 것이 바뀔 때까지 그대로 둔다 |

세션에 더할 것이 있는 카드는 `vm/session/<기능>/` 에 같은 이름의 폴더를 만든다. `build.sh` 가 모두 담는다.

## 켤 때마다

1. 디스크 둘을 살핀다. 저널을 되감고, 안 되면 고친다. 홈은 되돌리기 파일 `/var/lib/pocketop/home-before-repair-*.e2undo` 를 남기면서만 고친다. 우분투를 아직 풀지 않았을 수 있어 `/.pocketop-repair` 에 적고, 다 깔린 뒤 옮긴다. 먼저 메타데이터의 사본에서 고쳐 보고, 그것이 안 되거나 되돌리기를 적을 자리가 모자라면 홈에는 아무것도 쓰지 않고 `disk-unreadable` 로 말한다. `e2fsck -z` 는 자리가 모자라면 고친 것을 되돌리지 못하기 때문이다.
2. 우분투가 없으면 깐다.
3. 우리 것을 `/run` 에 놓고 systemd 로 넘어간다. `pocketop-install.service` 가 데스크탑의 덜 깔린 것을 마저 깐다. 다 깔려 있으면 바로 끝난다.
4. 데스크탑은 앱이 `systemctl start pocketop-desktop.service` 로 켠다. 그 옆에서 `pocketop-desktop-watch.service` 가 KWin 을 본다. 앱의 렌더러가 새것으로 바뀌었거나([F-211](../../docs/FINDINGS.md#f-211)) 뜬 뒤로 30~60초 동안 답이 없으면 KWin 만 죽이고, KDE 의 `kwin_wayland_wrapper` 가 다시 띄운다: Plasma 와 Qt 프로그램은 다시 붙고, 그러지 못하는 프로그램은 닫힌다. 답이 없는 것이 10분에 세 번이면 세션을 새로 띄운다. 까닭이 무엇이든 KWin 만 새로 떴으면 커서 블러에 다시 실으라고 하고, 앞의 것이 감시가 죽인 것인지 스스로 죽은 것인지 알려 준다. KWin 이 죽고 사는 것을 보는 곳은 여기 하나다. KWin 이 스스로 하는 감시(`WatchdogSec`)를 켜지 않은 까닭: systemd 는 그때 KWin 만이 아니라 유닛을 통째로 내린다.

## 지키는 것

- **포맷하는 것은 앱이 새것이라고 적은 디스크뿐이다.** 비어 보인다고 포맷하지 않는다. 모르는 것이 들었거나, 읽지 못했거나, 둘이 바뀐 디스크에는 한 글자도 쓰지 않고 `boot state=failed` 로 말한다.
- **어디서 끊겨도 이어진다.** 끝난 걸음은 디스크에 다 적은 뒤 표시한다. 끊긴 적이 있으면 깔린 파일을 꾸러미의 해시와 견주고, 다른 것은 다시 깐다. dpkg 가 믿지 못한다고 적은 꾸러미(`reinstreq`)는 지우지 않고 그 위에 다시 풀고, 짝의 하나만 새 판인 것은 이름 없는 `--fix-broken` 으로 먼저 맞춘다(`pocketop-install` 의 `mend`, [F-204](../../docs/FINDINGS.md#f-204)).
- **폰의 파일을 지우지 않는다.** 앱은 우분투가 뜬 뒤에만 폰의 저장소를 붙인다. 그래도 initrd 가 붙이지 않은 것이 하나라도 붙어 있으면, 폴더를 지우기 전(`wipe`)과 systemd 로 넘어가기 전(`only_ours`)에 멈추고 `unexpected-mount` 로 말한다. `init` 에서 폴더를 지울 때는 `wipe` 만 쓴다.
- **해시나 서명 없이 까는 길은 없다.** 처음 받는 우분투는 `SOURCE` 의 해시로 본다. 그 파일이 저장소에서 사라졌거나 다르면 우분투가 서명한 `SHA256SUMS` 에서 같은 26.04 의 가장 새 것을 고른다. 나머지는 apt 가 서명을 본다. 시계가 맞지 않으면 서명의 날짜를 볼 수 없으므로 앱의 `time` 을 기다린다.
- **사람이 지운 꾸러미는 다시 깔지 않는다.** 한 번 깐 이름을 `/var/lib/pocketop/given-*` 에 적어 둔다. 앱이 갱신되며 목록에 더한 것만 새로 깐다.
- **30초 안에 꺼진다.** 앱이 그 뒤에는 전원을 끊으므로, 버티는 프로그램은 systemd 가 먼저 강제로 내린다(`conf/`, `units/`).

- **비밀번호를 맡길 곳이 처음부터 있다.** 지갑이 없으면 처음 쓰는 프로그램(브라우저가 그렇다)은 지갑을 만들자는 KDE 의 창에 답할 때까지 멈추고, 그 창은 뒤에 숨어 뜨기도 한다. 데스크탑을 켤 때 지갑도 `~/.config/kwalletrc` 도 없는 홈에만 비밀번호가 빈 기본 지갑을 둔다. 빈 지갑은 묻지 않고 열리는 대신, 홈의 파일을 읽을 수 있는 것은 그 안도 읽을 수 있다. 비밀번호는 함께 깔리는 KWalletManager 에서 정할 수 있고, 그 뒤로는 건드리지 않는다.
- **터미널은 ssh 로 로그인한 것과 같다.** 사용자의 systemd 는 `disk/` 의 linger 로 켜질 때 뜨고, 데스크탑을 끌 때 함께 내려간다. 그때 열어 둔 터미널이 있으면 다시 띄운다. 없으면 다음 터미널을 열 때 relay 가 띄운다. 데스크탑을 까는 동안에도 떠 있으므로, 다 깔리면 `pocketop-install` 이 새로 깔린 소리까지 띄운다. 다시 띄우지는 않아 열어 둔 터미널이 끊기지 않는다.

지갑의 두 값(`payload/bin/pocketop-desktop` 의 `WALLET`)을 다시 만들 때: 빈 홈에서 `ksecretd` 를 띄우고, 아무 56바이트를 `~/.local/share/kwalletd/kdewallet.salt` 에 적고, 그것을 소금으로 빈 비밀번호의 PBKDF2-SHA512(50000번, 56바이트)를 셈해 `org.kde.ksecretd /ksecretd org.kde.KWallet pamOpen sayi kdewallet 56 <바이트들> 0` 으로 부른다. 생긴 `kdewallet.kwl` 과 소금이 그 값이다.

## 앱이 주는 것

| 무엇 | 없거나 틀리면 |
|---|---|
| 새 디스크의 마지막 4096바이트에 `pocketop: new disk <디스크의 바이트 크기>`, 나머지는 0. 보기: `pocketop: new disk 68719476736`. 줄바꿈은 없고, 크기는 4096 의 배수 | 포맷하지 않는다. `disk-unknown` |
| `time` 요청 | 처음 깔 때 기다린다. 1분 뒤 `error=clock` 을 알리고, 오면 이어 간다 |
| 커널 인자 `pocketop.lang=ko_KR.UTF-8` | `en_US.UTF-8`. 처음 깔 때만 본다 |
| 커널 인자 `pocketop.tz=Asia/Seoul` | UTC. 켤 때마다 본다 |
| 커널 인자 `pocketop.swap` (창에 스왑 자리를 줄 때만) | 폰의 램을 스왑으로 쓰지 않고 메모리를 압축해서 버틴다 |

두 디스크에 저마다 적는다. 우분투만 다시 깔 때는 `system.img` 만 새로 만들고 `home.img` 는 그대로 둔다: 홈의 파일과 설정이 남는다. 새 디스크는 앱이 `O_EXCL` 로 새로 연 바로 그 fd 에서 길이를 늘리고, 글을 적고, `fsync` 한 뒤 `system.img`, `home.img` 로 이름을 바꾼다. 있는 파일에는 어떤 길로도 적지 않는다. 게스트는 포맷이 끝나면 처음 붙이기 전에 이 글을 지운다. 그 전에 끊기면 남아 있으므로 다음에 다시 포맷하고, 포맷이 이미 끝나 있으면 글만 지운다. 크기가 디스크와 다르면 만든 뒤에 늘거나 잘린 것이라 새것으로 치지 않는다.

## 앱에 알리는 것

[사건](../../docs/avf/PROTOCOL.md#사건) 넷. 모르는 `what` 과 `error` 가 올 수 있다: 이름 그대로 보여 주거나 넘긴다.

`boot`: 디스크를 살핀 결과

| `state` | 뜻과 칸 |
|---|---|
| `ok` | `system`, `home` 이 `clean`, `repaired`, `new` 가운데 하나 |
| `checking` `repairing` | 오래 걸리는 중. `disk` 가 `system` 이나 `home`. 끄지 않는다 |
| `failed` | 켤 수 없다. `disk`, `detail`, `error`: `disk-missing`, `disk-unreadable`(읽지 못하거나 고치지 못함), `disk-unknown`(새것이라는 표시도, 우리 이름표도 없음), `disk-write`, `no-init`, `unexpected-mount`(붙이지 않은 것이 붙어 있음. 앱의 버그다) |

`install`: 까는 중. 다 깔린 뒤에도 켤 때마다 `done` 을 한 번 낸다

| 칸 | 뜻 |
|---|---|
| `state` | `running`, `retrying`(`retry_s` 초 뒤 스스로 다시 함), `failed`(껐다 켜면 이어서 다시 함), `done` |
| `step`, `of`, `what` | 1 `clock` 시계를 기다림, 2 `ubuntu` 받기, 3 `unpack` 풀기, 4 `system` 뼈대 받기, 5 `system-setup` 뼈대 깔기, 6 `desktop` 데스크탑 받기, 7 `desktop-setup` 깔기. 끊긴 적이 있으면 `system-check` 와 `desktop-check` 가 뒤따른다. 거기서 상한 꾸러미가 나오면 4 나 6 으로 돌아가 다시 받는다: 네트워크로 받는 것은 늘 2, 4, 6 이다. 5 다음부터 터미널을 쓸 수 있다 |
| `percent` | 4~7 의 그 걸음에서 |
| `bytes`, `total` | 2, 4, 6 의 받은 양과 전체 |
| `download_mb`, `disk_mb` | 처음부터 끝까지 받을 양과 디스크에 차지할 자리. 켜기 전에는 `assets/vm/system.json` 에서 읽는다 |
| `error`, `detail` | `clock`, `network`, `signature`(해시나 서명이 틀림. 4 와 6 에서는 `retrying` 으로 온다: 깔지 않고 다시 받아 본다), `space`, `disk-write`, `busy`(우분투 안에서 사람이나 다른 프로그램이 apt 를 쓰고 있다. `retrying` 으로 10초마다 다시 하고, 모두 10분을 넘으면 `failed`), `packages`, `held`(켜질 때 막아 둔 밖으로 나가는 길을 앱이 아직 열지 않았다), `blocked`(안드로이드가 앱의 네트워크를 막아 우분투도 막혀 있다). 뒤의 둘은 `retrying` 으로 10초마다 오고, 길이 열리면 1초 안에 이어 간다. 네트워크가 느리거나 끊긴 것은 `network` 다. `detail` 은 로그에만 |

- `percent` 는 1% 가 바뀔 때마다, `bytes` 는 2 에서 1초마다 온다. 다시 이어지면 relay 가 마지막 것을 바로 한 번 보낸다.
- 5 와 6 사이에 제어 연결이 한 번 끊긴다: initrd 의 relay 가 내려가고 우분투의 relay 가 뜬다. 가상 머신은 꺼지지 않는다. `done` 뒤에도 스스로 꺼지거나 다시 켜지지 않는다.
- 멈추기와 다시 하기는 요청이 따로 없다. 멈추려면 언제든 `poweroff`, 다시 하려면 끄고 켠다. 남은 걸음부터 한다. `retrying` 과 `error=clock` 은 켜 둔 채로도 스스로 이어진다.

`desktop`: `state` 가 `starting`, `up`(plasmashell 이 바탕 화면을 불러온 뒤에 KWin 이 새 장을 넘겼다), `failed`, `stopping`, `off`. `failed` 의 `error` 는 `no-picture`(KWin 이 한 장도 그리지 못했다), `no-shell`(화면은 있는데 바탕 화면이 나오지 않는다. plasmashell 을 한 번 다시 띄운 뒤에도 그렇다), `no-screen`(앱의 화면이 2분 안에 이어지지 않았다), `not-installed`(아직 다 깔리지 않았다. 다 깔리면 스스로 뜬다), `session`(본체가 갑자기 끝났다), `unit`(systemd 가 띄우지 못했다). 어느 것이든 뒤에도 기다리거나 2초에서 30초 사이로 늦추며 다시 띄우므로 늦게 `up` 이 올 수 있다. `systemctl start --no-block` 의 답이 0 이어도 뜬 것은 아니다: `up` 이나 `failed` 를 기다린다. 까닭은 `journalctl -u pocketop-desktop`.

`swap`: `pocketop.swap` 을 준 때만 온다. `state` 가 `on`(`mb` 는 크기)이거나 `failed`. `failed` 의 `error` 는 `not-attached`(앱이 120초 안에 7006 에 잇지 않았다), `swapon`(켜지 못했다). `failed` 여도 우분투는 압축 스왑으로 돈다. 자세한 것은 [vm/swap](../swap/README.md).
