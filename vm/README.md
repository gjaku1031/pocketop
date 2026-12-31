# vm: AVF 판의 가상 머신에 드는 것

왜 이렇게 나눴는지는 [DESIGN.md](../docs/avf/DESIGN.md).

| 폴더 | 무엇 | 라이선스 |
|---|---|---|
| [`kernel/`](kernel/README.md) | 게스트 커널 6.12 LTS 의 설정, 우리 패치 둘, 산출물 검사 | GPL-2.0 |
| `module/` | GPU 와 화면의 모듈 `pocketop_gpu.ko`, 카메라의 `v4l2loopback.ko` | GPL-2.0-only (v4l2loopback 은 GPL-2.0-or-later) |
| [`venus/`](venus/README.md) | 게스트의 Vulkan 을 앱에서 실행하기: 앱 쪽 렌더러, 게스트의 Mesa, QEMU 시험 | MIT |
| [`relay/`](relay/README.md) | 우분투와 앱을 잇는 데몬 | GPL-3.0 |

`kernel/` 과 `module/` 에는 GPL-3.0 코드를 넣지 않는다. 커널은 GPL-2.0-only 라 둘을 한 파일로 묶을 수 없다. 모듈과 앱이 같이 쓰는 머리 파일 `venus/include/pocketop_venus_proto.h` 는 그래서 `GPL-2.0-only OR MIT` 다.

## 짓기

docker 가 있는 arm64 리눅스에서 한 줄이면 된다. 컴파일러, 상류 소스, NDK 는 모두 판과 해시로 고정되어 있다.

```sh
vm/kit.sh build      # 커널, 모듈, Venus → vm/out/ (4코어에서 30분쯤, 다음부터는 바뀐 것만)
vm/kit.sh test       # QEMU 시험. /dev/vhost-vsock 과 /dev/udmabuf 가 있어야 한다
```

`vm/out/` 은 앱에 넣을 자리 그대로다. 무엇이 어디에 가는지는 `kit.sh` 의 머리에 있다. 산출물은 저장소에 넣지 않는다. CI(`.github/workflows/vm-kit.yml`)는 이 폴더들이 바뀔 때만 짓고, 바뀌지 않았으면 캐시에서 꺼낸다.

`vm/out/kit.json` 에 판과 해시가 있다. `venus_proto` 는 앱의 렌더러와 게스트의 모듈이 말하는 통로의 판이고, 둘이 다르면 `kit.sh` 가 실패한다. 판을 올릴 때는 `venus/include/pocketop_venus_proto.h` 의 `PV_VERSION`.

## 판 올리기

| 무엇 | 고칠 곳 | 같이 할 일 |
|---|---|---|
| 커널 | `kernel/SOURCE` | `kernel/build.sh config` 로 `config` 를 다시 만들어 함께 커밋. 줄기를 올리면 `kernel/README.md` 의 "폰에서 겪은 것" 부터 읽는다 |
| 커널 설정 | `kernel/pocketop.fragment` | 위와 같음 |
| Mesa, virglrenderer, NDK | `venus/SOURCE` | `docs/third-party.md` 의 줄. NDK 는 앱의 `ndkVersion` 과 같은 판 |
| v4l2loopback | `module/SOURCE` | `docs/third-party.md` 의 줄 |
| 컴파일러와 시험의 우분투 | `Dockerfile` 의 snapshot 날짜 | 산출물이 모두 바뀐다 |
