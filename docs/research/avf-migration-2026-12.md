# AVF 로 옮기기: 계획, 리스크, 먼저 풀 것

2026-12-31 고침. 상태: **만드는 중.** AVF 는 안드로이드의 가상 머신 틀(Android Virtualization Framework)이다.
무엇을 어떻게 만드는지는 [설계](../avf/DESIGN.md), 누가 무엇을 먼저 하는지는 [카드 표](../avf/CARDS.md)에 있다. 여기에는 근거와 리스크만 둔다.

**빌린 S26 두 대(안드로이드 16 과 17)에서 우리 앱이 띄운 VM 이 켜지고, 그 안의 우분투 Mesa 가 폰의 GPU 로 그린다.** 아직 모르는 것은 KDE 화면을 모니터에 120Hz 로 내는 것, 메모리를 많이 쓸 때 폰이 버티는지, 하루 켜 두기다. 시제품은 이 저장소 밖의 버릴 앱이다.

근거 표시: **[폰]** 빌린 S26+ 와 S26 에서 직접 읽거나 돌려 본 것, **[소스]** 코드나 공식 문서로 확인, **[제보]** 남이 돌려 본 기록, **[추론]** 우리 판단. 소스는 AOSP 의 것이라 삼성 판과 다를 수 있다.

## 정한 것

