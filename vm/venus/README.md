# Venus: 게스트의 Vulkan 을 앱에서 실행하기

게스트의 Mesa Venus 드라이버(상류의 안정판에 고침 몇: 창을 닫을 때, 창 밖의 메모리, 무시되는 그림의 offset, X11 창. 목록은 [UPSTREAM](../../docs/UPSTREAM.md))가 낸 Vulkan 을, 공유 창과 vsock 하나로 앱 안의 virglrenderer 가 받아 폰의 드라이버로 돌린다. virtio-gpu 장치는 쓰지 않는다. 통로의 약속은 [PROTOCOL.md](PROTOCOL.md).

| 자리 | 무엇 |
|---|---|
| `include/pocketop_venus.h` | 앱이 부르는 C 함수. 앱은 이것만 본다 |
| `include/pocketop_venus_proto.h` | 창과 소켓의 형식 (커널 모듈과 앱이 같이 씀) |
| `host/` | 앱 쪽 라이브러리. `venus-host.c` 와 `fake-screen.c` 는 앱과 화면을 흉내 내는 시험 프로그램 |
| `../module/` | 6.12 용 DRM 모듈. Mesa 에는 virtio-gpu 의 렌더 노드로 보인다. `gpu.c` = 렌더 노드와 이음, `display.c` = 모니터 하나(KMS) |
| `patches/` | 고친 것. `virglrenderer-*` 는 앱의 렌더러, `mesa-*` 는 게스트의 드라이버에 얹는다. 판과 해시는 `SOURCE` |
| `test/` | 시험 프로그램과 게스트에서 도는 단계 |

## 짓기와 시험

`vm/kit.sh build` 가 모두 짓는다. 하나씩은 `build.sh` 의 머리에. 시험은 둘이다.

- `test-qemu.sh`: 진짜 게스트로 모든 단계(12분쯤). 고른 것만은 `test-qemu.sh vulkan kms`.
- `test-host.sh`: VM 없이, 게스트의 커널인 척하며 진짜 Mesa 는 보내지 않는 것을 보낸다(1분쯤). 메모리 검사(ASan)를 켠 렌더러로 돈다. 프로그램 하나가 무엇을 해도 그 프로그램만 죽어야 한다.

앱에는 `out/android/libpocketop_venus.so` 만 들어간다. 폰에서 죽은 자리는 `libpocketop_venus.debug.so` 로 푼다(빌드 번호가 같다). 안드로이드용은 NDK 의 머리 파일·라이브러리와 우분투의 clang 으로 짓는다: NDK 의 컴파일러는 x64 에서만 돌고, 나머지를 모두 짓는 기계는 arm64 다.

## 폰에서

GPU 만 볼 때는 우리 커널에 `out/test-initrd` 를 준다. 디스크 없이 떠서 시험을 스스로 돌고 콘솔에 `PT|venus|…` 로 답한 뒤 `PT|done|PASS|venus` 로 끝난다. RAM 1024MB 에 창 256MB 면 된다. 커널 인자: `pt.stages=vulkan,bench,multi,share,fill`, `pt.seconds=<초>`, `pt.driver=ubuntu|upstream`(없으면 둘 다).

### 화면

앱이 `config.display` 를 주면 게스트에 모니터 `Virtual-1` 이 이어지고, KWin 이 보통 DRM 장치로 쓴다(`MESA_LOADER_DRIVER_OVERRIDE=zink`). 장이 앱까지 가는 길은 둘이다. 앱이 부르고 불리는 함수는 같다.

| 길 | 켜는 법 | 하는 일 |
|---|---|---|
| 복사 | `direct = 0` | 게스트의 그림을 GPU 가 앱의 `AHardwareBuffer` 로 한 번 옮긴다 |
| 바로 그리기 (75Hz 까지의 기본) | `direct = 1`, 버퍼 6장, 용도에 `CPU_READ_OFTEN` | KWin 이 그리는 그림이 곧 앱의 버퍼다. 화면이 아직 읽는 버퍼에 쓰는 제출은 렌더러가 놓일 때까지 붙잡는다. KWin 은 그만큼 앞서 그리므로 그리기 시작에서 보일 때까지는 복사보다 길다 |

