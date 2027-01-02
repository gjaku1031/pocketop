# 상류 위에 얹은 고침·우회 목록

남의 코드를 고쳐 싣거나, 남의 결함을 피해 가는 것의 목록이다. 하나에 한 줄, 왜 있는지와 **무엇이 바뀌면 지우는지**를 적는다.
상류가 같은 일을 하게 되면 우리 것을 지우고 상류 것을 쓴다. 상류에 없다고 우리가 새로 만들지 않는다.
무엇을 어떤 라이선스로 싣는지는 [third-party](third-party.md) 에 있다.

U-01~U-29 는 우분투를 앱의 프로세스로 돌리던 옛 판의 것이다 (게스트 훅, Turnip, KWin). 지웠고 번호는 다시 쓰지 않는다. 원문은 [태그 v0.7.1](https://github.com/gjaku1031/pocketop/blob/v0.7.1/docs/UPSTREAM.md) 과, 그 뒤에 더한 것은 [가지 `072`](https://github.com/gjaku1031/pocketop/blob/072/docs/UPSTREAM.md) 에 있다. U-23 만 남았다.

## 쓰는 법 (판을 내기 전마다)

1. `tools/upstream/watch.py` 를 돌린다. 상류마다 고정한 판 뒤로 새 판이 나왔는지, 우리 패치가 만지는 파일이 바뀌었는지, 보안 고침이 있는지를 보고, 아래 표의 줄마다 `볼 것`·`알림`·`그대로` 를 붙인다. 받기만 한다: 아무것도 고치지 않고 상류에 글을 남기지 않는다. 처음에는 몇 분, 그 뒤로는 1~2분.
2. `볼 것` 을 읽고 올릴지 정한다. 보안 고침은 낱말로 찾으므로 빠질 수 있다: 새 판이 있으면 그 판의 글도 읽는다. 살펴보니 우리에게 닿지 않는 취약점은 까닭과 함께 `tools/upstream/upstreams.py` 의 `judged` 에 적는다.
3. 폰의 펌웨어가 바뀌었으면 [폰의 펌웨어](#폰의-펌웨어) 를 본다.
4. "없앨 조건" 이 채워졌으면 우리 패치와 아래 표의 줄을 지우고 "지울 때 돌릴 시험" 을 돌린다. 폰에서 볼 것은 그 줄의 F-번호에 있다.
5. 고침을 새로 얹거나 지울 때는 아래 표와 코드 머리의 `UPSTREAM.md U-번호` 를 같이 고친다. 저장소의 `.patch` 는 모두 표에 줄이 있어야 한다. 어긋나면 `tools/ci/upstream-ledger-check.py` 가 CI 에서 막는다.

## 기대는 상류

중요한 것부터. 정확한 판은 "고정한 자리" 의 파일에 있다. 상류를 더하거나 빼면 `tools/upstream/upstreams.py` 도 고친다.

| 상류 | 무엇에 쓰나 | 고정한 자리 | 따라가는 법 |
|---|---|---|---|
| AVF 와 삼성의 펌웨어 | 가상 머신을 돌린다 | 없음. 폰에 깔린 것을 쓴다 | [폰의 펌웨어](#폰의-펌웨어) |
| Mesa, virglrenderer | 게스트의 Venus 드라이버와 앱의 렌더러 | `vm/venus/SOURCE` | Mesa 는 안정판, virglrenderer 는 main 의 커밋 |
| 리눅스 커널 | 게스트의 커널 | `vm/kernel/SOURCE` | 6.12 장기 지원판. 나올 때마다 취약점 고침이 들어 있다 |
| 우분투 26.04 와 KDE | 게스트의 시스템 | `vm/system/SOURCE`, `vm/system/sources.txt`, `vm/Dockerfile` 의 날짜 | 깔린 우분투는 `apt` 로 스스로 오른다. 우리가 올릴 것은 바탕 파일, initrd 의 프로그램, 시험하는 날짜 |
| Artemis, moonlight-common-c | 게임 스트리밍 | `android/moonlight/UPSTREAM.md` | Artemis 는 멈춰 있어 고침은 본가에서 골라 옮긴다 |
| n2ray 의 Mesa·xdesk·termux-va | 게스트의 영상 해독 | `tools/video-decode-build/build.sh` | 셋이 한 벌이다. 하나만 올리지 않는다 |
| Ghostty | 폰 터미널 | `android/third_party/ghostty-vt/UPSTREAM.md` | `vt-` 태그 |
| v4l2loopback | 게스트의 카메라 | `vm/module/SOURCE` | 태그 |
| adb (android-tools) | 앱이 이 폰의 무선 디버깅에 붙는다 | `tools/adb-build/build.sh` | 태그. 안에 든 brotli·lz4·zstd·protobuf 도 본다 |
| OpenSSL, Opus, OkHttp, Bouncy Castle, JCodec, hiddenapibypass, Go | 앱과 중계 데몬의 부품 | `build.gradle`, `openssl/build.sh`, `.github/workflows/` | 새 판과 알려진 취약점만 본다 |

## 폰의 펌웨어

받아서 견줄 곳이 없다. One UI 나 안드로이드의 판, 보안 패치가 오르면 그 폰에서 본다.

- **켜지는가**: `pocketop vm status`. 비보호 VM 을 여전히 지원한다고 답하는지(`ro.boot.hypervisor.vm.supported`), 가상 머신을 만드는 숨은 API 가 막히거나 꼴이 바뀌지 않았는지. 안드로이드의 큰 판이 오를 때 깨지기 쉽다.
- **커널 (`uname -r`)**: 삼성의 하이퍼바이저 드라이버(Halla)는 게스트의 메모리를 64칸에 적으며 칸 수를 보지 않았고, 2026-06 에 [고쳤다](https://android.googlesource.com/kernel/common/+/c689b03c8e9f). S26+ 에서 본 커널은 6.12.69 였다. 이 고침이 든 펌웨어가 오면 2048MB 의 [한도](avf/DESIGN.md#기준-폰과-메모리)를 다시 잴 까닭이 된다. 멎는 까닭이 그것이라고 확인하지는 않았고, 재는 것은 폰이 통째로 멎을 수 있는 시험이라 사용자가 정한다.
- **아래 표의 `폰:` 줄**: 그 결함이 고쳐졌으면 우리 우회를 걷는다. GPU 드라이버가 바뀌었으면 `pocketop vm log` 의 `VK|` 줄을 전의 것과 견준다.

## 우리 고침

"지켜볼 것" 은 넷이다. `말:` 은 그 상류의 새 커밋 제목에서 찾을 낱말, `이슈:` 는 닫히는지 볼 이슈나 PR, `꾸러미:` 는 우분투에서 판을 볼 꾸러미, `폰:` 은 폰의 펌웨어에서 손으로 볼 것이다.
**자리**는 저장소 뿌리부터 적는다. 한 파일에 다른 것도 있으면 `(안)` 을 붙인다.

| id | 자리 | 무엇을 | 왜 | 상류 상태 | 없앨 조건 | 지울 때 돌릴 시험 | 지켜볼 것 |
|---|---|---|---|---|---|---|---|
| U-23 | `tools/video-decode-build/build.sh`, `tools/video-decode-build/patches/mesa-target.patch`, `tools/video-decode-build/patches/mesa.patch`, `tools/video-decode-build/patches/termux-va.patch`, `vm/video/patches/mesa-window.patch`, `vm/video/patches/termux-va-target.patch` | 영상 해독 드라이버와 데몬에 되돌아가기, 대신 보이기, 기한, 입력 검사, 소켓 권한, HEVC 참조 목록을 짐작하지 않고 슬라이스에 적기, 601 로 읽는 Chrome 에 709 장면을 601 로 고쳐 쓰기를 얹어 우리가 짓는다. `vm/video/patches` 의 둘은 그 위에 그림을 GPU 자원에 바로 쓰는 전송 방식과 AV1 의 입력 묶기를 더한다 | [ADR-0087](adr/0087-vm-video-decode.md), [F-184](FINDINGS.md#f-184), [F-185](FINDINGS.md#f-185): 데몬이 죽거나 장면이 버려지면 영상이 멎거나 오류로 끝남. [F-183](FINDINGS.md#f-183): 옵션 없는 Chrome 의 색이 틀림. [F-189](FINDINGS.md#f-189): 한 장씩 기다리는 프로그램에서 HEVC 가 풀리지 않음. [F-208](FINDINGS.md#f-208): AV1 이 열몇 장 뒤 멈춤 | termux-va·xdesk 모두 없음 (12-22). HEVC 는 xdesk 와 lfdevs 의 Mesa 가 지금도 첫 장들을 쥔다 (12-25). 색은 Chrome 의 main 도 그대로 (12-23) | 상류가 세션이 끊긴 뒤 이어 가기와 기다림의 한도를 들이거나 HEVC 의 첫 장을 쥐지 않게 되면 우리 고침에서 그만큼 뺀다. Chrome 이 제한 범위 709 에 601 을 주지 않게 되면 색 고쳐 쓰기를 뺀다 (안 빼면 거꾸로 틀린다). 고정한 커밋을 올릴 때 본다 | 폰에서 네 코덱 재생 중 데몬 죽이기·하드웨어 막기, 옵션 없는 Chrome 의 색. 서버에서는 `vm/video/test-qemu.sh` | `말:hevc` `말:stall` `말:bt709` |
| U-30 | `vm/venus/patches/mesa-0001-present-zink-wayland-now.patch` | 게스트의 Venus 가 zink 의 Wayland 창을 스레드로 미루지 않고 바로 낸다 | [F-202](FINDINGS.md#f-202): 창을 닫거나 숨긴 Qt 프로그램이 컴포지터에게 끊겨 죽음 | Mesa 26.0 이 들인 스레드(!39283) 탓이다. zink 이 스스로 미루던 것은 같은 까닭으로 상류가 껐는데(!33859) Venus 의 것은 그대로다. 26.2.8 과 12-31 의 main 까지 없고, 알려진 이슈도 찾지 못했다. 우리 고침의 대가: zink 의 Wayland 창은 `eglSwapBuffers` 가 그 장의 GPU 일이 끝나기를 기다린다 (Mesa 25 까지와 같다). 속도는 폰에서 아직 안 쟀음 | Venus 가 zink 의 창을 미루지 않거나, 표면을 없애기 전에 스레드를 기다리면 | `vm/venus/test-qemu.sh` 의 `close` | `말:async present` `말:presentation thread` `꾸러미:mesa-vulkan-drivers` |
| U-31 | `vm/venus/patches/mesa-0002-follow-a-replaced-wl-surface.patch` | 창의 표면이 바뀌었으면 게스트의 Venus 가 옛 스왑체인을 낡은 것으로 답하고 새 표면으로 바꿔 쥔다 | [F-202](FINDINGS.md#f-202): 닫았다 다시 연 창의 그림이 없어진 표면으로 나가 프로그램이 죽음 | zink 의 결함이다. 상류에 열려 있다 ([mesa#17092](https://gitlab.freedesktop.org/mesa/mesa/-/issues/17092)). 12-31 의 main 까지 고침이 없다. zink 은 우분투의 꾸러미라 우리 드라이버에서 막는다. 빈틈: 새 표면이 주소뿐 아니라 번호까지 옛 것과 같으면 알아보지 못한다. 그런 창을 만들어 본 것은 weston 과 KWin 에서 끊기지 않았고, `wp_fifo_v1` 을 쓰는 길은 보지 못했다 | 우분투의 zink(`libgl1-mesa-dri`)에 그 이슈의 고침이 들어오면 | `vm/venus/test-qemu.sh` 의 `close` | `이슈:https://gitlab.freedesktop.org/mesa/mesa/-/issues/17092` `꾸러미:libgl1-mesa-dri` |
| U-32 | `vm/venus/patches/mesa-0011-hide-exported-memory.patch` | 게스트의 Venus 가 내보내는 메모리마다 붙이는 `HOST_VISIBLE` 을 뗀다 | [F-203](FINDINGS.md#f-203): 창마다의 버퍼가 공유 창에 자리를 잡아 창이 차고 KWin 이 장치를 잃음 | 상류가 일부러 붙인다: virtio-gpu 는 그래야 버퍼의 주소를 호스트에 알린다. 우리 통로에서만 필요 없다. 26.2.8 과 26.2.4 가 같다 | 상류가 커널이 알리는 능력으로 가르게 되면. 떼면 버퍼가 다시 공유 창에 들 뿐 그림은 나온다 | `vm/venus/test-qemu.sh` 의 `crowd` | `말:guest vram` `말:guest_vram` |
| U-33 | `vm/system/payload/bin/pocketop-desktop` (안), `vm/system/units/pocketop-desktop-watch.service` | KWin 이 30~60초 동안 답하지 않으면 KWin 만 죽여 `kwin_wayland_wrapper` 가 다시 띄우게 한다 | [F-203](FINDINGS.md#f-203): 장치를 잃은 KWin 이 Zink 안에서 끝없이 돌아 데스크탑이 얼음 | Mesa 의 `zink_context_destroy` 의 결함이다. 26.2.4, 26.2.8, 01-01 의 main 이 같고 알려진 이슈는 찾지 못했다. KWin 의 감시(`WatchdogSec`)는 유닛이 켜지 않았고, 켜면 systemd 가 유닛을 통째로 내린다 | 우분투의 zink 이 장치를 잃은 뒤에도 끝나고 KWin 이 스스로 다시 뜨면. 다른 까닭의 멈춤도 받으므로 급하지 않다 | `vm/system/test.sh` 의 `desktop` (`hung-kwin-comes-back`) | `말:zink_context_destroy` `말:device lost` `꾸러미:libgl1-mesa-dri` |
| U-34 | `vm/module/patches/v4l2loopback-0001-keep-readers-off-the-next-buffers.patch` | 가짜 카메라의 모듈이 곧 덮을 버퍼를 읽는 프로그램에게 주지 않는다 | 우분투가 바빠 밀린 프로그램이 반쯤 바뀐 그림을 읽거나, 새 장 뒤에 묵은 장을 받음 ([까닭과 수치](../vm/session/camera/README.md)) | v4l2loopback 0.15.4 의 설계다. 읽는 프로그램이 쥔 버퍼를 가리지 않는다. 01-01 의 main 도 같고, 같은 증상의 이슈는 찾지 못했다 | 상류가 프로그램이 쥔 버퍼에 쓰지 않게 하거나, 밀린 프로그램에게 내줄 장의 수를 정하게 하면 | `vm/session/camera/test/run.sh` | `말:overwrit` `말:reader` |
| U-35 | `vm/venus/patches/mesa-0012-move-ignored-plane-offsets.patch` | 면의 offset 을 무시하는 폰에서, 게스트의 Venus 가 그림 대신 메모리에 묶는 자리를 그만큼 옮긴다 | [F-207](FINDINGS.md#f-207): 폰이 해독한 영상이 통째로 초록 | 폰의 Vulkan 드라이버(Xclipse 960, SUMD)의 결함이다. 상류의 Mesa 는 Vulkan 의 약속대로 넘긴다 | Exynos 의 드라이버가 `pPlaneLayouts` 의 offset 을 지키면. 되물은 값이 달라는 것과 같으면 이 고침은 아무 일도 하지 않으므로 남아 있어도 해가 없다 | `vm/venus/test/plane.c` 를 `vm/venus/build.sh` 로 지어 폰의 우분투에서 (QEMU 의 lavapipe 는 offset 을 지켜 드러나지 않는다) | `폰:Exynos 의 Vulkan 드라이버` `말:plane offset` |
| U-36 | `vm/kernel/patches/0001-pocketop-window.patch` | 앱이 내준 메모리의 자리를 게스트 커널이 처음부터 비워 두고 `/dev/pocketop-window` 로 내준다 | 삼성의 하이퍼바이저 드라이버는 GPU 가 준 버퍼를 VM 에 붙이지 못한다. 그래서 앱의 메모리를 RAM 의 끝에 놓고 함께 본다 ([공유 창](../vm/kernel/README.md#공유-창-패치-0001)) | 우리 통로의 것이라 상류에 올 자리가 없다. AVF 에는 앱의 메모리를 게스트와 나누는 공개된 길이 없다 | AVF 가 앱과 게스트가 함께 보는 메모리를 공개된 API 로 주고, 그것을 GPU 드라이버가 들일 수 있으면 | `vm/kernel/test-qemu.sh`, `vm/venus/test-qemu.sh` | `폰:함께 보는 메모리의 API` |
| U-37 | `vm/kernel/patches/0002-mmio-no-wzr.patch` | 게스트 커널이 장치에 쓰는 0 을 `wzr` 로 쓰지 않는다 | S26 에서 그 0 이 다른 값으로 도착해 부팅이 멈춤 ([까닭](../vm/kernel/README.md#폰에서-겪은-것)) | 삼성 하이퍼바이저(Halla)의 결함으로 추론한다. 비공개라 소스로는 확인하지 못했다. 상류의 커널은 잘못이 없다. 안드로이드 17 은 아직 안 봤음 | 폰의 Halla 가 `str wzr` 를 0 으로 넘기면. 패치를 뺀 커널이 그 펌웨어의 폰에서 켜지는지로 안다. 옛 펌웨어의 폰도 받치는 동안에는 남긴다 | `vm/kernel/check.py`, 폰에서 부팅 | `폰:Halla 의 장치 쓰기` |
| U-38 | `vm/kernel/patches/0003-9p-kvmalloc.patch` | 9P 의 버퍼를 이어진 메모리로 못 얻으면 흩어진 것으로 받는다 | 메모리가 조각나면 폰의 파일을 읽고 쓰기가 `Cannot allocate memory` 로 실패함 ([까닭](../vm/kernel/README.md#9p-의-버퍼-패치-0003)) | 상류의 커밋 `e21d451a82f3`(6.19-rc1)을 그대로 옮긴 것. 6.12.124 와 6.18.y 에는 없다 (12-31) | 6.12.y 에 이 커밋이 들어오거나 커널을 6.19 뒤의 줄기로 올리면. 들어온 판에서는 패치가 얹히지 않아 빌드가 멈춘다 | `vm/phonefiles/test.sh` | `말:kvmalloc for message buffers` |
| U-39 | `vm/venus/patches/virglrenderer-0001-host-range.patch` | 앱의 렌더러가 부르는 쪽 메모리의 조각(공유 창)을 자원으로 받아 드라이버에 들인다. 창에서 온 명령은 베낀 뒤 해석한다 | 위 U-36 과 같다: GPU 의 버퍼를 VM 에 붙일 수 없어 방향을 뒤집었다 ([까닭](../vm/venus/README.md#까닭이-있는-선택)) | 상류도 호스트의 메모리를 드라이버에 들이지만(`a0c6269`, 2026-12-14, 고정한 커밋에 있다) 렌더러가 스스로 잡은 것만이다. 밖에서 받는 자원은 dma-buf·shm·AHardwareBuffer 뿐이다 (01-02 의 main 까지) | 상류가 부르는 쪽의 메모리를 자원으로 받는 길을 내거나, U-36 이 없어지면 | `vm/venus/test-host.sh`, `vm/venus/test-qemu.sh` | `말:host pointer` `말:external_memory_host` |
| U-40 | `vm/venus/patches/virglrenderer-0002-stop-ring-monitor-first.patch` | 컨텍스트를 없앨 때 링 감시 스레드를 먼저 멈춘다 | 감시 스레드가 놓은 링과 없앤 잠금을 만진다. Bionic 은 없앤 잠금을 잡으면 앱을 끝냄 | 상류의 결함이다. 01-02 의 main 까지 그대로 | 상류가 `vkr_context_destroy` 에서 링보다 감시 스레드를 먼저 끝내면 | `vm/venus/test-host.sh`, `vm/venus/test-qemu.sh` 의 `churn` | `말:ring monitor` `말:ring_monitor` |
| U-41 | `vm/venus/patches/virglrenderer-0003-do-not-miss-ring-wakeups.patch` | 깨어 있을 때 받은 알림도 그때부터 `idle_timeout` 동안 링을 깨워 두고, 할 일을 두고 자는 링을 감시 스레드가 깨운다 | 게스트의 Mesa 와 렌더러가 알림을 서로 한 번씩 건너뛰어 프로그램이 영원히 멈춤 (QEMU 에서 50~60번에 한 번) | 상류의 결함이다. Mesa 와 virglrenderer 모두 01-02 의 main 까지 그대로 | 게스트의 Mesa 가 잠든 링에는 늘 알리거나, 렌더러가 잠들기 전의 알림을 버리지 않으면 | `vm/venus/test-qemu.sh` 의 `multi`, `churn` | `말:idle_timeout` `말:notify` `말:wakeup` |
| U-42 | `vm/venus/patches/virglrenderer-0004-ring-idle-floor.patch` | 링 스레드가 자기 전에 깨어 있는 가장 짧은 시간을 앱이 정한다 (`ring_idle_us`) | Mesa 가 정한 1ms 는 한 박자보다 짧아 장마다 깨우는 일이 생김. 폰에서 견줘 볼 설정이다 | 상류에서는 게스트가 정하고 렌더러가 고칠 수 없다 | 폰에서 재어 기본값(1000)으로 충분하다고 정하거나, 상류가 렌더러 쪽의 설정을 내면 | `vm/venus/test-qemu.sh` 의 `beat` | `말:idle_timeout` |
| U-43 | `vm/venus/patches/virglrenderer-0005-host-range-dmabuf.patch` | 화면의 버퍼를 앞세운 조각은 그 dma-buf 를 들여 게스트가 화면의 버퍼에 바로 그린다 | 복사 없이 내는 길(`direct`)에 쓴다 ([화면](../vm/venus/README.md#화면)) | 상류가 2026-12-14 에 AHardwareBuffer 를 자원으로 받게 됐다(`d075567`, `8b5ac35`, 고정한 커밋에 있다). 공유 창의 조각과 화면의 버퍼를 한 자원으로 묶는 길은 없다 | `direct` 를 걷거나, 화면의 버퍼를 상류의 AHardwareBuffer 자원으로 넘겨도 되면. 아직 해 보지 않았다 | `vm/venus/test-qemu.sh` 의 `direct` | `말:dma_buf` `말:dma-buf` |
| U-44 | `vm/venus/patches/virglrenderer-0006-wait-for-scanout.patch` | 화면이 아직 읽는 버퍼에 쓰는 제출을 놓일 때까지 붙잡는다 | `direct` 에서 보이는 중인 그림을 덮어 화면이 찢어짐 | 우리 통로의 것이라 상류에 없다 | `direct` 를 걷거나, 게스트의 KWin 이 놓임을 알리는 울타리를 스스로 기다리게 되면 | `vm/venus/test-qemu.sh` 의 `direct`, `vm/venus/test-host.sh` 의 `null-submit`, `null-execute` | `말:scanout` |
| U-45 | `vm/venus/patches/virglrenderer-0007-keep-resources-alive.patch` | 자원에 참조 수를 두어 링 스레드가 쓰는 동안 놓지 않는다 | 규약을 직접 말하는 프로그램 하나가 놓은 메모리를 읽고 쓰게 해 앱이 죽고 우분투의 화면이 모두 꺼짐 | 상류의 결함이다. `vkr_context_get_resource` 가 잠금을 푼 뒤 맨 포인터를 준다. 01-02 의 main 까지 그대로 | 상류가 찾은 자원을 쥔 채 돌려주면 | `vm/venus/test-host.sh` 의 `detach-while-used` | `말:get_resource` `말:refcount` `말:use-after-free` |
| U-46 | `vm/venus/patches/virglrenderer-0008-hidden-resource-types.patch` | 창 밖의 자원은 CPU 로 볼 수 없는 메모리 종류로만 들이게 답한다 | `HOST_VISIBLE` 을 고른 프로그램의 `vkMapMemory` 가 실패함 ([창 밖의 자원](../vm/venus/PROTOCOL.md#창-밖의-자원)) | 우리 통로의 것이라 상류에 없다 | U-32 와 함께 창 밖의 자원을 걷으면 | `vm/venus/test-host.sh` 의 `outside`, `vm/venus/test-qemu.sh` 의 `crowd` | `말:memory_type` `말:memory type` |
| U-47 | `tools/adb-build/patches/android-host.patch` | 안드로이드에서 도는 adb 클라이언트를 지을 때 adbd 에만 있는 깃발을 부르지 않는다 | 상류는 `__ANDROID__` 면 adbd 로 보아 빌드가 되지 않음 | AOSP 는 폰에서 도는 클라이언트를 짓지 않는다. 37.0.1 까지 그대로 | 상류의 `transport.cpp` 가 그 자리를 `!ADB_HOST` 로 가르면. 새 판에서 패치가 얹히지 않으면 빌드가 멈춘다 | `tools/adb-build/build.sh`, `tools/ci/avf-adb-check.py` | `말:ADB_HOST` |
| U-48 | `android/moonlight/src/main/jni/moonlight-core/moonlight-common-c/src/RtpAudioQueue.c` | 순서가 바뀌어 온 소리 패킷을 잃은 것으로 치지 않는다 (갈래 alantian 의 `a484026`, `5fd607d`) | 본가가 ms 를 µs 에 더해 30ms 를 기다릴 자리에서 10ms 만 기다림. 늦게 온 패킷이 있는데도 소리가 끊김 | 단위는 본가가 `44e770a`(2026-12-27)에서 고쳤다. 나머지 둘(앞 블록이 통째로 안 왔을 때 기다리기, 뒤의 패킷이 먼저 왔을 때 되살리기)은 본가에 없다 (01-02) | common-c 를 `44e770a` 뒤로 올릴 때 단위 고침은 본가 것으로 바꾼다. 나머지 둘도 본가가 고치면 파일을 본가 그대로 되돌린다 | `android/moonlight/src/test/native/rtp_audio_queue_test.c` | `말:OOS` `말:audio data` `말:out of order` |
| U-49 | `android/moonlight/src/main/java/com/limelight/binding/input/KeyboardTranslator.java` (안), `android/moonlight/src/main/java/com/limelight/binding/video/MediaCodecDecoderRenderer.java` (안) | 본가의 열린 PR 에서 옮긴 것 셋: PrtSc 의 키 값(#1618), 디코더 복구 횟수를 다시 세기(#1650), 큰 키 번호에서 죽지 않기(#1651) | PrtSc 가 다른 키로 가고, 드문드문 난 오류로 영상을 포기하고, 어떤 키보드에서는 스트리밍을 시작할 때 죽음 | 셋 다 열려 있다 (01-02) | PR 이 합쳐지면 본가의 꼴로 맞춘다. 닫히기만 했으면 까닭을 읽는다 | 단위 시험 `tools/dev/unit-test.sh` | `이슈:https://github.com/moonlight-stream/moonlight-android/pull/1618` `이슈:https://github.com/moonlight-stream/moonlight-android/pull/1650` `이슈:https://github.com/moonlight-stream/moonlight-android/pull/1651` |
