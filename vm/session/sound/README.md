# 소리와 마이크

| 파일 | 무엇 |
|---|---|
| `payload/bin/pocketop-sound` | 앱과 PipeWire 를 잇는 데몬. 소켓과 바이트는 [PROTOCOL.md](../../../docs/avf/PROTOCOL.md) 의 "소리와 마이크" |
| `disk/etc/pipewire/pipewire.conf.d/50-pocketop.conf` | 출력 `pocketop` 과 마이크 `pocketop_mic`. PipeWire 안에 두는 까닭: 출력이 PipeWire 와 함께만 사라져야, 새로 뜬 출력의 첫 음량(100% 이거나 앞서 쓰던 값)을 사람이 바꾼 음량으로 보지 않는다 |
| `user-units/` | 데몬의 유닛. `ubuntu` 가 들어오면 뜬다 |
| `packages/desktop.list` | `pactl`, `pw-cat`, `pw-link` |

```sh
vm/session/sound/test/run.sh          # 진짜 PipeWire 와 relay, 5분. docker 와 Go
```

앱 쪽은 `gui/DesktopSound`, `gui/SoundPace`, `guest/AvfGuest` 의 `microphone`. 왜 이 길인지는 [ADR-0007](../../../docs/adr/0007-audio-pipe.md).
