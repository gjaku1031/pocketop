# 게스트 커널

kernel.org 의 6.12 LTS 에 패치 셋을 얹고, `alldefconfig`(arm64 의 Kconfig 기본값) 위에 [`pocketop.fragment`](pocketop.fragment) 를 올린다. 우분투의 커널과 달리 쓰는 것은 모두 붙박이다: 게스트의 `/lib/modules` 에는 이 커널의 것이 없다. [`config`](config) 는 거기서 나온 마지막 설정이고, 조각 한 줄이 무엇을 끌고 오는지 리뷰에서 보이게 커밋해 둔다.

```sh
vm/kernel/build.sh           # 짓고 검사한다
vm/kernel/build.sh config    # 조각을 고친 뒤
vm/kernel/check.py --selftest vm/kernel/out     # 검사가 정말 잡는지
vm/kernel/test-qemu.sh       # 공유 창의 시험
```

## 산출물에서 검사하는 것 (`check.py`)

지은 트리가 아니라 `Image` 를 연다. 하나라도 틀리면 빌드가 실패한다.

- 안에 든 설정(IKCONFIG)이 `pocketop.fragment` 의 모든 줄과 같은지
- `CONFIG_ARM64_HAFT` 가 꺼졌는지
- 장치에 상수 0 을 쓰는 virtio 함수의 기계어에 `wzr` 가 없는지

## 폰에서 겪은 것

| 겪은 것 | 까닭 | 한 것 |
|---|---|---|
| S26 에서 부팅이 PL030 시계 드라이버에 들어가 돌아오지 않고, virtio 기능의 아래 32비트가 모두 꺼져 보임 | 컴파일러가 장치에 쓰는 상수 0 을 `str wzr` 로 냈고, 그 0 이 다른 값으로 도착했다(crosvm 의 `invalid ack_features`). 하이퍼바이저가 31번 레지스터를 0 으로 보지 않는 것으로 추론한다. 비공개라 소스로는 확인하지 못했다. clang 은 그 명령을 내지 않아 구글의 커널은 걸리지 않는 것으로 보인다 | 패치 0002: 장치에 쓰는 0 은 늘 보통 레지스터를 거친다. S26(안드로이드 16)에서 확인했다. 안드로이드 17 은 아직 |
| 같은 자리 | 시계 드라이버가 없어도 된다 | `RTC_CLASS` 를 끔. 벽시계는 앱이 vsock 으로 맞춘다 |
| Dimensity 9500 의 폰이 통째로 다시 켜짐 (Podroid 의 이슈 127, 우리가 겪은 것은 아님) | `CONFIG_ARM64_HAFT` | 6.12 에는 이 설정이 없다. 커널 줄기를 올릴 때 생기므로 검사해 둔다 |
| 6.12 보다 새 커널이 기기마다 안 뜨고 기록도 없음 (koiTerminal 의 이슈 1) | 모른다 | 6.12 LTS 에 머문다. 커널 인자에 `earlycon` 을 넣어, 드라이버가 오르기 전에 멎어도 글이 남는다 |
| 안드로이드 17 의 일부 기기에서 부팅 첫머리에 명령어 오류 (Podroid 의 이슈 108) | MPAM 레지스터 | 6.12.124 에는 읽는 자리가 없다. `arm64.nompam` 은 해가 없어 함께 준다 |

## 9P 의 버퍼 (패치 0003)

폰의 파일은 9P 로 붙는다. 한 덩어리(msize)가 크면 요청이 줄어 빠르지만, 6.12 는 덩어리마다 그 크기의 이어진 물리 메모리를 달라고 한다. 오래 켜 둬 메모리가 조각나면 빈 자리가 많아도 못 얻고, 파일을 읽고 쓰는 일이 `Cannot allocate memory` 로 실패한다. 상류의 커밋 `e21d451a82f3`(6.19-rc1)을 그대로 옮겼다: 이어진 것이 없으면 흩어진 것으로 받는다.

- 앱은 이 고침을 믿고 128KB 씩 주고받는다(`PhoneMount.OPTIONS`). 이 패치를 빼면 그것도 32KB 로 되돌린다.
- 시험은 `vm/phonefiles/test.sh qemu fragment`. 우분투의 메모리를 조각낸 채 큰 파일을 쓰고 읽는다.
- 판을 올려서 받을 수는 없었다. 6.12.y 에도 6.18.y 에도 이 커밋이 없다 (2026-12-31, 6.12.124 와 6.18.71 까지 봄). 이 커밋을 고친 뒤 커밋도 없다.
- 짝이 되는 폴더 읽기의 고침 `b4d71bea1445` 는 6.12.y 에 이미 들어 있다.
- 6.12.y 를 올릴 때 이 커밋이 들어왔으면 패치가 얹히지 않아 빌드가 멈춘다. 그때 지운다.

## 공유 창 (패치 0001)

앱은 VM 을 만들 때 자기 메모리의 한 조각을 게스트 RAM 의 끝 쪽에 놓고, 커널 인자 `pocketop_window=<물리 주소>,<크기>[,<스왑 자리>]` 로 알린다. 커널은 그 자리를 처음부터 비워 두고 `/dev/pocketop-window` 와 `/sys/class/misc/pocketop-window/{start,size}` 를 낸다. GPU 모듈은 `pocketop_window_get()` 으로 받는다. 스왑 자리를 주면 크기의 끝에서 그만큼은 창에서 빠지고, 스왑 모듈([vm/swap](../swap/README.md))이 `pocketop_window_swap_get()` 으로 받는다.

- 주소와 크기, 스왑 자리는 2MB 의 배수. 스왑 자리는 크기보다 작다. RAM 밖이거나 커널·initrd·장치 표와 겹치면 받지 않고 `pocketop_window: REJECTED <까닭>` 을 적은 뒤 창 없이 뜬다.
- 장치 표는 RAM 의 마지막 2MB 에 온다. 그래서 창은 `RAM 끝 - 2MB - 크기` 부터다.
- 매핑은 보통 캐시 메모리다.

## QEMU 에서 볼 수 없는 것

`test-qemu.sh` 는 RAM·커널·initrd·장치 표의 자리와 GIC(ITS 없음)까지 crosvm 과 같게 놓는다. 다음은 폰에서만 보인다: PCI 의 CAM 방식 설정 창, 장치 표로 붙는 16550 콘솔, 하이퍼바이저가 메모리를 붙이는 방식, 위의 `wzr`.