앱은 75Hz 까지의 모니터에서 바로 그리는 길을 쓴다. 드라이버나 버퍼가 맞지 않으면 까닭을 상태 글에 적고 복사한다. 둘째 화면은 늘 복사한다. 둘째가 꽂혀 있는 동안 두 화면의 그림이 크기로 갈리지 않으면 첫째도 새로 만드는 그림은 복사한다. 모니터를 바꿔 꽂으면 길도 그 주사율로 다시 정한다. 다만 크기가 같은 모니터로 바뀌면 KWin 이 그림을 새로 만들지 않는다: 75Hz 를 넘던 것에서 60Hz 로 돌아오면 새로 만들 때까지 복사한다. S26 의 2560x1440@60 에서 20초씩 세 벌을 잰 가운데 값이다(복사 → 바로).

| 장면, 드라이버 | 한 박자를 놓친 장 | 끊긴 박자 | 폰 GPU 쓰임 | 마우스를 이어서 움직일 때 커서가 집히기까지 |
|---|---|---|---|---|
| 커서만, 폰의 것 | 15 → 2 | 23 → 5 | 14 → 5% | 29.9 → 30.6ms (벌마다 섞임) |
| 창 끌기, RADV | 26 → 2 | 79 → 46 | 15 → 8% | 38.2 → 34.6ms |
| 스크롤, RADV | 11 → 3 | 54 → 41 (섞임) | 29 → 22% | |
| 영상, RADV | 14 → 3 | 17 → 6 | 27 → 15% | 30.0 → 31.7ms |

KWin 이 두 장을 겹쳐 그린 장은 스크롤(5 → 30%)과 영상(4 → 19%)에서 늘었다. 버퍼는 4장에서 6장이 된다(2560x1440 에서 59 → 88MB).

75Hz 를 넘으면 복사 길이다. 플립7(2560x1440@120)에서 복사 길은 초당 110~117장, 바로 그리는 길은 71~91장이었다: 물러난 버퍼가 한 박자 늦게 놓여 붙잡힌 제출이 일부 장에서 두 박자까지 갔다. 그 뒤로 고친 것을 120Hz 에서는 재지 않았다.

폰에서 견줄 설정. 하나씩만 바꾼다.

