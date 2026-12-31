# 카메라

우분투의 프로그램은 `/dev/video0` 을 보통 USB 카메라처럼 쓴다. 진짜 카메라는 폰의 것이고, 프로그램이 찍는 동안만 켜진다.

| 파일 | 무엇 |
|---|---|
| `payload/bin/pocketop-camera` | 커널의 v4l2loopback 과 앱을 잇는 데몬. 소켓과 바이트는 [PROTOCOL.md](../../../docs/avf/PROTOCOL.md) 의 "카메라" |
| `units/` | 데몬의 유닛. 모듈도 여기서 넣는다. 데스크탑이 없어도 뜬다 |

앱 쪽은 두 판이 함께 쓰는 `camera/` 다. 카메라 고르기, 허용, 가로·세로, 머리줄이 지금 판과 같다.

## 왜 이렇게 했나

- **V4L2 인 까닭**: Chrome 159 는 PipeWire 의 카메라를 기본으로 보지 않고(`kWebRtcPipeWireCamera` 꺼짐) `/dev/video*` 를 연다.
- **색이 full range 가 아닌 까닭**: 폰의 카메라는 0~255 로 주지만 Chrome 159 는 V4L2 장치가 말한 범위를 보지 않고 늘 16~235 로 읽는다(`v4l2_capture_delegate.cc`). 그대로 주면 어두운 곳은 까맣게, 밝은 곳은 하얗게 뭉갠다. 앱이 옮겨서 보낸다 (`cpp/camera_range.h`).
- **늘 켜 두는 까닭**: v4l2loopback 은 `exclusive_caps=1` 에서 쓰는 쪽이 켜져 있는 동안만 카메라라고 답한다. Chrome 은 카메라이면서 출력이기도 한 장치를 거르므로 이 설정이 있어야 한다. 쉬는 동안 데몬은 잠들어 있고 메모리는 버퍼 여섯 장과 받는 자리 한 장(9.7MB)이 든다.
- **언제 켜지나**: 프로그램이 `STREAMON` 을 할 때 모듈이 사건을 준다. 목록을 보거나 장치를 여는 것은 사건이 아니다. 그만둔 것은 1초 뒤에 앱에 알린다: Chrome 은 그림이 1초 없으면(우분투가 잠깐 멎었을 때) 스스로 껐다 켜는데, 그때마다 폰의 카메라를 다시 열면 회의의 그림이 끊긴다.
- **버퍼가 여섯이고 모듈을 고친 까닭**: 프로그램이 `mmap` 으로 보는 것이 데몬이 쓰는 그 버퍼이고, v4l2loopback 은 누가 어느 버퍼를 읽는지 가리지 않는다. 우분투가 바빠 세 장쯤 밀린 프로그램은 데몬이 덮는 중이거나 이미 덮은 버퍼를 받아, 반쯤 바뀐 그림을 읽거나 새 장 뒤에 묵은 장을 받았다. 막는 것이 셋이다.
  - 모듈은 끝의 세 버퍼를 주지 않는다 ([패치](../../module/patches/v4l2loopback-0001-keep-readers-off-the-next-buffers.patch)). 아직 안 읽은 장이 셋까지는 하나도 빠뜨리지 않고, 더 밀렸으면 가장 새 장으로 건너뛴다.
  - 데몬은 앱의 그림을 따로 다 받은 뒤 한 번에 옮긴다. 바로 받으면 받는 동안 내내 반쯤 바뀐 버퍼가 있다.
  - 버퍼는 여섯이다. 넷이면 안 읽은 장이 둘만 돼도 건너뛰어, 부하가 있을 때 30fps 의 300장에서 7~71장을 버렸다.
  - 남는 것: 프로그램이 한 장을 읽는 도중에 두 장 시간(66ms) 넘게 멎으면 찢어질 수 있다.

한 번에 한 프로그램만 찍는다. 둘째는 `EBUSY` 를 받는다. 보통의 카메라도 그렇다.

## 시험

```sh
vm/session/camera/test/run.sh        # 우리 커널이 든 QEMU, 6분. 먼저 vm/kernel/build.sh 와 vm/module/build.sh
```

`test/desktop.py` 는 진짜 KDE 와 Chrome 에서 `getUserMedia` 와 화면 공유를 본다. 데스크탑이 1280x800 으로 떠 있고 Chrome 이 깔린 가상 머신(`vm/system/test` 의 `Machine`)이 있어야 하고 30분쯤 걸려 CI 에서는 돌리지 않는다. 데스크탑은 `run.py` 의 `stage_desktop` 처럼 `D3D_ALWAYS_SOFTWARE=1` 로 띄운다: 없으면 KDE 가 GPU 의 길 대신 CPU 로 그려, 창을 닫을 때의 죽음([F-202](../../../docs/FINDINGS.md#f-202)) 같은 것을 못 본다.

## 화면 공유

새로 넣은 것이 없다. KWin, `xdg-desktop-portal-kde`, PipeWire 가 우분투의 것 그대로 된다. KWin 이 그린 장은 dmabuf 로 Chrome 에 간다.
