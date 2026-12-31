# vm/swap: 폰의 램을 우분투의 스왑으로

S26 같은 폰은 가상 머신에 2GB 까지만 줄 수 있다([까닭](../../docs/avf/DESIGN.md#기준-폰과-메모리)). 한도에 걸리는 것은 게스트의 주소로 이어진 메모리뿐이라, 앱이 제 메모리에 담아 두는 것은 거기에 들지 않는다. 그래서 게스트가 식은 쪽을 앱에 맡기고, 볼 때 되찾는다.

```text
우분투 → 스왑 → /dev/pswap0 (../module/swap.c) → 창 끝의 2MB → swap_host.c (앱의 :vm 프로세스) → 앱의 메모리
```

| 파일 | 무엇 | 라이선스 |
|---|---|---|
| `pocketop_swap_proto.h` | 창 끝의 자리와 인사의 꼴. 차례표의 뜻이 머리에 있다 | GPL-2.0-only OR MIT |
| `swap_host.c`, `swap_host.h` | 앱 쪽. 앱(`android/app/src/avf/cpp/swap_jni.c`)과 시험이 같은 것을 쓴다 | MIT |
| `swap-host.c`, `test/swap_race.c` | 시험용: 리눅스에서 앱 노릇, 게스트에서 자리를 버리고 다시 쓰기를 섞으며 값을 보는 것 | MIT |
| [`../module/swap.c`](../module/swap.c) | 게스트의 모듈 `pocketop_swap.ko` | GPL-2.0-only |

- **켜는 차례**: 앱이 커널 인자 `pocketop_window` 의 셋째 값으로 자리를 주고 `pocketop.swap` 을 적는다. 모듈은 initrd 에서 올라 7006 을 듣는다. 디스크의 우분투가 답하면 앱이 7006 에 걸고, `/dev/pswap0` 이 생기면 `pocketop-swap.service` 가 켠다. 120초 안에 붙지 않으면 압축 스왑(zram)을 대신 켜고 사건 `swap` 으로 알린다.
- **자료를 잃지 않는 것**: 앱이 끊기면 읽기는 모두 오류다. 틀린 값을 주지 않는다. 앱은 그때 가상 머신을 끈다.
- **폰의 메모리가 모자랄 때**: 앱이 `limit_pages` 로 더 쓰지 않을 데를 정하면 `host_full` 이 서고, 모듈은 새 쓰기를 오류로 돌려보낸다. 커널은 그 쪽을 램에 그대로 둔다(zram 의 `mem_limit` 과 같은 길이다). 읽기와 버리기는 늘 된다. 계속 모자라면 우분투의 커널이 큰 프로그램 하나를 끝낸다.
- **버린 자리**: 커널이 스왑의 자리 하나를 비울 때마다 모듈이 듣고, 모아서 앱에 놓으라고 한다. 앱은 되쓰려고 32MB 까지는 쥔다.
- **zram 과 함께 쓰지 않는다**: 잰 것마다 더 느렸다. 램에 압축해 둔 것이 그 적은 램을 먹는다.
- 값과 선은 앱의 `vm/SwapPlan.java` 한곳에 있다.

시험은 `vm/system/test.sh swap` 이다.
