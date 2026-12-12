# 외부 모니터를 120Hz 로: 왜 60Hz 에 묶이고, 어디에 틈이 있나

2026-12-05 조사. 결정은 [ADR-0030](../adr/0030-connect-race-resident-shell-process.md), 증상은 [F-01](../FINDINGS.md#f-01).
대상은 Galaxy S24 Ultra (SM8650, Android 17 계열)와 QHD 144Hz 모니터다. 근거는 AOSP, 퀄컴 CodeLinaro, 삼성 커널의 공개 소스와 폰의 `dumpsys` 다. 폰에 실린 바이너리가 공개 소스와 같다는 보장은 없다.

## 왜 60Hz 인가

연결은 커널 → HWC → SurfaceFlinger(SF) 순서로 정해진다.

1. **커널** (`dp_display.c`): EDID 의 선호 타이밍에 PREFERRED 를 붙인다. 선호가 60Hz 면 더 빠른 모드로 올려 주지 않는다. DeX 일 때만 50~60Hz 로 거르므로, DeX 가 아니면 120·144Hz 도 모드 목록에 남는다.
2. **HWC** (`HWDeviceDRM::InitializeConfigs`): PREFERRED 가 붙은 첫 모드를 현재 모드로 삼는다.
3. **SF**: hotplug 때 HWC 의 현재 모드를 **한 번** 읽는다. 그 뒤 외부 화면의 모드 요청은 퀄컴이 고친 `setDesiredMode` 가 맨 앞에서 버린다. 조건도 플래그도 없다.

## 틈

HWC 의 `HandleConnectedDisplays` 는 이렇게 돈다.

```
화면을 만든다 (선호 모드) ─▶ 폰 화면의 커밋 한 번을 기다린다 ─▶ SF 에 hotplug 를 알린다
                             └── 이 사이에 모드를 바꾸면 SF 는 바뀐 모드를 처음 값으로 읽는다
```

- 모드는 `vendor.qti.hardware.display.config.IDisplayConfig/default` 의 `setActiveConfig` 로 바꾼다. SF 를 거치지 않고, 셸 uid 가 부를 수 있다.
- 외부 화면은 `dpy = 2` 다. 쓰는 메서드(호출 번호)는 `isDisplayConnected`(1), `getConfigCount`(4), `getActiveConfig`(5), `setActiveConfig`(6), `getDisplayAttributes`(7) 다섯이다.
- 묻기는 `isDisplayConnected` 로 한다. `getActiveConfig` 는 화면이 없을 때 부를 때마다 경고 로그를 남긴다.
- 모드 번호는 연결마다 달라질 수 있다. 쓰기 전에 `getDisplayAttributes` 로 해상도와 주기를 확인한다.
- `service call` 은 프로세스를 띄우는 데 34ms 쯤 걸려 늦는다. 미리 떠 있는 프로세스가 있어야 한다.

실기에서 틈은 3~74ms 였고, 화면을 본 뒤 1~2.3ms 에 걸었다. 5번 꽂아 5번 이겼다.

연결된 **뒤에** 같은 호출을 하면 패널만 120Hz 로 돌고 SF 는 60Hz 로 그린다. 다시 읽게 하려면 다시 꽂아야 하고, 다시 꽂으면 선호 모드로 돌아간다. 그래서 경주가 필요하다.

## 막힌 길

다시 시도하기 전에 본다.

| 길 | 막힌 까닭 |
|---|---|
| `cmd display set-user-preferred-display-mode`, DisplayManager 의 모드 요청 | 모두 SF 의 `setDesiredMode` 로 모여 버려진다 |
| `service call SurfaceFlinger 1035` | 같은 검사. 셸에 권한도 없다 |
| `sfdo` | 모드를 바꾸는 명령이 없다 |
| `debug.*` 속성 | SF 의 검사에 조건이 없고 HAL 은 읽지 않는다 |
| `vendor.display.hdmi_cfg_idx` (HWC 가 꽂을 때 읽는 속성) | 벤더 속성이라 셸이 못 쓴다. 루트가 있어야 한다 |
| `/sys/class/dp_sec/*` 쓰기 | system 소유 |
| 삼성 MultiStar 의 고해상도 설정 | DeX 의 60Hz 거름만 푼다. DeX 를 안 쓰면 이미 풀려 있다 |
| 소프트웨어로 다시 연결 | HWC 가 화면을 새로 만들어 선호 모드로 돌아간다 |

EDID 를 바꾸는 장비(선호 타이밍이 120Hz 인 에뮬레이터)는 원리상 된다. 시험하지 않았다.

## 위험

- **검은 화면**: 모드 목록에 있어도 케이블이나 모니터가 못 내는 모드가 있다.
- **composer 가 죽음**: HAL 에 잘못된 번호를 보내면 composer 와 SF 가 다시 뜨고 모든 앱이 죽는다.
- **펌웨어 갱신**: sepolicy 가 이 서비스를 셸에 닫거나 틈이 달라질 수 있다.
- 폰 화면이 모니터보다 느리면 SF 가 폰 쪽을 GPU 로 합성할 수 있다 ([SF 조사](surfaceflinger-latency-2026-11.md)).

## 출처

- AOSP `android17-release`: SurfaceFlinger, `sfdo`
- CodeLinaro: SF 포크 `LA.QSSI.17.0.r1-12400-qssi.0`, 디스플레이 HAL `DISPLAY.LA.4.0.r5-04800-lanai.0` (`hwc_session.cpp`, `hw_device_drm.cpp`, `display_pluggable.cpp`)
- [삼성 SM8650 커널 모듈](https://github.com/samsung-sm8650/android_kernel_samsung_sm8650-modules) 의 `dp_display.c`
- [HzUnlock](https://github.com/npfp222/HzUnlock) 의 조사 글: 같은 기종에서 틈을 먼저 찾아 잰 기록. 라이선스가 코드 복사를 금하므로 사실만 참고했다
