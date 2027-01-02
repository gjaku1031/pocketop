# vm/kwin: 커서의 모션 블러

빠르게 움직인 커서가 지난 장부터 이번 장까지 지나온 길을 따라 번지게 한다. 60Hz 모니터에서 커서가 띄엄띄엄 보이는 것을 줄인다. 게스트의 KWin 에 싣는 C++ 효과다. 왜 이 길인지는 [ADR-0089](../../docs/adr/0089-cursor-motion-blur.md).

| 자리 | 무엇 |
|---|---|
| `SOURCE` | 지을 우분투의 KWin 들 |
| `effect/trail.h` | 길의 셈: 받은 입력에서 한 박자 안의 길, 번짐의 세기, 다시 그릴 띠. KWin 을 모른다 |
| `effect/cursorblur.cpp` | 효과. 길을 따라 커서의 모양을 번지게 하고, 바탕이 어두우면 희게 밝으면 검게 칠한다 |
| `effect/meter.cpp` | 블러가 늘린 시간을 잰다 (`pocketop cursor-blur measure`) |
| `test/` | 진짜 KWin 을 가상 화면에 띄워 커서를 움직이고 나온 장을 보는 시험 |

```sh
vm/kwin/build.sh          # → out/pocketop_cursor_blur_<판>.so. 처음은 꾸러미를 받느라 15분쯤
vm/kwin/test.sh trail     # 길의 셈
vm/kwin/test.sh screen    # 나온 장과 게스트의 명령. 그림은 vm/build/test-kwin/ 에 남는다
```

- 켜고 끄는 것은 [`vm/session/cursor/`](../session/README.md) 의 `pocketop-cursor-blur` 다. `out/` 의 것은 모두 initrd 에 담긴다 (하나에 130KB).

## 우분투의 KWin 이 오르면
효과는 지은 꾸러미의 판에서만 실린다. KWin 의 안쪽은 판마다 달라도 되는 것이라, 맞지 않는 효과는 KWin 을 죽일 수 있다. 새 판을 만나면 앱은 블러를 쉬고 설정과 `pocketop cursor-blur status` 에 그렇다고 적는다.

1. `SOURCE` 에 줄을 더한다: 꾸러미의 판과 그 판이 든 snapshot 의 날짜. 앞의 줄은 남긴다. 우분투를 아직 올리지 않은 사람이 쓴다.
2. `vm/kwin/build.sh`, `vm/kwin/test.sh screen <판>`.
3. 새 앱을 낸다.

우분투를 올린 뒤 데스크탑을 다시 켜지 않았으면 앞 판의 KWin 이 앞 판의 효과로 계속 돈다.