- 우분투를 앱의 프로세스로 돌리는 지금 방식에서 AVF 의 가상 머신으로 옮긴다. 까닭: 진짜 커널이 있는 완전한 리눅스를 쓰려고. 다시 묻지 않는다. 막히는 것은 AVF 안에서 푼다.
- 루트는 쓰지 않는다. 시험할 폰은 엑시노스 S26 이다. 지금은 원격으로 빌려서 본다.
- **한 저장소, 빌드 갈래(`productFlavors`) 둘, 앱 ID 는 다르게.** 저장소를 나누면 남는 코드의 고침을 두 번 옮기고, 한 APK 로 합치면 `targetSdk` 가 28 에 묶인다.
- **adb 를 앱 안으로 옮긴다** (AVF 판). VM 을 띄울 권한을 adb 로 먼저 줘야 하는데 지금 adb 는 우분투 안에 있어 순서가 막힌다. [ADR-0025](../adr/0025-monitor-pacesetter-guest-adb.md) 결정 2 와 [PRD](../PRD.md) 결정 49 를 이 판에서 뒤집는다.
- **우분투는 폰에서 공식 파일을 받아 깐다.** 고친 우분투를 상표와 함께 나눠 주려면 [캐노니컬의 승인](https://canonical.com/legal/intellectual-property-policy)이 필요하다. 우리 것(커널, 모듈, Venus 드라이버, 데몬)은 작은 꾸러미로 따로 준다.
- **지금 판의 백업에 `pocketop/guest.json`(우분투 판·크기)과 `pocketop/packages.txt`(직접 깐 패키지)를 더한다.** 옛 앱은 모르는 이름을 건너뛴다.
- **데스크탑 전용 모드**: 데스크탑을 켜면 OS 에 꼭 필요한 것과 사람이 고른 앱만 두고 나머지를 adb 로 끈다. 끝나면 되돌린다. 우분투에 8GB 를 주려는 것이다.

## 폰의 조건

- 빌린 S26+(SM-S947N, 엑시노스 2600, 안드로이드 17, One UI 9, 커널 6.12.69)는 비보호 VM 을 지원한다고 답한다 (`ro.boot.hypervisor.vm.supported` 가 `1`, 하이퍼바이저 Halla). 리눅스 터미널은 꺼져 있으나 adb 의 `pm enable` 로 켜진다 [폰].
- 앱의 권한 `MANAGE_VIRTUAL_MACHINE`, `USE_CUSTOM_VIRTUAL_MACHINE` 은 adb 의 `pm grant` 로 줄 수 있는 종류다 [폰]. 다시 켜기와 덮어 깔기 뒤에도 남는다 [제보].
- 빌린 S26(SM-S942N, 안드로이드 16, 커널 6.12.38)도 같은 하이퍼바이저이고 우리 앱의 VM 이 뜬다 [폰].
- S26 Ultra 와 미국·캐나다·중국판은 스냅드래곤이라 안 된다 [[제보](https://sammyguru.com/galaxy-s26-linux-terminal/)]. S24 Ultra 도 안 된다 ([F-38](../FINDINGS.md#f-38)).

### S26+ 에서 돌려 본 것

2026-12-30, 모두 [폰]. microdroid 는 adb 로, 나머지는 삼성 터미널 앱의 데비안 13 에서 봤다.

| 본 것 | 결과 |
|---|---|
| 작은 VM (microdroid, 코어 1, 512MB) | 됨. 부팅하고 정상으로 꺼짐 |
| 데비안 설치와 부팅 | 됨. 게스트 커널 6.12.93(안드로이드 판), 코어 10개, systemd `running` |
| 네트워크, `apt`, Docker(`hello-world`) | 됨 |
| 메모리 4GB 로 부팅 | 됨. 빈 상태에서 crosvm 이 929MB 를 쓰고 폰에 4.34GB 가 남음. 터미널의 설정은 8.1GB 까지 |
| GPU 가속 | **없음.** `virtio_gpu` 의 기능 묶음이 0 개고 Vulkan·OpenGL 모두 CPU(llvmpipe)로 그린다. 이 터미널은 설정(`gfxstream_supported`)부터 가속이 꺼져 있다 |
| 4GB VM 에서 2.8GB 채우기 | **결론 없음.** 명령 직후 연결이 끊겼고, 약 1분 30초 뒤 원격 시험실의 관리 기능이 폰을 공장 초기화했다. 그 재부팅은 패닉이 아니다. 그 사이에 패닉이 있었는지, 왜 초기화했는지는 기록이 없어 모른다 |

### 우리 앱으로 본 것

2026-12-30 ~ 31, 시제품 앱(`targetSdk` 36)과 우리가 지은 커널 6.12.124. S26+ 는 안드로이드 17, S26 은 16. 모두 [폰], 세 번 모두 폰이 다시 켜지지 않았다.

| 본 것 | 결과 |
|---|---|
| 숨은 API 우회, `pm grant` 둘, 비보호 VM, 코어 4개 | 됨 (16, 17) |
| 우리 커널 | 됨. vsock 답까지 0.4초, `poweroff` 로 정상 종료. 처음에는 멈췄다: Halla 가 게스트의 `str wzr` 장치 쓰기를 틀리게 넘겨서였고, 커널 패치로 풀렸다 |
| 게스트가 보는 CPU | HAFT 와 MPAM 을 알린다 → 6.12 와 `arm64.nompam` 이 맞다 |
| 공유 창 64MB, 256MB | 붙음. RAM 이 셋으로 갈려도 Halla 가 받는다 |
| 창을 Xclipse 960 에 들여 바로 그리기 | 됨. 복사 없음, 캐시 맞추기 필요 없음(COHERENT) |
| 게스트의 우분투 Mesa(Venus)가 Xclipse 로 그리기 | **됨.** 두 폰에서 두 번씩, 실패 0 |
| 빠르기: 2048x2048 삼각형, 쉬지 않고 | 425~445fps, 한 장 중앙값 2.1ms |
| 같은 것, 16ms 마다 한 장 | 중앙값 약 3ms, p99 6.5~8.6ms. 120Hz 한 박자(8.3ms)에 여유가 거의 없다 |
| VM 없이 앱만으로 폰 화면에 1920x1200 120Hz 내기 | 120.00fps, 놓친 것 0.05%, 낸 때부터 보인 때까지 20ms |
| 왕복 | 창 0.2us, vsock 중앙값 119us · p99 426us |
| 앱 메모리 한도 | 빌린 두 폰에서 `disabled`. 시험실이 끈 것인지 S26 의 기본인지 모른다 |
| 안드로이드의 외부 화면 한도 | 설정값은 한도 없음(`config_externalDisplayPeak… = 0`). 드라이버와 삼성 쪽 한도는 모른다 |

KWin(6.6.7)과 Plasma 는 이 서버의 QEMU 에서 우리 모듈과 Venus + Zink 로 화면이 나온다. 폰에서는 아직 돌리지 않았다.

## 리스크 (큰 것부터)

풀린 것은 뺐다: 우리 앱의 VM 이 뜨는지, GPU, 게스트 커널, One UI 9 의 숨은 API 우회.

| # | 리스크 | 아는 것 | 모르는 것 |
|---|---|---|---|
| 1 | **폰 전체가 다시 켜짐** (삼성 가상화 드라이버의 버그) | S26 에서 VM 이 돌다 커널 패닉, 하루 여러 번 [제보]. 드라이버는 게스트 메모리의 표를 64칸에 적는데 [칸 수를 보지 않는다](https://android.googlesource.com/kernel/common/+/b6afec5f7f98/drivers/virt/halla/hvm_mmu.c#129) [소스, 6.12.69 공개 가지]. 삼성은 [2026-06 에 고쳤다](https://android.googlesource.com/kernel/common/+/c689b03c8e9f) [소스]. RAM 1GB 까지는 우리 VM 이 세 번 다 멀쩡했다 [폰] | 게스트가 메모리를 몇 GB 만졌을 때도 버티는지. 앱에서 막을 길은 못 찾았다 |
| 2 | **메모리** | 게스트가 한 번 만진 메모리는 VM 을 끌 때까지 돌아오지 않는다: Halla 가 페이지를 [붙잡고](https://android.googlesource.com/kernel/common/+/b6afec5f7f98/drivers/virt/halla/hvm_mmu.c#53) VM 이 없어질 때만 놓는다 [소스]. 앱이 가진 공유 창도 같은 길이라 HyperWin 의 [벌룬 설계](https://github.com/nanofuxion/hyperwin/blob/71107ff2f38e/balloon/README.md)는 여기서 통하지 않는다 [추론]. VM 1GB 일 때 폰에 5.8GB 가 남았다. 다른 앱을 거의 다 끄면 쓸 수 있는 것이 4.6~8.2GB 사이로 흔들린다 [폰] | 실제로 몇 GB 짜리 VM 이 버티는지. 8GB 는 빠듯하다 [추론]. 앱 한도가 켜진 폰이 있는지 |
| 3 | **화면의 박자** | GPU 를 깨우는 비용으로 한 장의 p99 가 6.5~8.6ms 다 [폰]. 복사 없이 내는 길은 QEMU 에서 120장 모두 맞았다 | 모니터 1440p 120Hz 에서 놓치는 박자. Chrome 의 빠르기 |
| 4 | **모니터 120Hz** | 지금의 방법은 퀄컴 전용이다 ([F-01](../FINDINGS.md#f-01)). 엑시노스 2400 의 [공개 커널](https://github.com/AhmetTheDev0725/android_kernel_samsung_s5e9945/blob/46da7d8bd06f/drivers/gpu/drm/samsung/dpu/displayport/exynos_drm_dp_edid.c)은 DeX 가 아니면 가장 빠른 모드를 앞에 세우고 DeX 면 60Hz 로 묶는다 [소스]. 옛 엑시노스 폰은 60Hz 에 막혔다는 [제보](https://github.com/npfp222/HzUnlock/issues/24)가 있다 | S26 의 값. **빌린 폰에는 모니터를 꽂을 수 없어 실물로만 안다** |
| 5 | **하루 켜 두기** | 앱이 죽으면 VM 이 곧바로 끝나고 정리할 시간은 없다 [소스]. QEMU 에서 쓰는 중에 끈 디스크는 다시 켜졌다 | 화면을 껐을 때 VM 이 가는지, 배터리, 폰이 잠든 동안의 시계 |
| 6 | **네트워크와 VPN** | 삼성 터미널의 VM 에서는 네트워크가 된다 [폰]. 우리 앱에도 열려 있다 [소스] | 우리 앱의 VM 에서 되는지. 폰의 VPN 이 VM 에도 걸리는지: 안 걸리면 우분투 안에 VPN 을 따로 깐다 |
| 7 | **안드로이드 갱신** | 숨은 API 에 기댄다. 17 에서 안쪽 구조가 바뀌어 [소스] Podroid 의 코어 수 설정이 풀리고 CPU 456~620% 를 썼다 ([#125](https://github.com/ExTV/Podroid/issues/125)) [제보] | 다음 갱신에서 무엇이 바뀔지. 켤 때마다 앱이 스스로 살핀다 |
| 8 | **두 판의 유지** | Podroid 는 방식별 차이를 버그 원인 1위로 적었다 [제보] | 지금 판을 언제까지 고칠지 |

## 추천 구조

| 부분 | 고른 것 | 막히면 |
|---|---|---|
| **GPU** | 앱 안에서 Venus 렌더러(virglrenderer)를 돌린다. 앱과 VM 은 공유 메모리 창 하나(512MB 로 시작)로 잇는다. 게스트는 Mesa 의 Venus + Zink | 폰에서 되는 것을 봤다 |
| **게스트 모듈** | 우리 커널 안의 DRM 모듈 하나가 렌더 노드(KWin·Chrome 이 찾음)와 화면 장치를 함께 맡는다 | |
| **화면** | KWin 이 앱의 화면 버퍼에 바로 그리고 앱이 `SurfaceControl` 로 모니터에 낸다. 복사 없음 | 창에 그린 뒤 GPU 복사 한 번 (1440p 120Hz 에서 약 3.5GB/s 더 씀) |
| **VM** | Podroid 의 방식: 숨은 API 우회, 코어 4개, 포그라운드 서비스, 화면과 다른 프로세스. 게스트의 데몬과 vsock 으로 말하고, 폰 파일은 vsock 위의 9P | 코어 수 설정이 실패하면 코어 하나로 |
| **커널** | kernel.org 6.12 LTS 를 직접 짓는다. `arm64.nompam`. 한 달에 한 번은 올린다. 폰에서 뜨는 것을 봤다 | |
| **디스크** | raw sparse 두 장(시스템, 홈). ext4. 모듈과 우리 것은 initrd 로 켤 때마다 준다(시제품은 2.8MB). 켤 때마다 검사. 끌 때는 vsock 으로 `poweroff` 를 시키고 기다린다 | |
| **백업** | 새로 깐 우분투에 홈과 패키지 목록을 옮긴다. 옛 시스템째 풀지 않는다(소유자와 setuid 가 백업에 없음) | |

- 게스트 메모리는 1번 리스크의 시험을 지난 크기 안에서만 늘린다: 3 → 4 → 6 → 8GB. 앱 한도가 켜진 폰이면 풀지 못한 동안 3GB 이하 [추론].
- 가져올 수 있는 코드는 virglrenderer·Mesa(MIT)다. Podroid 는 [CREDITS](https://github.com/ExTV/Podroid/blob/52999c80e444/CREDITS.md)에 "v2.0 (or later)" 라고 적었지만, AVF 와 9P 파일의 머리에는 그 말이 없고 CONTRIBUTING 은 "v2.0" 이라고만 한다. 우리 GPL-3.0 에 넣을 수 있는지 분명하지 않아 방식만 보고 새로 쓴다. HyperWin·Viruasior·U-AVF 도 라이선스 때문에 방식만 참고한다. 커널 모듈에는 우리 GPL-3.0 코드를 못 넣는다.

## 조사한 물음과 결론

- **A. GPU 길**: 안드로이드에 든 GPU 기능 대신 앱 안의 Venus 를 쓴다. 창은 보통 RAM 과 같은 길로 [등록되고](https://android.googlesource.com/platform/external/crosvm/+/c7dd8d695091/src/crosvm/sys/linux.rs#1598) [소스], S26 에서 붙었다 [폰]. [HyperWin](https://github.com/nanofuxion/hyperwin/blob/71107ff2f38e/gpu/README.md) 이 다른 폰에서 윈도우 게스트로 이렇게 한다 [제보]. gfxstream 은 Mesa 가 게스트 쪽을 [12-25 에 지워](https://gitlab.freedesktop.org/mesa/mesa/-/commit/bdeb60153649) 고르지 않았다. 새로 짤 양은 많다.
- **B. 화면 길**: AVF 의 표준 화면은 외부 앱에 [막혀 있다](https://android.googlesource.com/platform/system/sepolicy/+/e066568e98d8/private/vmlauncher_app.te#20) [소스]. 1440p 120Hz 로 낸 기록은 없다. 가장 가까운 것은 루트를 쓴 태블릿의 1920x1200 에서 [115~118fps](https://github.com/DarcJC/Viruasior/blob/f1bb426db9cb/docs/touch-cursor-password-performance-validation.md) 다 [제보].
- **C. AVF 를 부르는 법**: AOSP 로는 숨은 API 우회와 권한 둘이면 된다 [소스]. 본보기는 [Podroid](https://github.com/ExTV/Podroid)다. S26 에서 우리 앱의 VM 이 뜬다 [폰].
- **D. 우리 코드**: 앱 Java 8.7만 줄 가운데 6.8만 줄은 그대로다. 새로 만들 것은 중계 데몬과 앱 안의 adb.
- **E. 커널·디스크·백업**: KWin·Plasma·Mesa 는 우분투 26.04 의 arm64 패키지로 다 된다 [소스]. 우분투가 켜지는 시간은 폰에서 아직 재지 않았다.

### 조사끼리 엇갈린 것

| 엇갈림 | 가린 결과 |
|---|---|
| 공유 창을 RAM 의 맨 끝에 (A) / 끝 2MB 를 비우고 (E) | **E 가 맞다** [소스]. crosvm 은 [RAM 의 맨 끝 2MB](https://android.googlesource.com/platform/external/crosvm/+/c7dd8d695091/aarch64/src/lib.rs#638) 에 장치 표(FDT)를 둔다. 창은 그 앞에서 끝낸다. RAM 이 셋으로 갈리지만 Halla 가 받는다 [폰] |
| `targetSdk` 36 (A) / 28 로 충분 (C) | **둘 다 맞다. 조건은 36 이하** [소스]. 공유 메모리의 종류는 [37 이상이고 폰의 `ro.vendor.api_level` 이 202604 이상일 때만](https://android.googlesource.com/platform/system/core/+/refs/heads/android17-release/libcutils/ashmem-dev.cpp) 바뀐다. 빌린 폰은 202504 다 [폰]. VM 실행은 28 이 드는 묶음까지 [보통 앱 전체에](https://android.googlesource.com/platform/system/sepolicy/+/e066568e98d8/private/untrusted_app_all.te#171) 허락된다. 시제품은 36 으로 됐다 [폰]. 28 도 되면 본체가 안드로이드의 새 규칙을 한꺼번에 떠안지 않으므로 따로 재 본다 |
| S26 패닉의 까닭: 코어 수 / 메모리 표 (C) | **풀리지 않았다.** 메모리 표 쪽이 유력하다 [추론]. 제보의 `crosvm_vcpu8` 은 스레드 이름일 뿐이고, 코어 배열은 10칸에 검사도 있다 [소스]. 반대로 표가 4KB 단위로만 찬다면 약 256MB 에서 넘쳐야 해 앞뒤가 다 맞지는 않는다. 코어를 줄이는 것을 해결책으로 치지 않는다 |
| 둘째 화면·입력을 AVF 의 API 로 (D) / 우리 모듈과 `uinput` 으로 (B) | **B 를 따른다.** D 는 화면이 AVF 의 표면으로 나온다고 가정했는데 그 길이 막혀 있다. AVF 의 마우스에는 절대 좌표가 없다 [소스] |

## 코드에서 바뀌는 것

- **필요 없어짐** (약 3.3만 줄): 훅(`tools/hook-build`), glibc 고침, KGSL 을 렌더 노드로 보이는 부분([ADR-0006](../adr/0006-guest-gpu-path.md)), 앱 안의 Turnip, 자식 프로세스 한도 풀기. 화면 길이 서면 `waylandcomp` 약 1.6만 줄도 빠진다.
- **다시 이음**: 큰 것은 화면, 설치, 우분투 띄우기·끄기, 백업 가져오기, 카메라, 영상 해독, 둘째 화면. vsock 은 앱이 게스트로 거는 방향만 있어 게스트의 중계 데몬이 필요하다.
- **대부분 남음**: 게임 스트리밍, 폰 화면, 입력 받기, 설정, 알림.

## 시제품의 순서

| 단계 | 지금 |
|---|---|
| 1. 부팅 | 됨. 메모리는 1GB 까지만 봤다 |
| 2. 창 하나, 삼각형 하나 | 됨 |
| 3. 게스트의 Vulkan 으로 그리기 | 됨 |
| 4. KWin 화면 하나 | QEMU 에서 됨. 폰에서 돌릴 앱과 이미지가 있다 |
| 5. 하루, 메모리, 뒤로 보내기 | 단계를 만들어 뒀다. 폰에서 아직 |
| 6. 옮기기 | [카드 표](../avf/CARDS.md)로 시작 |

4와 5가 안 되면 멈추고 다시 본다: KWin 이 폰 GPU 로 그리지 못함, 60fps 도 안 됨, 게스트가 3GB 를 못 버팀.

## 폰에서 볼 것

카드마다 볼 것과 그 순서는 [카드 표](../avf/CARDS.md#s26-에서-볼-것)에 모았다.
