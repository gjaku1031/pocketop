# vm: AVF 판의 가상 머신에 드는 것

왜 이렇게 나눴는지는 [DESIGN.md](../docs/avf/DESIGN.md).

| 폴더 | 무엇 | 라이선스 |
|---|---|---|
| [`kernel/`](kernel/README.md) | 게스트 커널 6.12 LTS 의 설정, 패치 셋, 산출물 검사 | GPL-2.0 |
| `module/` | GPU 와 화면의 모듈 `pocketop_gpu.ko`, 스왑의 `pocketop_swap.ko`, 카메라의 `v4l2loopback.ko` | GPL-2.0-only (v4l2loopback 은 GPL-2.0-or-later) |
| [`venus/`](venus/README.md) | 게스트의 Vulkan 을 앱에서 실행하기: 앱 쪽 렌더러, 게스트의 Mesa, QEMU 시험 | MIT |
| [`radv/`](radv/README.md) | 폰의 Vulkan 드라이버 대신 골라 쓸 RADV | MIT 등 |
| [`video/`](video/README.md) | 영상을 폰의 칩으로 풀기: 게스트의 VA-API 드라이버, 앱의 데몬, QEMU 시험 | GPL-3.0-or-later, Mesa 는 MIT |
| [`kwin/`](kwin/README.md) | 커서의 모션 블러를 그리는 KWin 의 효과 | GPL-3.0 |
| [`relay/`](relay/README.md) | 우분투와 앱을 잇는 데몬 | GPL-3.0 |
| [`system/`](system/README.md) | initrd: 디스크를 살피고 우분투와 데스크탑을 깔고 켜기 | GPL-3.0. busybox, e2fsprogs, gpgv, glibc 를 함께 담는다 |
| [`session/`](session/README.md) | 데스크탑의 세션에서 도는 것: 클립보드, 한글, 소리, 카메라 | GPL-3.0 |
| [`phonefiles/`](../docs/avf/FILES.md) | 앱이 내는 폰의 파일을 진짜 커널에 붙여 보는 시험. 산출물은 없다 | GPL-3.0 |

`kernel/` 과 `module/` 에는 GPL-3.0 코드를 넣지 않는다. 커널은 GPL-2.0-only 라 둘을 한 파일로 묶을 수 없다. 모듈과 앱이 같이 쓰는 머리 파일 `venus/include/pocketop_venus_proto.h` 와 `swap/pocketop_swap_proto.h` 는 그래서 `GPL-2.0-only OR MIT` 다.

## 짓기

docker 와 Go(relay)가 있는 arm64 리눅스에서 한 줄이면 된다. 컴파일러, 상류 소스, NDK 는 모두 판과 해시로 고정되어 있다.

```sh
vm/kit.sh build      # 커널, 모듈, Venus, RADV, 영상 해독, KWin 효과, initrd → vm/out/ (4코어에서 35~50분, 다음부터는 바뀐 것만)
vm/kit.sh test       # QEMU 시험 25분쯤. /dev/vhost-vsock 과 /dev/udmabuf 가 있어야 한다
```

`vm/out/` 은 앱에 넣을 자리 그대로다. 무엇이 어디에 가는지는 `kit.sh` 의 머리에 있다. 산출물은 저장소에 넣지 않는다. `build.yml` 의 `apk-avf` 가 avf 판의 APK 에 담고 `tools/ci/avf-vm-check.py` 가 지은 그대로인지 본다. 손으로 앱을 지을 때는 `cp -R vm/out/assets vm/out/jniLibs android/app/src/avf/`. CI(`.github/workflows/vm-kit.yml`)는 이 폴더들이 바뀔 때만 돌고, 바뀌지 않은 조각은 캐시에서 꺼낸다. 지은 것으로 QEMU 시험도 돌린다(우분투의 옛 Mesa 를 보는 `gl-ubuntu` 만 빼고).

