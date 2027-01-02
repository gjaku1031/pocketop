# vm/video: 가상 머신의 영상 해독과 인코딩

우분투의 프로그램(Chrome, ffmpeg)이 VA-API 로 영상을 풀면 폰의 영상 칩(MediaCodec)이 푼다. 왜 이 길인지는 [ADR-0087](../../docs/adr/0087-vm-video-decode.md).

```text
게스트  프로그램 ─ VA 드라이버 ─(압축된 바이트와 "이 장은 자원 N 에")─ /run/pocketop/video.sock ─ relay ─ vsock 7004
앱      :video  데몬(termux-va) ─ MediaCodec ─ 그림 ─(한 번 쓰기)─▶ 자원 N 의 메모리 ◀─(파일로 빌림)─ :gpu  렌더러
게스트  프로그램의 GPU(Venus)가 자원 N 을 그대로 읽는다. 게스트의 CPU 와 공유 창은 그림을 만지지 않는다
```

| 자리 | 무엇 |
|---|---|
| `patches/mesa-window.patch` | 드라이버: 표면을 GPU 모듈의 자원으로 잡고, 그 번호를 데몬에 말한다. AV1 의 입력 묶기 (F-208) |
| `patches/termux-va-target.patch` | 데몬: 그림을 그 자원에 쓴다. 자원의 크기와 면의 자리를 다시 견준다. 요즘의 해독기를 답한다 |
| `patches/mesa-with-encode.patch` | 드라이버: H.264 만들기(`VAEntrypointEncSlice`). `TERMUX_VA_ENCODE=1` 이 있을 때만 알린다 |
| `patches/termux-va-with-encode.patch` | 데몬: 인코더를 자원 방식에 잇는다. 앱이 허락할 때만(`tva_encode_allow`), 칩의 것만 연다 |
| `host/video_jni.c` | 앱의 `:video` 프로세스(`gui/VideoService`)가 부르는 것 |
| `host/video-host.c` | 같은 일을 리눅스에서 한다. 시험에서만 쓴다 |
| `phone/` | 폰의 셸에서 재는 프로그램: `vtest`(빠르기), `vunits`(AV1 의 입력), `venc`(인코더의 지연, 비트레이트, 열쇠 장면) |
| `test/` | QEMU 에서 도는 시험. `lavc-mediandk.c` 가 libavcodec 으로 MediaCodec 을 흉내 낸다 |

- 고침은 지금 판의 드라이버와 데몬(`tools/video-decode-build`) 위에 얹는다. 전송 방식 하나를 더할 뿐이고 `TERMUX_VA_GPU_BACKEND=window` 가 없으면 지금 판과 같다. 상류의 커밋도 거기서 읽는다.
- 켜고 끄는 것은 [`vm/session/video/`](../session/README.md) 의 `pocketop-video` 다.

```sh
vm/video/build.sh          # 드라이버와 데몬 (처음 4코어에서 10분쯤)
vm/video/build.sh host     # 시험용 데몬
vm/video/test-qemu.sh      # 네 코덱, GPU 가 읽은 그림, 메모리가 모자랄 때, 데몬이 없을 때
vm/video/test-qemu.sh encode   # ffmpeg 이 H.264 를 만든다. 4분쯤
vm/video/test-qemu.sh chrome   # 실행 옵션 없는 Chrome. 30분쯤
# Chrome 의 회의: 한 쪽 안에서 보내고 받는다 (test/rtc.js). 4분쯤
WAYS=hw SECS=16 VIDEOS=rtc:h264:1280x720:30:1500:drawn ENCODE=1 \
  CHROME_ARGS=--enable-features=AcceleratedVideoEncoder,--allow-loopback-in-peer-connection vm/video/test-qemu.sh chrome
```

패치를 고칠 때: 지은 뒤 남는 `vm/build/video/{mesa,termux-va}` 는 커밋이 없는 펼친 폴더다. 상류를 따로 받아 지금 판의 패치까지 커밋한 뒤 그 위에서 고치고, `git diff` 를 패치 파일의 머리말 아래에 적는다.
