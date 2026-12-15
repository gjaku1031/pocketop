# 0007. 소리는 게스트 pulseaudio → 파이프 → AudioTrack

- 상태: 채택 (2026-11-27). 마이크는 2026-12-06 더함

## 결정
**소리.** 게스트 pulseaudio 의 `module-pipe-sink`(48k s16 스테레오) → `/run/pocketop/audio.fifo` → 앱의 `AudioOut`(AudioTrack). PipeWire 서버는 쓰지 않는다.

**마이크.** 같은 길을 거꾸로 간다: 앱의 `MicIn`(AudioRecord, 48k s16 모노) → `/run/pocketop/mic.fifo` → 게스트 `module-pipe-source`(소스 `pocketop_mic`).
- 게스트 프로그램이 그 소스를 쓰는 동안만 AudioRecord 를 연다. `pactl subscribe` 로 세고, 음량 막대는 빼고, 끌 때 2초 늦춘다. 막히면 무음을 이어 보낸다.
- 기기의 메아리·잡음 제거는 켜지 않는다. 게스트 Chrome 의 WebRTC 가 한다.
- 기본은 폰 내장 마이크다. 블루투스는 마이크 페이지에서 고른 경우에만 쓴다.

## 결과
- 모니터 스피커(HDMI)를 저절로 먼저 고르고, 폰에서 장치와 음량을 바꾼다.
- KDE 는 PipeWire 라이브러리를 여전히 쓴다. 실시간 모듈을 꺼야 한다 ([F-04](../FINDINGS.md#f-04)).
