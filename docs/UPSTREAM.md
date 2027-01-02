# 상류 위에 얹은 고침·우회 목록

남의 코드를 고쳐 싣거나, 남의 결함을 피해 가는 것의 목록이다. 하나에 한 줄, 왜 있는지와 **무엇이 바뀌면 지우는지**를 적는다.
상류가 같은 일을 하게 되면 우리 것을 지우고 상류 것을 쓴다. 상류에 없다고 우리가 새로 만들지 않는다.
무엇을 어떤 라이선스로 싣는지는 [third-party](third-party.md) 에 있다.

U-01~U-29 는 우분투를 앱의 프로세스로 돌리던 옛 판의 것이다 (게스트 훅, Turnip, KWin). 지웠고 번호는 다시 쓰지 않는다. 원문은 [태그 v0.7.1](https://github.com/gjaku1031/pocketop/blob/v0.7.1/docs/UPSTREAM.md) 과, 그 뒤에 더한 것은 [가지 `072`](https://github.com/gjaku1031/pocketop/blob/072/docs/UPSTREAM.md) 에 있다. U-23 만 남았다.

## 쓰는 법 (판을 내기 전마다)

1. 줄마다 "지켜볼 것" 을 본다. `말:` 은 상류의 커밋 글과 이슈에서 찾을 낱말, `꾸러미:` 는 우분투 26.04 에서 판을 볼 꾸러미다.
2. "없앨 조건" 이 채워졌으면 우리 패치와 이 표의 줄을 지우고 "지울 때 돌릴 시험" 을 돌린다. 폰에서 볼 것은 그 줄의 F-번호에 있다.
3. 고침을 새로 얹거나 지울 때는 이 표와 코드 머리의 `UPSTREAM.md U-번호` 를 같이 고친다. 어긋나면 `tools/ci/upstream-ledger-check.py` 가 CI 에서 막는다.

**자리**는 저장소 뿌리부터 적는다. 한 파일에 다른 것도 있으면 `(안)` 을 붙인다.

## 목록

| id | 자리 | 무엇을 | 왜 | 상류 상태 | 없앨 조건 | 지울 때 돌릴 시험 | 지켜볼 것 |
|---|---|---|---|---|---|---|---|
| U-23 | `tools/video-decode-build/build.sh`, `tools/video-decode-build/patches/mesa.patch`, `tools/video-decode-build/patches/termux-va.patch`, `vm/video/patches/mesa-window.patch`, `vm/video/patches/termux-va-target.patch` | 영상 해독 드라이버와 데몬에 되돌아가기, 대신 보이기, 기한, 입력 검사, 소켓 권한, HEVC 참조 목록을 짐작하지 않고 슬라이스에 적기, 601 로 읽는 Chrome 에 709 장면을 601 로 고쳐 쓰기를 얹어 우리가 짓는다. `vm/video/patches` 의 둘은 그 위에 그림을 GPU 자원에 바로 쓰는 전송 방식과 AV1 의 입력 묶기를 더한다 | [ADR-0087](adr/0087-vm-video-decode.md), [F-184](FINDINGS.md#f-184), [F-185](FINDINGS.md#f-185): 데몬이 죽거나 장면이 버려지면 영상이 멎거나 오류로 끝남. [F-183](FINDINGS.md#f-183): 옵션 없는 Chrome 의 색이 틀림. [F-189](FINDINGS.md#f-189): 한 장씩 기다리는 프로그램에서 HEVC 가 풀리지 않음. [F-208](FINDINGS.md#f-208): AV1 이 열몇 장 뒤 멈춤 | termux-va·xdesk 모두 없음 (12-22). HEVC 는 xdesk 와 lfdevs 의 Mesa 가 지금도 첫 장들을 쥔다 (12-25). 색은 Chrome 의 main 도 그대로 (12-23) | 상류가 세션이 끊긴 뒤 이어 가기와 기다림의 한도를 들이거나 HEVC 의 첫 장을 쥐지 않게 되면 우리 고침에서 그만큼 뺀다. Chrome 이 제한 범위 709 에 601 을 주지 않게 되면 색 고쳐 쓰기를 뺀다 (안 빼면 거꾸로 틀린다). 고정한 커밋을 올릴 때 본다 | 폰에서 네 코덱 재생 중 데몬 죽이기·하드웨어 막기, 옵션 없는 Chrome 의 색. 서버에서는 `vm/video/test-qemu.sh` | `말:termux-va` `말:vaapi` |
| U-30 | `vm/venus/patches/mesa-0001-present-zink-wayland-now.patch` | 게스트의 Venus 가 zink 의 Wayland 창을 스레드로 미루지 않고 바로 낸다 | [F-202](FINDINGS.md#f-202): 창을 닫거나 숨긴 Qt 프로그램이 컴포지터에게 끊겨 죽음 | Mesa 26.0 이 들인 스레드(!39283) 탓이다. zink 이 스스로 미루던 것은 같은 까닭으로 상류가 껐는데(!33859) Venus 의 것은 그대로다. 26.2.8 과 12-31 의 main 까지 없고, 알려진 이슈도 찾지 못했다. 우리 고침의 대가: zink 의 Wayland 창은 `eglSwapBuffers` 가 그 장의 GPU 일이 끝나기를 기다린다 (Mesa 25 까지와 같다). 속도는 폰에서 아직 안 쟀음 | Venus 가 zink 의 창을 미루지 않거나, 표면을 없애기 전에 스레드를 기다리면 | `vm/venus/test-qemu.sh` 의 `close` | `말:venus` `말:async present` `꾸러미:mesa-vulkan-drivers` |
| U-31 | `vm/venus/patches/mesa-0002-follow-a-replaced-wl-surface.patch` | 창의 표면이 바뀌었으면 게스트의 Venus 가 옛 스왑체인을 낡은 것으로 답하고 새 표면으로 바꿔 쥔다 | [F-202](FINDINGS.md#f-202): 닫았다 다시 연 창의 그림이 없어진 표면으로 나가 프로그램이 죽음 | zink 의 결함이다. 상류에 열려 있다 ([mesa#17092](https://gitlab.freedesktop.org/mesa/mesa/-/issues/17092)). 12-31 의 main 까지 고침이 없다. zink 은 우분투의 꾸러미라 우리 드라이버에서 막는다. 빈틈: 새 표면이 주소뿐 아니라 번호까지 옛 것과 같으면 알아보지 못한다. 그런 창을 만들어 본 것은 weston 과 KWin 에서 끊기지 않았고, `wp_fifo_v1` 을 쓰는 길은 보지 못했다 | 우분투의 zink(`libgl1-mesa-dri`)에 그 이슈의 고침이 들어오면 | `vm/venus/test-qemu.sh` 의 `close` | `말:17092` `말:kopper` `꾸러미:libgl1-mesa-dri` |
| U-32 | `vm/venus/patches/mesa-0011-hide-exported-memory.patch` | 게스트의 Venus 가 내보내는 메모리마다 붙이는 `HOST_VISIBLE` 을 뗀다 | [F-203](FINDINGS.md#f-203): 창마다의 버퍼가 공유 창에 자리를 잡아 창이 차고 KWin 이 장치를 잃음 | 상류가 일부러 붙인다: virtio-gpu 는 그래야 버퍼의 주소를 호스트에 알린다. 우리 통로에서만 필요 없다. 26.2.8 과 26.2.4 가 같다 | 상류가 커널이 알리는 능력으로 가르게 되면. 떼면 버퍼가 다시 공유 창에 들 뿐 그림은 나온다 | `vm/venus/test-qemu.sh` 의 `crowd` | `말:guest vram` `말:venus` |
| U-33 | `vm/system/payload/bin/pocketop-desktop` (안), `vm/system/units/pocketop-desktop-watch.service` | KWin 이 30~60초 동안 답하지 않으면 KWin 만 죽여 `kwin_wayland_wrapper` 가 다시 띄우게 한다. 같은 감시가 렌더러가 바뀔 때도 다시 띄우는데([F-211](FINDINGS.md#f-211)), 그것은 우리 장치의 일이라 걷지 않는다 | [F-203](FINDINGS.md#f-203): 장치를 잃은 KWin 이 Zink 안에서 끝없이 돌아 데스크탑이 얼음 | Mesa 의 `zink_context_destroy` 의 결함이다. 26.2.4, 26.2.8, 01-01 의 main 이 같고 알려진 이슈는 찾지 못했다. KWin 의 감시(`WatchdogSec`)는 유닛이 켜지 않았고, 켜면 systemd 가 유닛을 통째로 내린다 | 우분투의 zink 이 장치를 잃은 뒤에도 끝나고 KWin 이 스스로 다시 뜨면. 다른 까닭의 멈춤도 받으므로 급하지 않다 | `vm/system/test.sh` 의 `desktop` (`hung-kwin-comes-back`) | `말:zink_context_destroy` `말:device lost` `꾸러미:libgl1-mesa-dri` |
| U-34 | `vm/module/patches/v4l2loopback-0001-keep-readers-off-the-next-buffers.patch` | 가짜 카메라의 모듈이 곧 덮을 버퍼를 읽는 프로그램에게 주지 않는다 | 우분투가 바빠 밀린 프로그램이 반쯤 바뀐 그림을 읽거나, 새 장 뒤에 묵은 장을 받음 ([까닭과 수치](../vm/session/camera/README.md)) | v4l2loopback 0.15.4 의 설계다. 읽는 프로그램이 쥔 버퍼를 가리지 않는다. 01-01 의 main 도 같고, 같은 증상의 이슈는 찾지 못했다 | 상류가 프로그램이 쥔 버퍼에 쓰지 않게 하거나, 밀린 프로그램에게 내줄 장의 수를 정하게 하면 | `vm/session/camera/test/run.sh` | `말:v4l2loopback` |
| U-35 | `vm/venus/patches/mesa-0012-move-ignored-plane-offsets.patch` | 면의 offset 을 무시하는 폰에서, 게스트의 Venus 가 그림 대신 메모리에 묶는 자리를 그만큼 옮긴다 | [F-207](FINDINGS.md#f-207): 폰이 해독한 영상이 통째로 초록 | 폰의 Vulkan 드라이버(Xclipse 960, SUMD)의 결함이다. 상류의 Mesa 는 Vulkan 의 약속대로 넘긴다 | Exynos 의 드라이버가 `pPlaneLayouts` 의 offset 을 지키면. 되물은 값이 달라는 것과 같으면 이 고침은 아무 일도 하지 않으므로 남아 있어도 해가 없다 | `vm/venus/test/plane.c` 를 `vm/venus/build.sh` 로 지어 폰의 우분투에서 (QEMU 의 lavapipe 는 offset 을 지켜 드러나지 않는다) | `말:drm_format_modifier` `말:venus` |
