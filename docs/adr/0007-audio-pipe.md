# 0007. 소리는 게스트 pulseaudio → 파이프 → AudioTrack

- 상태: 채택 (2026-11-27). 마이크는 2026-12-06 더함, 음량 하나·float 파이프는 2026-12-20, 화면 공유용 PipeWire 는 2026-12-29 더함

## 결정
**소리.** 게스트 pulseaudio 의 `module-pipe-sink`(48k float 스테레오, 처음에는 s16) → `/run/pocketop/audio.fifo` → 앱의 `AudioOut`(AudioTrack). PipeWire 에는 소리를 맡기지 않는다.

**마이크.** 같은 길을 거꾸로 간다: 앱의 `MicIn`(AudioRecord, 48k s16 모노) → `/run/pocketop/mic.fifo` → 게스트 `module-pipe-source`(소스 `pocketop_mic`).
- 게스트 프로그램이 그 소스를 쓰는 동안만 AudioRecord 를 연다. `pactl subscribe` 로 세고, 음량 막대는 빼고, 끌 때 2초 늦춘다. 막히면 무음을 이어 보낸다.
- 기기의 메아리·잡음 제거는 켜지 않는다. 게스트 Chrome 의 WebRTC 가 한다.
- 기본은 폰 내장 마이크다. 블루투스는 마이크 페이지에서 고른 경우에만 쓴다.

**음량.** 사람이 느끼는 음량은 하나다. 진짜 값은 폰 미디어 음량이고 게스트 출력 `pocketop` 의 음량은 그것을 비춘다 (`media/VolumeSync`·`GuestVolume`).
- 게스트 쪽 바뀜은 마이크와 같은 `pactl subscribe` 하나로 듣는다. 새 상주 프로세스는 없다.
- pulseaudio 는 출력 음량만큼 소리를 줄여 파이프에 쓴다 (pipe-sink 는 하드웨어 음량이 없다). 앱이 그 역수를 곱해 되돌린다: 폰 음량만 남는다. 16비트로 깎았다 되돌리면 작은 음량에서 잡음이 커져 파이프를 float 로 바꿨다.
- 고르지 않은 것: 게스트 출력을 늘 100% 로 되돌리기 (KDE 위젯이 폰 값을 보이지 못한다), 게스트에서만 깎고 폰 음량을 고정 (폰 단추·블루투스 음량과 따로 논다).

**화면 공유.** Wayland 의 화면 공유는 KWin → PipeWire → 브라우저로만 흐른다 ([F-190](../FINDINGS.md#f-190)). 그래서 PipeWire 서버를 화면 공유에만 띄운다 (`pocketop-screen-share`, 데스크탑의 지킴이가 띄운다).
- 소켓 이름은 `pocketop-share` 다. KWin 과 포털만 붙고(`/etc/pipewire/client.conf.d/pocketop-share.conf`), 다른 프로그램에는 전처럼 PipeWire 가 없다. 브라우저는 포털이 넘겨준 연결을 쓴다.
- WirePlumber 는 `policy` 로 띄운다: 소리 장치와 카메라를 보지 않고 연결만 잇는다. 실시간 모듈은 끈다.
- 공유하지 않을 때는 둘 다 잔다 (서버에서 0.000코어, 약 18 MB).
- 고르지 않은 것: 기본 이름으로 띄우기 (소리를 PipeWire 로 내려는 프로그램이 붙고, 작업 표시줄의 창 미리보기도 켜져 화면을 흘린다), 공유할 때만 띄우기 (KWin 이 먼저 붙어 보고 실패하면 그 공유는 끝난다. 때를 알리려면 포털이나 KWin 을 고쳐야 한다).

**avf 판** (2026-12-31). 우분투가 가상 머신에서 온전히 돌아 소리도 PipeWire 가 맡는다. 음량과 마이크의 판단은 위와 같은 코드다.
- 소리: PipeWire 의 `module-pipe-tunnel`(출력 `pocketop`) → 파이프 → `cat` → relay → 앱. 우리 프로그램은 소리가 나는 동안에도 잔다. 지금 판과 달리 게스트가 폰을 기다려 주지 않으므로 앱의 `SoundPace` 가 두 시계의 차이를 5ms 씩 넣고 뺀다.
- 마이크: 앱 → relay → `pocketop-sound` → `pw-cat` → 소스 `pocketop_mic`.
- 고르지 않은 것 (우분투 26.04 의 PipeWire 1.6.2 에서 잰 것): `module-protocol-simple` (TCP 로만 듣는다. 우분투의 다른 프로그램과 웹 페이지가 붙을 수 있다), `module-pipe-tunnel` 의 마이크 (늘 160ms 넘게 쌓아 두고 줄일 수 없다), `pw-cat` 만 쓰기 (시계가 0.5% 어긋나면 20초에 90ms 씩 늦어지고, 반대면 1024 표본씩 빠진다).

## 결과
- 모니터 스피커(HDMI)를 저절로 먼저 고르고, 폰에서 장치와 음량을 바꾼다. 데스크톱의 소리 위젯도 같은 음량을 바꾼다.
- KDE 는 PipeWire 라이브러리를 여전히 쓴다. 실시간 모듈을 꺼야 한다 ([F-04](../FINDINGS.md#f-04)).