`vm/out/kit.json` 에 판과 해시가 있다. `venus_proto` 는 앱의 렌더러와 게스트의 모듈이 말하는 통로의 판이고, 둘이 다르면 `kit.sh` 가 실패한다. 판을 올릴 때는 `venus/include/pocketop_venus_proto.h` 의 `PV_VERSION`.

## 다시 지으면 같은가

같다. 다른 두 기계(이 저장소의 CI 와 4코어 arm64 서버)에서 처음부터 지은 것이 산출물, 커널의 `headers.tar.zst`, `test-initrd`, 시험 프로그램까지 바이트가 같았다 (2026-12-31). 그래서 받은 APK 에 든 것이 이 소스에서 나왔는지는 `kit.json` 의 해시로 견줄 수 있다. 이것을 지키는 것:

- 컴파일러와 라이브러리는 `Dockerfile` 의 이미지 digest 와 snapshot 날짜로 고정한다.
- 저장소는 늘 컨테이너의 `/pocketop` 에 끼운다. 지은 경로가 산출물에 남아도 같다.
- 커널에 적히는 때와 기계는 `kernel/SOURCE` 의 `KERNEL_DATE` 와 정해 둔 이름이다.
- 묶음(cpio, tar)은 이름 순서로 담고 시각과 주인을 지운다.

avf 판의 Release 에 붙는 소스 묶음에는 상류의 소스가 `vm/dl/` 에 들어 있어, 받지 않고 짓는다. `VM_OFFLINE=1` 이면 짓는 컨테이너의 망을 끊는다. Release 를 낼 때마다 `tools/ci/source-rebuild-check.sh` 가 이 길로 지어 `kit.json` 을 견준다.

```sh
vm/venus/build.sh ndk && VM_OFFLINE=1 vm/kit.sh build
```

## 판 올리기

| 무엇 | 고칠 곳 | 같이 할 일 |
|---|---|---|
| 커널 | `kernel/SOURCE` | `kernel/build.sh config` 로 `config` 를 다시 만들어 함께 커밋. 줄기를 올리면 `kernel/README.md` 의 "폰에서 겪은 것" 부터 읽는다 |
| 커널 설정 | `kernel/pocketop.fragment` | 위와 같음 |
| `Dockerfile` 의 이미지나 snapshot 날짜, initrd 에 담는 우분투 프로그램 | `Dockerfile`, `system/build.sh` | `system/sources.sh update` 로 소스 꾸러미의 목록 `system/sources.txt` 를 다시 만들어 함께 커밋. `docs/third-party.md` 의 줄, 새 프로그램이면 `licenses/initrd.txt` 도 |
| Mesa, virglrenderer, NDK | `venus/SOURCE` | `docs/third-party.md` 의 줄. NDK 는 앱의 `ndkVersion` 과 같은 판 |
| RADV | `radv/SOURCE` | 상류의 `subprojects/*.wrap` 이 바뀌었으면 `RADV_WRAPS` 도. `docs/third-party.md` 의 줄, `licenses/radv-xclipse.txt` (상류의 `android/NOTICE.txt`) |
| v4l2loopback | `module/SOURCE` | `docs/third-party.md` 의 줄 |
| 영상 해독의 Mesa, xdesk, termux-va | `tools/video-decode-build/build.sh` 의 `MESA=` `XDESK=` `TERMUX_VA=` | 두 판이 함께 쓴다. `vm/video/build.sh` 와 그 시험도 함께. `docs/third-party.md` 의 두 줄 |
| 우분투의 KWin 이 갱신됨 | `kwin/SOURCE` | 줄을 더하고 앞의 줄은 남긴다. `vm/kwin/test.sh screen <판>`. 새 앱을 내야 커서 모션 블러가 돌아온다 |
| 처음 받는 우분투 | `system/SOURCE` | `vm/system/test.sh full` 로 받을 양과 자리를 다시 잰다 |
| 컴파일러와 시험의 우분투 | `Dockerfile` 의 snapshot 날짜 | 산출물이 모두 바뀐다 |
