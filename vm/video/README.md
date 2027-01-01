# 가상 머신의 영상 해독 (시제품)

우분투의 프로그램(Chrome, ffmpeg)이 VA-API 로 영상을 풀면 폰의 영상 칩(MediaCodec)이 푼다. 아직 앱에도 지금 판의 부품에도 들어 있지 않다.

```text
게스트  Chrome ─ VA 드라이버 ─(압축된 바이트와 "이 장은 자원 N 에")─ /run/pocketop/video.sock ─ relay ─ vsock 7004
앱      :video  데몬(termux-va) ─ MediaCodec ─ 그림 ─(한 번 쓰기)─▶ 자원 N 의 메모리 ◀─(파일로 빌림)─ :gpu  렌더러
게스트  Chrome 의 GPU(Venus)가 자원 N 을 그대로 읽는다. 게스트의 CPU 와 공유 창은 그림을 만지지 않는다
```

- `patches/mesa-window.patch`, `patches/termux-va-target.patch`: 지금 판의 드라이버와 데몬(`tools/video-decode-build`, 판 3) 위에 얹는다. 자원으로 보내는 전송 방식 하나(`XFER_TARGET`)를 더할 뿐이고, 켜지 않으면 지금 판과 같다. GPL-3.0-or-later.
- `host/video-host.c`: 앱의 `:video` 프로세스가 할 일. GPL-3.0-or-later.
- `test/`: QEMU 에서 처음부터 끝까지 돌리는 시험. `test/lavc-mediandk.c` 는 libavcodec 으로 MediaCodec 을 흉내 낸다.
