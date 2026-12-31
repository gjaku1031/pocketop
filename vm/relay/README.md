# pocketop-relay

가상 머신 안 우분투와 앱을 잇는 데몬. 규약과 새 기능을 얹는 법은 [PROTOCOL.md](../../docs/avf/PROTOCOL.md).

```sh
vm/relay/build.sh                # out/arm64/pocketop-relay. 정적 실행 파일 하나
vm/relay/test.sh                 # 시험. 나머지(root, interop, qemu)는 파일 머리에
```

Go 만 있으면 된다. 바깥 모듈은 쓰지 않는다.

## 게스트에서 띄우기

```ini
[Service]
ExecStart=/run/pocketop/bin/pocketop-relay
Restart=always
RestartSec=1
KillMode=process
OOMPolicy=continue
TasksMax=infinity
```

- 앱이 띄운 프로그램은 이 서비스의 cgroup 에 산다. `KillMode=process` 가 없으면 relay 가 다시 뜰 때 앱이 `run` 으로 띄운 것까지 죽고, `OOMPolicy=continue` 가 없으면 그 가운데 하나가 메모리 부족으로 죽을 때 systemd 가 relay 까지 내린다.
- `RuntimeDirectory=pocketop` 을 쓰지 않는다. relay 가 죽을 때 systemd 가 폴더를 지워 그때까지의 사건을 잃는다.
- 사용자의 systemd 와 버스는 켜질 때 뜬다(`vm/system/disk/` 의 linger). `pty` 는 그것이 아직 없으면 띄우고 10초까지 기다린 뒤 연다. `run` 은 기다리지 않는다.
- initrd 에서도 돈다. `/etc/passwd` 가 없으면 `"user":"root"` 만 된다. `switch_root` 뒤에는 새로 띄우고, 앱은 끊긴 연결을 다시 건다. `/run` 을 그대로 옮겨야(`mount --move`) 그때까지의 사건이 남는다.
- 기대는 커널 설정: `VIRTIO_VSOCKETS`, `INPUT_UINPUT`, `UNIX98_PTYS`, 폰 파일은 `NET_9P_FD` 와 `9P_FS`. `grow` 는 `resize2fs`, 끄기는 `systemctl` 을 부른다.

## 폰 없는 시험대

`build.sh --bench amd64` 로 지으면 TCP 로 듣는 선택이 생긴다. 누구인지 묻지 않으므로 이 실행 파일은 APK 에 넣지 않는다.

```sh
pocketop-relay -tcp 0.0.0.0 -tcp-base 7000     # 7000 과 7002~7005
```

앱에서는 `TcpLink.dialer(주소, 7000)`. 파일마다 하는 일은 파일 머리의 주석에 있다.
