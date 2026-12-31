# 네트워크

폰과 다른 기기가 우분투에 닿는 길. 왜 이렇게 하는지는 [DESIGN.md](../../../docs/avf/DESIGN.md) 의 "폰의 앱과 우분투 사이의 네트워크".

| 파일 | 무엇 |
|---|---|
| `payload/net/firewall.nft`, `units/` | 우분투의 주소로 바로 들어오는 연결을 막는다. 들어오는 길은 앱의 `pocketop port` 하나다 |
| `payload/bin/pocketop-firewall-check` | 그 규칙이 서 있는지 보고, 사라졌으면 다시 세운다. 우분투의 `nftables.service` 가 비우는 것은 `units/nftables.service.d` 가 바로 메운다 |
| `payload/bin/pocketop-ssh-look` | 바깥에 열 SSH 서버가 어떻게 로그인을 받는지. 열 때와, 밖에서 연결이 올 때마다 앱이 부른다 |
| `payload/bin/pocketop-net-check` | 폰의 네트워크가 바뀐 뒤 앱이 부른다. 게이트웨이가 사라졌으면 주소를 새로 받는다 |
| `payload/bin/pocketop-remote` | 원격 통로의 프로그램 ([REMOTE.md](../../../docs/REMOTE.md)). 두 판이 같은 것을 쓴다. 시험은 `vm/session/terminal/test.sh` |
| `packages/desktop.list` | `nftables` |

```sh
vm/session/net/test/run.sh          # 진짜 앱 코드, relay, sshd, systemd-networkd. 2분. docker 와 Go
```

앱 쪽은 `net/`, 명령은 `command/PortCommands`.