| 설정 | 자리 | 기본 | 바꾸면 |
|---|---|---|---|
| `spin_us` | 앱 | 200 | 배차 스레드가 자기 전에 요청 링을 지켜보는 시간. 길면 깨우는 시간이 줄고 CPU 를 더 쓴다 |
| `ring_idle_us` | 앱 | Mesa 의 1000 | Venus 링 스레드가 자기 전에 깨어 있는 시간. 한 박자보다 길면 장마다 깨우지 않는다 |
| `vblank_lead_us` | 앱 | 1000 | 게스트의 vblank 를 화면이 집는 때보다 앞에 두는 만큼. 늘리면 그만큼 늦게 보인다 (S26+ 에서 3000 은 놓친 박자도 늘었다). `pocketop_venus_set_lead` 로 도는 동안 바꾼다 |
| `wait_spin_us` | 모듈 | 0 | `vkWaitForFences` 가 자기 전에 울타리를 지켜보는 시간 |
| `flip_on_latch` | 모듈 | 0 | flip 을 화면이 집은 때에 끝낸다. 장이 겹쳐 밀리지 않는 대신 늦다 |
| `own_floor`, `own_hard`, `own_extra`, `own_keep` | 앱 (`vm/GpuRoom`) | 2432MB, 1664MB, 128MB, 256MB | 프로그램이 [바로 잡는 메모리](PROTOCOL.md#창-밖의-자원)를 거절하는 선과, 그 아래에서 늘어도 되는 양, 드라이버가 쥔 것 가운데 폰의 몫 |
| `outside_max` | 앱 | 1GB | [창 밖의 자원](PROTOCOL.md#창-밖의-자원)의 한도 |
| `keep_mb` | 모듈 | 64 | 창에서 컴포지터만 쓰는 몫 |
| `flip_timeout_ms` | 모듈 | 100 | 앱이 답하지 않을 때 스스로 flip 을 끝내는 시간 |
| `venus_implicit_fencing=true` | 게스트의 Mesa 설정, **`kwin_wayland` 에만** (아래) | 꺼짐 (Mesa) | KWin 이 그림의 울타리를 내보낼 때 GPU 가 끝날 때까지 주 스레드가 서지 않는다. Vulkan 으로 창을 내는 다른 프로그램에 켜면 덜 그린 그림이 나갈 수 있다 |

`venus_implicit_fencing` 은 환경 변수로도 되지만 KWin 은 제 환경을 Xwayland 와 입력기에 물려준다. `/usr/share/drirc.d/10-pocketop.conf` 에 적으면 실행 파일의 이름으로 갈려 새지 않는다(시험: `test-qemu.sh kms-drirc`).

```xml
<?xml version="1.0"?>
<driconf><device driver="venus"><application name="KWin" executable="kwin_wayland">
<option name="venus_implicit_fencing" value="true" /></application></device></driconf>
```

모듈의 것은 `/sys/module/pocketop_gpu/parameters/` 에 쓰면 바로 바뀐다. 폰의 시험 꾸러미에는 커널 인자 `pt.wait_spin_us=<us>` 로 준다.
게스트의 셈은 `/sys/devices/platform/pocketop-gpu/stats` 의 `flips`, `late_vblanks`(반 박자 넘게 늦은 vblank), `flip_timeouts` 와, 놓친 박자를 까닭대로 나눈 셋이다: `missed_idle`(커밋이 없었다), `missed_fence`(커밋한 그림이 덜 그려졌다), `missed_app`(앱이 vblank 까지 가져가지 않았다).
KWin 은 울타리가 끝난 뒤에 커밋하므로 KWin 이나 GPU 가 늦은 것도 `missed_idle` 에 든다. 그 안은 KWin 을 `KWIN_LOG_PERFORMANCE_DATA=1` 로 띄워 얻은 기록을 `test/kwin-beats.py` 로 가른다.
같은 파일의 `window_bytes`, `window_hole`(가장 큰 빈 자리), `outside_bytes`, `alloc_fails`, `outside_fails` 가 GPU 메모리이고, 옆의 `programs` 는 프로그램마다의 몫이다. `compositor` 는 컴포지터의 번호와, 그것이 앞 렌더러의 것이라 다시 떠야 하면 1 이다. 앱 쪽에서는 화면의 덤프(`pocketop_venus_describe`)에 같은 것이 나온다.
창이 모자란지는 같은 파일의 `window_peak`(한때 가장 많이 잡힌 양), `window_reach`(여태 건드린 데까지, 폰의 메모리를 실제로 쓴 양), `alloc_fails`(자리가 없어 못 준 횟수)로 본다.

이 기계에서 화면만 보기: `test-qemu.sh kms kms-gl direct beat late late-copy`. `beat` 는 진짜 화면처럼 놓임이 한두 박자 늦어도, `late` 는 렌더러가 복사를 거는 데 오래 걸려도 박자마다 한 장이 나오는지 본다. `stall` 은 앱이 멎었을 때 이음이 끊기는지, `kms-off` 는 화면을 끄고 켜는 커밋이 바로 돌아오는지 본다. `late-copy` 는 복사가 두 박자 넘게 늦게 읽어도 게스트가 그 그림을 먼저 다시 그리지 않는지, 복사가 실패해도 멈추지 않는지 본다. 앱과 SurfaceFlinger 는 `host/fake-screen.c` 가 흉내 내고, 장마다 모든 픽셀을 견준다. 보인 그림은 `vm/build/test-venus/*.png`.

### `VK|` 줄 읽기

앱의 라이브러리가 시작하면서 한 번에 적는다. 무엇이 틀리든 이 줄부터 본다.

| 줄 | 뜻 |
|---|---|
| `창을 종류 N 로 들이기: 됨` | 하나도 없으면 이 폰에서는 이 방식이 안 된다 |
| 들인 종류에 `COHERENT` 가 없음 | 계산·그리기가 가끔 옛 값이면 이 탓이다. 게스트의 Mesa 가 flush/invalidate 를 부르는지부터 본다 |
| `그림 …: [창·optimal: 안 됨]` | 드라이버가 못 한다고 말하는 조합. 그래도 될 수 있으니 `triangle` 의 결과와 견준다 |
| `확장 없음 …` | 괄호 안의 기능이 안 된다 |

`VI|` 줄은 게스트에서 본 `vulkaninfo` 가운데 없는 기능과 확장 목록이다.

### 드라이버 고르기

렌더러는 `config.vulkan_driver` 로 받은 ICD 를 로더 없이 바로 열고(`host/probe.c`), 그것을 쓸 수 없으면 폰의 것으로 돈다. 어느 것으로 도는지는 `dumpsys` 의 `GPU 메모리:` 줄 첫머리에 있다. 앱에 담은 드라이버는 [`../radv/`](../radv/README.md). 이 기계에서는 `PV_VULKAN=/usr/lib/aarch64-linux-gnu/libvulkan_lvp.so test-qemu.sh phone`.

## 까닭이 있는 선택

- **앱의 메모리를 GPU 에 들인다**: 삼성의 하이퍼바이저 드라이버는 GPU 가 준 버퍼를 VM 에 붙이지 못한다. 그래서 방향을 뒤집어, VM 과 나눠 쓰는 앱의 메모리(창)를 `VK_EXT_external_memory_host` 로 드라이버에 준다. 자리는 게스트가 정한다. Mesa 는 기능 묶음의 `use_guest_vram` 만으로 그렇게 한다.
- **창에서 온 명령은 베낀 뒤 해석한다**: 게스트는 검사가 끝난 값을 바꿀 수 있다.
- **Mesa 를 따로 싣는다**: 우분투 26.04 의 26.2.4 는 큰 명령에서 스스로를 기다리며 멈춘다. 상류가 26.2.6 에서 고쳤다. 우분투의 판이 올라오면 `gl-ubuntu` 단계의 `validate` 가 PASS 로 바뀌고, 그때 우리 것을 뺀다.
- **창을 닫아도 죽지 않게 한다(Mesa 패치 0001, 0002)**: Venus 는 그림 내기를 스레드로 미루고, zink 은 창을 주소로 기억한다. 그래서 창을 닫거나 숨긴 Qt 프로그램이 없어진 표면에 그림을 내다 컴포지터에게 끊겼다 ([F-202](../../docs/FINDINGS.md#f-202)). 시험은 `test-qemu.sh close`.
- **X11 프로그램의 그림을 X 서버에 그대로 넘긴다(Mesa 패치 0013, 상류의 것)**: Mesa 는 X 서버가 같은 GPU 를 쓰는지 PCI 주소로만 보았는데 우리 GPU 는 PCI 가 아니다. 다른 GPU 로 여겨 창마다 그림을 한 벌 더 쥐고 장마다 한 번 더 복사했다. 시험은 `test-qemu.sh x11`.
- **놓친 깨우기(패치 0003)**: 상류의 Mesa 와 virglrenderer 는 알림을 서로 한 번씩 건너뛰어 프로그램이 영원히 멈출 수 있다. QEMU 에서 프로그램 50~60번에 한 번이었다.
- **잃은 렌더러는 오류로 알린다**: Mesa 는 오류로 끝난 울타리도 성공으로 받는다. 그대로 두면 틀린 그림이 나온다. 모듈이 잃은 컨텍스트의 기다림을 `-EIO` 로 돌려준다.
- **`-z nodelete`**: 드라이버가 내려간 뒤 스레드가 끝나면 사라진 코드의 소멸자가 불린다.
- **가져갔다는 표시는 복사를 걸기 전에 적는다**: 플립7 에서 복사를 GPU 에 거는 CPU 시간이 켤 때마다 0.3ms 이거나 1.0ms 로 갈렸다. 건 뒤에 적으면 느린 판에서 게스트의 vblank 를 넘겨 119fps 대신 110~112fps 였다. 갈리는 까닭은 모른다. 그때 풀리는 것은 앞 장의 그림뿐이라, 앞 장의 복사가 끝난 뒤(`finish_copy`)이기만 하면 된다. 시험은 `test-qemu.sh late late-copy`.
- **멈추기에 3초의 한도가 있다**: 오지 않을 신호를 기다리는 일을 GPU 에 남기고 죽은 프로그램이 있으면 드라이버의 `vkDeviceWaitIdle` 이 돌아오지 않고, 그것을 풀 방법이 Vulkan 에 없다. `pocketop_venus_stop` 은 3초 뒤 거짓을 돌려주고 앱이 그 프로세스를 끝낸다. 그 전까지는 `stats.stuck_contexts` 에 보인다. 폰의 드라이버도 그런지는 보지 않았다(lavapipe 에서 재현). 컨텍스트와 링이 서로 기다리는 것은 우리가 깨울 수 있어 1초 뒤에 깨운다.
- **커서 플레인이 없다**: KWin 이 그림 안에 그린다. 이름에 `virtio` 가 든 드라이버라 KWin 이 `DRIVER_CURSOR_HOTSPOT` 을 요구해 켜 두었다.
- **KWin 이 우리 드라이버를 쓰게 하기**: 우분투의 `kwin_wayland` 에는 `cap_sys_nice` 가 붙어 있어 Vulkan 로더가 `VK_DRIVER_FILES` 를 무시한다. 드라이버의 json 을 `/usr/share/vulkan/icd.d` 에 놓아야 한다.
