# AVF 로 옮길 때의 조사

2026-12-31 까지의 기록이다. 우분투를 앱의 프로세스로 돌리던 옛 판에서 AVF(Android Virtualization Framework, 안드로이드의 가상 머신 틀)로 옮기기로 한 때의 근거와, 그때 빌린 폰에서 잰 값을 남긴다.
지금 어떻게 만들었는지와 남은 일은 [설계](../avf/DESIGN.md), 그 뒤에 잰 것은 [FINDINGS](../FINDINGS.md) 에 있다. 어긋나면 그쪽이 맞다.

근거 표시: **[폰]** 빌린 S26+ 와 S26 에서 직접 읽거나 돌려 본 것, **[소스]** 코드나 공식 문서로 확인, **[제보]** 남이 돌려 본 기록, **[추론]** 우리 판단. 소스는 AOSP 의 것이라 삼성 판과 다를 수 있다.

## 정한 것과 까닭

- 진짜 커널이 있는 완전한 리눅스를 쓰려고 옮겼다. 루트는 쓰지 않는다.
- **우분투는 폰에서 공식 파일을 받아 깐다.** 고친 우분투를 상표와 함께 나눠 주려면 [캐노니컬의 승인](https://canonical.com/legal/intellectual-property-policy)이 필요하다. 우리 것(커널, 모듈, Venus 드라이버, 데몬)은 작은 꾸러미로 따로 준다.
- adb 는 앱 안에 둔다. VM 을 띄울 권한을 adb 로 먼저 줘야 한다.
- 옛 시스템째 풀지 않고, 새로 깐 우분투에 홈과 패키지 목록을 옮긴다. 소유자와 setuid 가 옛 백업에 없다.
- 커널은 kernel.org 의 6.12 LTS 를 직접 짓는다.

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

## 삼성의 가상화 드라이버 (Halla)

- 게스트 메모리의 표를 64칸에 적는데 [칸 수를 보지 않는다](https://android.googlesource.com/kernel/common/+/b6afec5f7f98/drivers/virt/halla/hvm_mmu.c#129) [소스, 6.12.69 공개 가지]. 삼성은 [2026-06 에 고쳤다](https://android.googlesource.com/kernel/common/+/c689b03c8e9f) [소스].
- 게스트가 한 번 만진 메모리는 페이지를 [붙잡아](https://android.googlesource.com/kernel/common/+/b6afec5f7f98/drivers/virt/halla/hvm_mmu.c#53) VM 이 없어질 때만 놓는다 [소스]. 앱이 가진 공유 창도 같은 길이라 HyperWin 의 [벌룬 설계](https://github.com/nanofuxion/hyperwin/blob/71107ff2f38e/balloon/README.md)는 통하지 않는다 [추론].
- 엑시노스의 모니터 120Hz: 엑시노스 2400 의 [공개 커널](https://github.com/AhmetTheDev0725/android_kernel_samsung_s5e9945/blob/46da7d8bd06f/drivers/gpu/drm/samsung/dpu/displayport/exynos_drm_dp_edid.c)은 DeX 가 아니면 가장 빠른 모드를 앞에 세우고 DeX 면 60Hz 로 묶는다 [소스].

## 참고한 저장소와 라이선스

가져올 수 있는 코드는 virglrenderer·Mesa(MIT)다. Podroid 는 [CREDITS](https://github.com/ExTV/Podroid/blob/52999c80e444/CREDITS.md)에 "v2.0 (or later)" 라고 적었지만, AVF 와 9P 파일의 머리에는 그 말이 없고 CONTRIBUTING 은 "v2.0" 이라고만 한다. 우리 GPL-3.0 에 넣을 수 있는지 분명하지 않아 방식만 보고 새로 썼다. HyperWin·Viruasior·U-AVF 도 라이선스 때문에 방식만 참고했다. HyperWin 은 2027-01-01 에 [MIT 로 바꿨지만](https://github.com/nanofuxion/hyperwin/issues/16) 코드를 보탠 사람 가운데 한 명의 동의가 확인되지 않았다. 커널 모듈에는 우리 GPL-3.0 코드를 못 넣는다.

## 남의 기록에서 본 위험

우리가 겪은 것은 아니다 [제보]. 비슷한 일이 나면 먼저 견준다.

- **안드로이드 갱신**: 가상 머신은 숨은 API 에 기댄다. 안드로이드 17 에서 안쪽 구조가 바뀌어 Podroid 는 코어 수 설정이 풀리고 CPU 를 456~620% 썼다 ([#125](https://github.com/ExTV/Podroid/issues/125)).
- **앱 메모리 한도**: 가상 머신도 앱의 몫으로 쳐서 [닫힌 기록](https://github.com/nanofuxion/hyperwin/issues/5)이 있다. 한도의 값과 우리가 하는 것은 [설계](../avf/DESIGN.md#기준-폰과-메모리)에 있다.
- **네트워크**: 제조사가 가상 머신의 네트워크를 뺀 폰이 있다 ([#43](https://github.com/ExTV/Podroid/issues/43)).

## 조사한 물음과 결론

- **A. GPU 길**: 안드로이드에 든 GPU 기능 대신 앱 안의 Venus 를 쓴다. 창은 보통 RAM 과 같은 길로 [등록되고](https://android.googlesource.com/platform/external/crosvm/+/c7dd8d695091/src/crosvm/sys/linux.rs#1598) [소스], S26 에서 붙었다 [폰]. [HyperWin](https://github.com/nanofuxion/hyperwin/blob/71107ff2f38e/gpu/README.md) 이 다른 폰에서 윈도우 게스트로 이렇게 한다 [제보]. 안드로이드 17 의 crosvm 에서 virgl 과 Venus 는 빠졌고 gfxstream 은 [남아 있다](https://android.googlesource.com/platform/external/rust/rutabaga_gfx/+/1f181b0b3e4b/Android.bp#30) [소스]. 그러나 Halla 는 GPU 의 메모리를 VM 에 붙이지 못하는 구조로 보이고 [추론], gfxstream 은 Mesa 가 게스트 쪽을 [12-25 에 지워](https://gitlab.freedesktop.org/mesa/mesa/-/commit/bdeb60153649) 고르지 않았다.
- **B. 화면 길**: AVF 의 표준 화면은 외부 앱에 [막혀 있다](https://android.googlesource.com/platform/system/sepolicy/+/e066568e98d8/private/vmlauncher_app.te#20) [소스]. 1440p 120Hz 로 낸 기록은 없다. 가장 가까운 것은 루트를 쓴 태블릿의 1920x1200 에서 [115~118fps](https://github.com/DarcJC/Viruasior/blob/f1bb426db9cb/docs/touch-cursor-password-performance-validation.md) 다 [제보].
- **C. AVF 를 부르는 법**: AOSP 로는 숨은 API 우회와 권한 둘이면 된다 [소스]. 본보기는 [Podroid](https://github.com/ExTV/Podroid)다. S26 에서 우리 앱의 VM 이 뜬다 [폰].
- **D. 커널과 디스크**: KWin·Plasma·Mesa 는 우분투 26.04 의 arm64 패키지로 다 된다 [소스].

### 조사끼리 엇갈린 것

| 엇갈림 | 가린 결과 |
|---|---|
| 공유 창을 RAM 의 맨 끝에 (A) / 끝 2MB 를 비우고 (E) | **E 가 맞다** [소스]. crosvm 은 [RAM 의 맨 끝 2MB](https://android.googlesource.com/platform/external/crosvm/+/c7dd8d695091/aarch64/src/lib.rs#638) 에 장치 표(FDT)를 둔다. 창은 그 앞에서 끝낸다. RAM 이 셋으로 갈리지만 Halla 가 받는다 [폰] |
| `targetSdk` 36 (A) / 28 로 충분 (C) | **둘 다 맞다. 조건은 36 이하** [소스]. 공유 메모리의 종류는 [37 이상이고 폰의 `ro.vendor.api_level` 이 202604 이상일 때만](https://android.googlesource.com/platform/system/core/+/refs/heads/android17-release/libcutils/ashmem-dev.cpp) 바뀐다. 빌린 폰은 202504 다 [폰]. VM 실행은 28 이 드는 묶음까지 [보통 앱 전체에](https://android.googlesource.com/platform/system/sepolicy/+/e066568e98d8/private/untrusted_app_all.te#171) 허락된다. 시제품은 36 으로 됐다 [폰]. 28 도 되면 본체가 안드로이드의 새 규칙을 한꺼번에 떠안지 않으므로 따로 재 본다 |
| S26 패닉의 까닭: 코어 수 / 메모리 표 (C) | **풀리지 않았다.** 메모리 표 쪽이 유력하다 [추론]. 제보의 `crosvm_vcpu8` 은 스레드 이름일 뿐이고, 코어 배열은 10칸에 검사도 있다 [소스]. 반대로 표가 4KB 단위로만 찬다면 약 256MB 에서 넘쳐야 해 앞뒤가 다 맞지는 않는다. 코어를 줄이는 것을 해결책으로 치지 않는다 |
| 둘째 화면·입력을 AVF 의 API 로 (D) / 우리 모듈과 `uinput` 으로 (B) | **B 를 따른다.** D 는 화면이 AVF 의 표면으로 나온다고 가정했는데 그 길이 막혀 있다. AVF 의 마우스에는 절대 좌표가 없다 [소스] |
