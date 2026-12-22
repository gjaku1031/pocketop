# 겪은 문제와 원인

증상이 다시 보이면 여기부터 찾는다. 항목은 증상 → 원인 → 대처 순이다.
번호는 코드 주석이 가리키는 이전 번호 그대로다. 빠진 번호(15·18·25·27)는 없어진 기능의 것이고, 42 는 처음부터 없다.
수치는 따로 적지 않으면 Galaxy S24 Ultra(One UI 9, Android 17)와 QHD 모니터에서 잰 것이다. 다른 기기에서는 다를 수 있다.

## 화면과 주사율

<a id="f-01"></a>
### F-01. 외부 모니터가 60Hz 로 붙는다 (연결 순간 경주로 풀림)
- 증상: 모니터가 120·144Hz 를 받는데 폰에서는 늘 60Hz 다.
- 원인: 연결되는 순간 퀄컴 HWC 가 EDID 의 선호 모드(1440p60)를 고른다. 그 뒤의 모드 바꾸기는 퀄컴이 고친 SurfaceFlinger 가 외부 화면이면 모두 거절한다. 대역폭 문제가 아니고, DeX 도 모드를 바꾸지 못한다.
- 대처: 연결을 알아챈 뒤 몇 ms 안에 셸 uid 로 디스플레이 HAL 에 고주사율을 건다. SF 가 그 모드를 읽어 간다 ([ADR-0030](adr/0030-connect-race-resident-shell-process.md), [조사](research/external-display-120hz-2026-12.md)). 이겼는지는 SF 의 `activeMode` 로 본다 (F-39).
- 같이 알게 된 것: 모니터를 빼도 SF 는 강제로 건 기준 화면을 지우지 않는다. 앱이 `sfdo reset-forced-pacesetter` 로 푼다.
  - 다시 볼 것: 12-05 실기에서는 남았는데, 안드로이드 공개 소스의 `Scheduler::unregisterDisplay` 는 뽑힌 화면의 강제 지정을 푼다. 삼성 판의 차이인지, 잰 때의 차이인지 모른다. 앱이 뽑을 때마다 풀기 전·푼 뒤·3초 뒤의 값을 남긴다 (`UnplugRecord`): 모니터를 한 번 뽑고 `pocketop log read display` 의 끝을 본다.

<a id="f-39"></a>
### F-39. 모니터는 120Hz 로 도는데 앱의 `Display` 는 60Hz 라고 한다
- 증상: 경주에 이겼는데도 문라이트가 60fps 를 요청하고 게스트도 60 으로 그린다.
- 원인: SF 는 연결될 때 HWC 의 모드를 읽지만 DisplayManager 는 처음 모드를 그대로 쥔다. `Display.getMode()`·`getRefreshRate()` 가 60 이고, `dumpsys display` 안에서도 값이 갈린다.
- 대처: 모니터의 주사율은 `ActualRefresh` 만 본다. 기준 화면이 모니터일 때 잰 Choreographer 박자를, 모드나 SF 가 확인한 주사율과 1% 안일 때만 쓴다. 확인 없이 받으면 120Hz 폰의 박자를 모니터 것으로 잘못 안다.

<a id="f-26"></a>
### F-26. 60Hz 모니터에 게스트가 120fps 로 그린다
- 증상: 컴포지터 통계의 GPU 프레임이 화면에 올린 장의 두 배다. 버퍼 반납이 늦어진다.
- 원인: 중첩 KWin 은 `wp_presentation_feedback` 의 `refresh` 하나로 제 주사율을 정한다. 거기에 "바라는" 주사율을 알려 주고 있었다.
- 대처: 둘을 나눴다 (`gui/OutputRefresh`). 바라는 값은 SF 요청에만 쓰고, 게스트에는 도는 주사율을 알린다.

<a id="f-07"></a>
### F-07. 컴포지터의 주사율 요청이 복사 경로에서는 듣지 않는다
- 원인: `nativeSetLayerFrameRate` 는 zero-copy 레이어에만 건다.
- 대처: 모니터 화면 쪽에서도 `SurfaceControl.Transaction.setFrameRate` 와 `preferredDisplayModeId` 를 건다.

<a id="f-02"></a>
### F-02. 폰과 모니터의 시계가 달라 주기적으로 끊긴다. 흔한 측정 도구는 그것을 못 본다 (F-24 를 합침)
<a id="f-24"></a>
- 원인: 기준 화면이 폰이면 SF 는 폰 박자(16.646ms)에 그림을 집고 모니터는 제 박자(16.680ms)에 보인다. 맥놀이가 한 바퀴 도는 8초마다 한 장이 밀리거나 겹친다.
- 대처: 기준 화면을 모니터로 바꾼다 ([ADR-0025](adr/0025-monitor-pacesetter-guest-adb.md)).
- **재는 법의 함정**: `dumpsys SurfaceFlinger --latency` 의 표시 시각은 기준 화면의 것이다. 기준이 폰이면 모니터에서 같은 장이 두 번 보여도 끊김 0 으로 나온다.
- 합성이 GPU 를 거치거나 레이어가 셋이면 release fence 도 모니터 vsync 가 아니다. 먼저 기준 화면과 GPU 합성 수를 확인하고 잰다.
- 폰 화면에 48Hz 를 요청하지 않는다. 폰은 그대로이고 앱 전체가 30fps 로 묶인다.

<a id="f-23"></a>
### F-23. 모니터 창을 다시 그리면 같은 화면의 영상이 한 박자 밀린다
- 증상: 마우스를 움직이는 동안만 영상이 끊긴다.
- 원인: 커서를 모니터 창에 그려, 움직일 때마다 2560×1440 버퍼가 통째로 GPU 를 거쳤다. 화면에 내보내는 쪽이 그 완료를 기다리느라 같이 올라가는 영상도 늦는다.
- 대처: 커서는 작은 레이어로 만들고 자리만 트랜잭션으로 옮긴다 (`CursorLayer`). 집힌 뒤 두 박자 걸린 프레임이 30초에 223 → 0.
- **모니터의 레이어는 둘까지다.** 셋(영상·커서·모니터 창)이면 HWC 가 다 받지 못해 위의 둘을 GPU 로 합친다. 그릴 것이 없을 때 모니터 창은 투명 영역으로 남겨 합성에서 빠지게 한다.

<a id="f-80"></a>
### F-80. 120fps 로 이어지는 화면은 한두 박자 늦은 채 굳는다 (밀림과 줄)
- 증상: 끊기지는 않는데 줄곧 늦다. 까닭은 둘이고 따로 생긴다. 겹치면 120Hz 에서 16ms 넘게 늦다.

| 무엇 | 어떻게 생기나 | 보이는 곳 (S24U 120Hz) |
|---|---|---|
| **밀림** | SF 가 표시를 한 번 놓친 뒤 모든 장이 두 박자 걸려 표시된다 (프레임 타임라인의 `SF_STUFFING`) | 집음→표시 7.0~7.8 → 15~16ms |
| **줄** | 장 하나가 집는 때를 놓쳐 다음 장과 함께 선다. 레이어가 backpressure 라 한 박자에 하나씩만 집힌다 | 보냄→집음이 한 박자를 넘음 |

- 밀림은 화면 하나의 일이라 커서 레이어와 문라이트 영상도 같이 늦는다.
- **평소 쓰는 화면에서는 보지 못했다**: 글이 흐르는 터미널(초당 47장), 60fps 영상, 빈 바탕화면에서 마우스를 줄곧 움직여도 밀린 시간이 0% 였다 (26~30초씩 한두 번). 박자마다 새 장이 나오는 화면에서만 0~100% 로 들쭉날쭉하다. 창 끌기와 부드러운 스크롤은 재지 못했다.
- 고치지 않고 둔다. 아래는 S24U 에서 해 보고 안 되는 것으로 확인한 길이다.

| 해 본 것 | 결과 |
|---|---|
| 밀리면 한 박자를 비우기 | **빈 박자 하나로 풀린다는 것은 틀렸다.** 빈 박자가 생긴 12번 가운데 바로 풀린 것은 1번. SF 가 그 박자에 화면 프레임을 만들지 않았는데도 다음 프레임이 두 박자였다 |
| 더 길게 끊기 | 풀리지만 이어지지 않는다. 0.2초는 한 번은 46초 넘게, 한 번은 1.1초 갔고, 2초는 3.9초 갔다 |
| 한 장을 버려 줄 비우기 | 줄은 비지만 1~6초 안에 다시 선다. 120fps 창에서 멈춤과 안 나간 장이 분당 3~6 → 25 |
| 커서 면이 다시 그리기를 켜지 않게, 컴포지터의 1초 규칙(`HOLD_RETRY_NS`)을 50ms 로 | 네 바퀴를 견줘 차이 없음. 지연은 규칙이 아니라 밀림을 따라간다 |
| 박자 오프셋 −4000~+2000us (`gui "pace commit …"`) | 게스트가 장을 보내는 때가 옮겨지지 않는다 |

- 함정: 켠 때와 끈 때를 한 번씩 재면 속는다. 밀림은 아무것도 안 바꿔도 몇십 초씩 있다 없다 한다. 보낸 뒤 처음 집힌 것과 짝지으면 줄이 안 보여 지연을 한 박자 짧게 센다.
- 재는 법: [DEBUGGING.md](DEBUGGING.md) 의 "한 장 밀림".

<a id="f-22"></a>
### F-22. 문라이트: 프레임을 보내는 때와 박자 (F-28·F-33 을 합침)
<a id="f-28"></a><a id="f-33"></a>
- 증상: 받은 fps 와 그린 fps 는 모두 60 이고 손실도 0 인데 눈으로는 끊긴다.
- 원인 1: 디코더가 내놓는 대로 보내면 한 박자에 두 장이 들어가고 다음 박자가 빈다. SF 가 앞의 것을 버리는데 앱의 통계에는 보이지 않는다.
- 원인 2: 기준 화면이 폰이면 모니터로 가는 합성이 줄을 선다. 하나가 vsync 를 놓치면 뒤의 것이 모두 한 박자씩 늦는다.
- 원인 3: 정확히 60.000fps 를 받으면 59.95Hz 모니터보다 빨라 20초에 한 장을 버린다.
- 대처: 기준 화면을 모니터로 걸고, 스트림을 잰 박자보다 3mHz 느리게 요청하고, 자체 페이서가 프레임마다 박자를 정해 준다 ([ADR-0016](adr/0016-moonlight-embedded-artemis-apollo.md)). 60초에 끊김과 버림이 0~2장이다.
- 남는 끊김은 늦게 나온 프레임이다. 늦음 받이를 늘리면 끊김이 줄고 지연이 는다.
- **디코더의 입력 스레드에서 로그나 통계를 만들지 않는다.** 10초마다 한 장이 20~38ms 늦었다.

<a id="f-145"></a>
### F-145. Sunshine 은 소수 주사율 요청을 초당 장 수로 읽는다
- 증상: 아직 겪지 않았다. 소스를 읽고 찾았다 (2026-12-13, 두 서버의 `master`). Sunshine 이 도는 PC 로는 시험한 적이 없다.
- 원인: 상류(Artemis)는 소수 주사율을 mHz 정수로 바꿔 보낸다 (59.948 → `maxFPS` 59948). Apollo 는 1000 이 넘으면 1000 으로 나눈다. Sunshine 의 `rtsp.cpp` 는 그대로 `framerate` 에 넣고, `video.cpp` 는 한 장에 줄 버퍼를 `bitrate / framerate` 로 정한다. 모니터에서 잰 주사율은 거의 늘 소수라 기본 설정에서 걸린다.
- 대처: Apollo 가 아니면 정수(60)를 요청하고 소수는 `clientRefreshRateX100`(5995)으로 알린다. Sunshine 은 이 값이 요청과 1% 안이면 그 주사율로 보낸다 (`StreamSettings.askedHz`·`clientRefreshX100`).
- 남은 것: 이 칸을 읽지 않는 옛 Sunshine 은 정확히 60 으로 보낸다. 59.95Hz 모니터면 20초에 한 장을 버린다 ([F-22](#f-22) 의 원인 3).

<a id="f-32"></a>
### F-32. S24U 의 디코더는 표준 저지연 키만으로는 QHD 한 장에 9ms 를 쓴다
- 원인: 상류는 디코더가 `FEATURE_LowLatency` 를 알리면 `low-latency=1` 만 넣는다. `operating-rate` 가 없으면 퀄컴 디코더는 스트림 fps 에 맞는 속도로만 돈다.
- 대처: 상류의 초저지연 설정을 기본으로 켠다 (`operating-rate=32767` 과 제조사 키). 디코드 9 → 2ms.
- 모르는 것: 전력과 발열은 재지 않았다.

<a id="f-34"></a>
### F-34. 문라이트로 영상을 볼 때의 끊김은 까닭이 셋이다
- 30·24fps 영상: PC 는 화면이 바뀔 때만 프레임을 보낸다. 페이서가 그 빈 자리를 "쉬었다" 로 보고 프레임마다 새로 시작했다. 건너뛴 프레임 수만큼 박자를 띄워 잇는 것(건너 이음)으로 고쳤다. 분당 40~87 → 1~2.
- 받는 길: 와이파이 라디오가 쉬거나(F-36), 다른 앱이 와이파이를 훑거나, VPN 주소로 돌아서 간다. 앱은 PC 주소가 여럿이면 사설 주소부터 두드린다. 사설 주소로 붙어도 VPN 앱을 지날 수 있다 (F-52).
- 스트림 PC: PC 가 찍은 간격부터 고르지 않으면 폰이 고칠 수 없다. `FrameTrace` 의 PC 시각으로 가른다.
- 영상의 fps 가 모니터와 다르면 "두 박자짜리 간격" 을 끊김으로 세지 않는다. PC 쪽 간격과 화면 쪽 간격을 견준다.

<a id="f-36"></a>
### F-36. LTE 가 붙어 있는 동안 와이파이가 2.2초마다 0.2초씩 멈춘다
- 증상: 스트리밍이 몇 분에 한 번, 2.24초 간격으로 네댓 번 멈춘다. 앱 없이 공유기로 ping 만 보내도 같다.
- 원인: 와이파이에 붙어 있어도 폰은 몇 분마다 셀룰러로 작은 패킷을 보낸다. 그때 붙은 LTE 대역이 공유기의 5GHz 채널과 겹친다고 모뎀이 알리면, 펌웨어가 와이파이 라디오를 잠깐씩 내놓는다. 와이파이 저지연 잠금으로 막지 못한다.
- 대처: 앱이 이 박자를 알아보고 폰 머리줄에 알린다 (`WifiNap`). 사용자가 할 수 있는 것은 모바일 데이터를 끄거나(38분에 멈춤 0), 공유기 채널을 겹치지 않는 쪽으로 옮기는 것이다. 모바일 데이터가 꺼져 있어도 통화·문자로 LTE 가 붙으면 쉴 수 있어, 그때는 채널 바꾸기만 권한다.

<a id="f-52"></a>
### F-52. 같은 집의 PC 에 사설 주소로 붙었는데 스트림이 VPN 앱을 지난다
- 증상: 25~75ms 멈칫이 잦다. 같은 PC·120Hz 에서 VPN 앱을 바꾼 앞뒤로 프레임 손실이 시간당 0.6번에서 12.6번으로 늘었다. VPN 탓은 설정과 숫자로 본 짐작이고 패킷으로 확인하지 않았다.
- 원인: 폰의 모든 주소를 받는 VPN 은 집 안 주소로 가는 패킷도 받아 제 프로세스에서 다시 내보낸다.
- 대처: 앱이 쓰는 망이 와이파이가 아니면 스트림 소켓을 모두 와이파이에 묶은 길을 먼저 두드린다 (`StreamWay`, `pocketop_network.c`). 400ms 안에 답이 없거나 다른 PC 가 답하면 원래 길로 간다.
- **묶기는 VPN 앱이 허락할 때만 된다.** VPN 앱이 `VpnService.Builder.allowBypass()` 를 부르지 않았으면 netd 가 EPERM 으로 거절한다 (`NetworkController::checkUserNetworkAccessLocked`). 2026-12 에 소스로 본 것: sing-box 앱은 설정에 있고 기본이 꺼짐, Tailscale 과 WireGuard 공식 앱에는 없다. 다른 길로 뚫지 않는다: 사용자가 VPN 앱에 맡긴 일이다.
- 거절된 채 VPN 을 지나고 손실이 잦으면 폰 머리줄에 알린다 (`VpnLoss`). 할 일은 VPN 앱에서 집 주소를 빼거나 우회를 허용하는 것이다. 이 앱을 VPN 에서 통째로 빼면 VPN 으로 ssh 하는 길이 끊긴다.

<a id="f-105"></a>
### F-105. 스트리밍 기록이 망·PC 탓을 "표시" 로 적는다
- 증상: `나빠짐: 표시` 줄이 많은데 같은 10초에 PC 가 건너뛴 장이나 몰려 온 장도 많다.
- 원인: 망·PC 의 수가 저마다의 문턱에 조금 못 미치면 남은 것을 모두 표시 탓으로 적었다. 12-06 ~ 12-12 의 10초 줄 1만 개쯤에서 표시로만 적힐 59개 가운데 58개는 화면에 난 탈의 절반 이상이 PC 가 건너뛴 장이나 몰려 온 장으로 풀렸다.
- 같이 있던 빈틈 둘 (코드를 읽어 찾았고, 얼마나 잦은지는 모른다):
  - PC 가 한 장을 오래 만들면 찍은 간격은 고른데 늦게 온다. 망이 늦은 것과 똑같이 보인다.
  - 패킷을 받는 스레드가 디코더에 바로 넣는다. 디코더가 자리를 내주지 않으면 그동안 받지 못해 다음 장이 늦게 받은 것으로 보인다.
- 대처: 프레임마다 벌어진 간격에서 PC 가 더 쓴 시간과 디코더를 기다린 시간을 빼 보고 누구 탓인지 센다 (`FrameTrace.blame`). 10초 줄의 `탓:` 이 그 수다. 화면에 난 탈의 절반을 푸는 단계를 까닭으로 적고, 표시는 앞이 모두 괜찮을 때만 적는다 (`BadSpell`).
- 모르는 것: PC 가 쓴 시간은 Apollo 가 알려 주는 값을 믿는다. 0 이면(모름) 망 탓으로 남는다.

<a id="f-41"></a>
### F-41. 다른 주사율로 이어 붙으면 PC 의 가상 디스플레이가 예전 주사율 그대로다
- 증상: 144 로 띄운 PC 세션에 120 으로 이어 붙으면 프레임은 고르게 120fps 로 오는데 창을 끌 때 끊긴다. 프레임 간격으로는 알 수 없다.
- 원인: Apollo 는 가상 디스플레이 세션에 이어 붙을 때 모드를 다시 걸지 않는다.
- 대처: 세션을 띄울 때 요청한 fps 를 PC 마다 적어 두고, 2% 넘게 다르면 PC 세션을 끝내고 다시 띄운다 (`RelaunchDecision`). 다른 기기가 띄운 세션은 알 수 없다.

<a id="f-47"></a>
### F-47. "와이파이·무선 디버깅을 봐 주세요" 라는데 무선 디버깅은 켜져 있다
- 원인: 폰이 앱의 페어링 키를 잊었다. 안드로이드는 `adb_allowed_connection_time`(기본 7일)이 지난 adb 키를 지운다. USB 키는 붙어 있는 동안 때를 새로 적지만 무선 키는 페어링한 때만 적어, 매일 써도 7일이면 지워진다 (AOSP 13·15·16 의 `AdbDebuggingManager` 로 확인. 기기에서 7일을 기다려 보지는 않았다).
- 가르는 법: 게스트 adb 의 `failed to connect to '주소': Connection refused`(따옴표와 까닭)는 포트가 닫힌 것이고, `failed to connect to 주소`(따옴표 없음)는 붙은 뒤 끊긴 것이다. 끊긴 것이 다 키 거절은 아니다. adb 가 STLS 답보다 TLS 악수를 먼저 보내는 경합도 같은 글이고, 기계가 바쁘면 잦다.
- 둘은 adb **서버**의 기록으로 갈린다: `Post-handshake SSL_peek failed` 는 키 거절, `Handshake failed in SSL_…` 는 경합이다. 앱도 이것으로 가려(`AdbCommands.drop`) 거절일 때만 다시 페어링하라고 알린다.
- 다시 안 생기게: 앱이 그 값에 0(지우지 않음)을 넣는다 (`KeyExpiry`). 개발자 옵션의 "adb 권한 승인 시간 제한 사용 안 함" 과 같은 값이다. 개발자 옵션을 끄면 설정 앱이 7일로 되돌리므로 값이 바뀔 때마다 다시 본다. 되돌리는 순간 이미 7일이 지난 키는 바로 지워진다. 그때는 다시 페어링해야 한다.
- 페어링 창이 열린 동안에는 `am start` 로 디버그 인텐트를 보내지 않는다. 앱이 앞으로 나와 창이 닫힌다.

<a id="f-53"></a>
### F-53. 무선 디버깅은 켜져 있는데 앱이 자기 포트를 못 찾는다
- 증상: 안드로이드 13(Galaxy Note20 Ultra)에서 페어링은 됐는데 프로세스 한도와 기준 화면이 "포트를 못 찾음" 으로 끝난다. 포트 번호를 손으로 넣으면 바로 붙는다.
- 원인: mDNS 의 연결 서비스(`_adb-tls-connect`)가 다른 폰 것만 들리고 이 폰 것은 없었다. `mdnsd` 가 `adbd` 보다 한 시간 늦게 다시 떠 있어, 그때 알림이 사라진 것으로 본다 (추정).
- 같이 본 것: 무선 디버깅을 켜 둔 채로도 포트가 바뀐 적이 있다. 적어 둔 포트는 언제든 낡는다.
- 대처: 이 폰의 알림이 안 들리면 127.0.0.1 의 임시 포트 범위를 훑어, adb 인사에 STLS 로 답하는 포트를 쓴다 (`LocalAdbd`). 적어 둔 포트도 먼저 adbd 인지 묻는다. 앱이 무선 디버깅을 껐다 켜지는 않는다. 다른 컴퓨터의 연결이 끊긴다.

<a id="f-153"></a>
### F-153. "무선 디버깅 연결됨" 알림이 자꾸 뜬다
- 증상: 앱을 쓰는 동안 안드로이드의 알림이 화면 위로 거듭 내려온다. 실기에서 19시간에 40번 붙었고, 절반은 30분마다 도는 메모리 정리였다.
- 원인: 안드로이드는 무선으로 붙은 **키**의 모음을 쥐고, 비었다가 하나가 들어올 때 알린다 (AOSP 13·15·16 `AdbDebuggingManager` 의 `mWifiConnectedKeys`). 앱은 기능마다 붙었다 끊었다.
- 헷갈리는 점: 세는 것이 연결이 아니라 키다. 같은 키로 둘이 붙어 있다가 하나만 끊겨도 그 키를 빼고 알림을 내린다. 그래서 오래 붙은 연결을 하나 두는 것으로는 막지 못한다. 다른 일이 따로 붙었다 끊기면 그다음 연결에 또 뜬다.
- 대처: 셸을 쓰는 일이 모두 연결 하나를 나눠 쓰고, 모니터가 꽂힌 동안 끊지 않는다 (`PhoneLink`, [ADR-0025](adr/0025-monitor-pacesetter-guest-adb.md)). 재는 법은 [DEBUGGING](DEBUGGING.md#무선-디버깅-연결).

<a id="f-57"></a>
### F-57. 안드로이드 17 에서 페어링 포트를 못 찾는다 (mDNS 오류 7)
- 증상: 새로 깐 앱이 페어링 포트를 찾지 못한다. 로그에 `mDNS 찾기 시작 실패 … 7`. `pm grant` 로 `ACCESS_LOCAL_NETWORK` 를 주면 바로 된다.
- 원인: 매니페스트에 `ACCESS_LOCAL_NETWORK` 를 적었다. targetSdk 36 이하인 앱은 `INTERNET` 이 있으면 이 권한을 저절로 받는데, 적으면 물어야 받는 권한이 된다.
- 대처: 적지도 묻지도 않는다 ([안드로이드 문서](https://developer.android.com/privacy-and-security/local-network-permission)). 사람이 폰 설정의 '근처 기기' 에서 끌 수는 있어, 꺼졌으면 페어링 알림과 권한 화면이 켜는 길을 알린다 (`LocalNetwork`).
- 함정: 저절로 받은 권한은 사람이 꺼도 `checkSelfPermission` 이 허용이라고 답한다. 앱옵 `ACCESS_LOCAL_NETWORK` 만 `ignore` 가 되니 둘 다 본다.
- 함정: 그 줄이 있던 판에서 허용하지 않은 채 새 판을 덮어 깔면 꺼진 상태로 넘어온다 (`dumpsys package` 의 `REVOKED_COMPAT`). '근처 기기' 에서 한 번 허용해야 한다.
- 꺼지면 집 안의 스트림 PC 로 가는 연결도 막힌다. 127.0.0.1 과 VPN 을 지나는 연결은 로컬 네트워크로 치지 않는다.

<a id="f-49"></a>
### F-49. 폰 화면 배경이 회색으로 보인다
- 원인 (추정): 안드로이드의 기본 포커스 강조. 배경 없는 뷰가 포커스를 쥐면 키보드·마우스를 쓴 뒤 흰 반투명 막이 덮인다.
- 대처: 포커스를 쥐는 뿌리 뷰에 `setDefaultFocusHighlightEnabled(false)`.

<a id="f-20"></a>
### F-20. 폰에서 잴 때의 함정
- `dumpsys SurfaceFlinger` 의 `handleNotAlive` 에는 배경화면 줄이 늘 섞인다. 우리 레이어 이름이나 pid 가 든 줄만 센다.
- 컴포지터는 10초 동안 새 프레임이 없으면 통계 줄을 쓰지 않는다. 멈춘 화면 말고 움직이는 페이지로 잰다.
- zero-copy 비율은 `perf` 줄의 zero-copy ÷ (copy + zero-copy) 다. `layer copy` 는 복사 경로가 아니다.

## 데스크탑과 GPU

<a id="f-03"></a>
### F-03. KWin 이 GPU 버퍼를 끝없이 만들다 메모리가 바닥난다
- 증상: `zink: couldn't allocate memory`, KWin 의 `GL_OUT_OF_MEMORY`, 프로그램이 줄줄이 죽고 검은 화면.
- 원인: 컴포지터에 `nativeSetFpsLimit(-1)` 을 주지 않으면 버퍼를 화면 주기마다 한 장씩만 돌려준다. KWin 은 기다리지 않고 새 버퍼를 만든다(597장, 8.3GB).
- 대처: `GuiService` 가 붙을 때 -1 을 준다. 버퍼 27장.
- 교훈: DroidDeck 부품을 가져올 때는 **DroidDeck 이 그것을 어떻게 초기화하는지**부터 견준다.

<a id="f-60"></a>
### F-60. 화면 전체가 계속 다시 그려지면 몇 분 만에 데스크탑이 죽는다 (커서 버퍼가 샘)
- 증상: 모니터가 안내 없이 검어진다. 컴포지터 로그는 `no gralloc buffer matches … 40x40` 이 쌓이다 `OUT_OF_DEVICE_MEMORY`, `file descriptor expected`, `disconnected: kwin_wayland` 로 끝난다.
- 원인: 중첩 KWin(6.6)의 `WaylandCursor::update` 는 커서 버퍼가 앞과 같으면 commit 하지 않는데, 그 전에 `importBuffer` 가 이미 버퍼를 잠갔다. 컴포지터가 커서 버퍼를 읽자마자 돌려주면 KWin 은 같은 버퍼를 또 집고, commit 이 없으니 돌려받을 일도 없다. 커서를 다시 그리는 장 둘에 버퍼 하나가 영영 잠긴다.
- 얼마나: 120fps 로 화면 전체를 다시 그릴 때 컴포지터의 fd 가 초당 약 116개 는다. 한도(32768)까지 계산으로 4분 반이고, 실제로는 7분이 못 되어 죽었다. 개요를 한 번 여닫을 때 약 56개. 글 스크롤, 120fps 로 그리는 작은 창, 포인터 움직임은 0.
- 대처: 커서 dmabuf 를 다음 버퍼가 붙을 때까지 쥔다 (`compositor.c` 의 `cursor_hold_buffer`). KWin 은 버퍼 둘을 번갈아 쓴다. 한도를 올리는 것은 죽는 때만 미룬다.
- 확인하는 법: KWin 의 `showfps` 효과를 켜고 컴포지터(`:wayland`)와 `kwin_wayland` 의 `/proc/<pid>/fd` 수를 센다.

<a id="f-61"></a>
### F-61. KWin 이 죽었는데 앱이 모른다
- 증상: 모니터가 안내 없이 검고, 폰의 우분투 데스크탑 타일을 눌러도 뜨지 않는다. 데스크탑을 끄고 켜야 뜬다.
- 원인 (폰에서 본 것): 죽은 KWin 이 끝나지 않는다. KCrash 가 충돌 보고 도구 `drkonqi` 를 띄우고 그것이 끝나기를 기다리는데, 창을 그릴 데스크탑이 없다. `ps` 에 `kwin_wayland` 아래 `drkonqi` 가 보인다.
- 원인 (끝나더라도): `startplasma-wayland` 가 띄운 `kwin_wayland_wrapper` 는 KWin 이 죽으면 열 번까지 혼자 다시 띄우고, 세션의 맨 위 프로세스는 그대로 산다. 앱은 맨 위만 지켜본다. 뜨는 도중에 거듭 죽으면 래퍼가 끝난 뒤에도 세션이 멈춘 채 남는다. `wayland-1` 소켓은 래퍼가 열어 쥐고 있어 KWin 이 없어도 연결된다 (Plasma 6.6.7, 컨테이너에서 잼).
- 대처: `pocketop-kwin` 이 KWin 에만 `KDE_DEBUG=1` 을 주어 KCrash 를 끈다. 래퍼가 KWin 을 두 번째로 부르면 `pocketop-kwin` 이 맨 위 프로세스를 끝낸다. 떴는지는 연결이 아니라 `wl_display.sync` 의 답으로 본다 (`GuiService.answers`).
- 5초 늦게 안다: 앱이 띄운 프로세스는 SIGTERM 이 막힌 채 뜨고(`/proc/<pid>/status` 의 `SigBlk`) 자식도 물려받는다. `pocketop-kwin` 이 보낸 SIGTERM 이 듣지 않아, 세션이 `plasma_session` 을 5초 기다리다 제 힘으로 끝났다. 로그의 `데스크탑 종료` 가 143 이 아니라 0 이면 이것이다. `pocketop-desktop` 이 데스크탑을 띄우기 바로 전에 막힘을 푼다. 컨테이너에서 5.3초가 0.4초 안이 됐고, 5.6초 걸리던 로그아웃도 같이 빨라졌다.
- 열려 있던 프로그램: Qt 프로그램은 KWin 에 다시 이으려다 스스로 죽는다 (보통 1초, CPU 를 줄인 컨테이너에서 3초). 그때 멈춰 있던 것은 남는다 (F-110).

<a id="f-62"></a>
### F-62. 복원한 뒤 데스크탑이 두 벌 뜬다
- 증상: 백업을 가져와 앱이 다시 열리면 모니터에 위 막대만 있거나 "데스크탑이 꺼져서 다시 띄우는 중" 이 되풀이된다. `tools/debug/desktop-count.sh` 가 "두 벌" 이라고 한다.
- 원인: 복원이 끝나자마자 내렸던 데스크탑을 풀어, 곧 끝날 메인 프로세스가 컴포지터(`:wayland`)를 새로 띄우고 Surface 를 넘겼다. 메인이 죽어도 `:wayland` 는 남아 첫 데스크탑을 띄우고, 새로 뜬 메인이 같은 프로세스에 붙어 또 하나를 띄운다.
- 메인이 죽었다 살아나는 다른 길(앱 오류, 설정 가져오기)도 같다. 묶은 쪽이 죽으면 안드로이드는 `GuiService` 인스턴스만 없애고 프로세스는 둔다. 다시 묶으면 새 인스턴스가 생겨 컴포지터를 또 시작하고, 데스크탑의 주인이 둘이 되어 서로의 것을 치운다. 쓰던 창은 모두 닫힌다.
- 대처 (둘째 길): `GuiService` 는 처음 인스턴스가 끝까지 컴포지터와 데스크탑을 쥐고, 새 인스턴스는 그 Binder 를 내준다. 쓰던 창이 남는다.
- 대처 (복원): 복원이 됐으면 데스크탑을 내린 채 앱을 다시 띄운다. 안 됐거나 다시 띄우지 않을 때만 푼다 (`BackupRunner.Run.showDesktop`).
- 확인하는 법: 로그의 `데스크탑 시작` 이 한 번이고 `desktop-count.sh` 가 "한 벌".

<a id="f-150"></a>
### F-150. 다른 앱을 쓰는 사이 데스크탑이 통째로 사라진다
- 증상: 메인 프로세스가 죽었다 다시 뜬 뒤 10초쯤에 열린 창이 모두 없어진다. `dumpsys activity exit-info` 에 `:wayland` 의 끝이 `kill all background` 로 남는다. 앱 화면을 그 전에 열면 창이 남는다.
- 원인: 우리 메모리 정리(`am kill-all`)가 죽였다. 이 명령은 쉬는 프로세스(oom_adj 900 이상)를 모두 죽인다. `:wayland` 를 묶는 것은 화면의 `GuiClient` 뿐이라, 안드로이드가 세션 서비스만 되살리면 묶은 곳이 없어 쉬는 프로세스가 된다.
- 대처: 되살아난 `PocketopService` 가 돌고 있는 `:wayland` 를 묶는다 (`CompositorHold`). 메모리 정리보다 먼저 한다. 돌고 있지 않으면 띄우지 않고, 프로세스가 내려가면 바로 푼다.

<a id="f-154"></a>
### F-154. 켠 데스크탑이 검은 화면이고 저절로 풀리지 않는다 (KWin 이 GPU 를 못 얻음)
- 증상: 모니터에 위 막대·바탕화면·터미널이 없다. 나중에 연 프로그램만 보이기도 하고, 내려도 그림이 남는다. 앱은 데스크탑이 떴다고 여긴다. 데스크탑을 껐다 켜면 낫는다. `files/gui/app.log` 에 `eglInitialize failed` / `EGL_NOT_INITIALIZED` / `Could not fulfill the requested compositing mode`, 컴포지터 로그에 KWin 의 창이 `memory buffer` 다 (정상이면 `dmabuf import`).
- 원인: 앱은 게스트 프로그램을 띄울 때마다 가짜 GPU 장치의 파일(`/sys/dev/char/<번호>/device/uevent`)을 비우고 다시 썼다 (`LinuxRuntime.gpuBinds`). 그 짧은 틈에 KWin 이 그 파일을 읽으면 libdrm 이 장치를 모른다고 하고 EGL 이 열리지 않는다 (`DRI2: failed to get compatible render device`). 앱을 켠 직후가 위험하다: KWin 이 GPU 를 여는 때에 앱이 무선 디버깅 같은 게스트 명령을 잇달아 띄운다.
- KWin 은 이때 끝내려고 하지만(`Exiting.`) 이벤트 루프가 돌기 전이라 끝나지 않고 소프트웨어 그리기로 물러난다. GPU 로 그리는 프로그램의 창은 그리지 못한다. KWin 이 GPU 로 그리면서 장치의 이름만 모르는 때(`No render node have been found`)도 화면은 검다: 파일을 쉬지 않고 다시 쓰며 네 번 켜니 세 번은 앞의 것, 한 번은 이것이었다.
- 얼마나 (안드로이드 13, Adreno 650): 덮어 깐 뒤 열기에서 한 번 났고, 같은 방법으로 14번 더 해서는 나지 않았다. GPU 열기를 6,000번 되풀이하는 동안 앱이 게스트 명령을 400번 띄우면 2번 실패했다. 명령이 없으면 1,500번에 0번, 파일을 쉬지 않고 다시 쓰면 1,500번에 360번이다.
- 대처: 내용이 같으면 쓰지 않고, 다르면 다른 이름으로 쓴 뒤 바꿔 넣는다 (`GuestFiles.put`).
- 대처 (다른 까닭으로 못 얻을 때): `pocketop-kwin` 이 KWin 에 무엇으로 그리는지 물어 소프트웨어면 데스크탑을 한 번 끝낸다. 다시 띄우는 것은 `DesktopOwner` 다. 이어서 또 못 얻으면 그대로 둔다. 장치의 이름만 모르는 때는 알아채지 못한다. 시험은 `tools/rootfs/kwin-death-test.sh`.
- 조심: KWin 이 그리기를 정하기 전에 D-Bus 로 `compositingType` 을 물으면 KWin 이 죽는다 (6.6, 코드로 읽음). `active` 를 먼저 묻는다.

<a id="f-110"></a>
### F-110. 데스크탑이 죽고 다시 떴는데 앞 데스크탑의 프로그램이 남아 있다
- 증상: KWin 이 죽은 뒤 Dolphin 이 보이지 않는 채 남고(약 220MB), 2분쯤 뒤 새 데스크탑에 창이 불쑥 나타난다. Kate 와 시스템 설정은 1초 안에 닫힌다. 노트20(커널 4.19)에서 봤다.
- 원인: KWin 이 죽을 때 Dolphin 의 주 스레드가 멈춰 있었다 (F-111, 지금은 고쳤다). 다른 까닭으로 멈춘 프로그램도 마찬가지다. 연결이 끊긴 것을 모르다가 깨어나서 다시 잇는데, 그때는 새 KWin 이 있다. 데스크탑 세션이 주는 `QT_WAYLAND_RECONNECT` 때문에 Qt 프로그램만 다시 잇는다. 이 변수는 값을 보지 않아 `0` 으로도 꺼지지 않고, 세션의 시작 스크립트에서 지워도 다시 들어온다.
- 대처: 데스크탑을 띄우기 바로 전에 앞 데스크탑의 화면에 이어져 있던 Qt 프로그램도 끝낸다 (`DesktopLeftovers`). 환경에 `DD_DESKTOP=1` 과 `WAYLAND_DISPLAY=wayland-1` 이 있고 `WaylandEventThr` 스레드가 있는 것이다. 환경만 보면 데스크탑 터미널에서 띄운 tmux 같은 일까지 잡힌다. 이어진 소켓을 직접 보는 길은 안드로이드가 앱에 막는다.

<a id="f-111"></a>
### F-111. 옛 커널에서 Dolphin·파일 열기 창·바탕화면이 2분쯤 멈춘다
- 증상: Dolphin 을 열거나, 파일 열기 창에 폴더가 보이거나, 바탕화면에 폴더가 생기면 그 프로그램의 주 스레드가 약 2분 멈춘다. 바탕화면이면 패널과 메뉴까지 멈춘다. `ps` 에 그 프로그램의 자식 `testparm` 과 `net` 이 좀비(`Z`)로 남는다. 노트20(커널 4.19)에서 쟀다.
- 원인: Qt 의 결함이다 (6.10.2, 2026-12 의 dev 도 그대로). 커널이 `waitid(P_PIDFD)` 를 모르면(5.4 전) Qt 는 `SIGCHLD` 처리기로 자식의 끝을 안다. `QProcess::startDetached` 는 그 처리기를 `vfork` 한 자식 안에서 단다. 그러면 달았다는 표시는 부모와 나눠 쓰는 메모리에 남고 처리기는 자식에만 달린다. 그 뒤로 부모의 `QProcess` 는 자식의 끝을 모른다.
- KDE 프로그램이 잘 걸리는 까닭: 파일을 읽는 KIO 워커를 `startDetached` 로 띄운다. 그다음 폴더가 공유된 것인지 보려고 `testparm` 과 `net` 을 부르며 30초씩 기다린다. `QProcess` 를 먼저 쓴 프로그램(Kate)은 걸리지 않는다.
- 대처: 훅이 `__interceptor_vfork` 라는 이름을 내놓는다 (`tools/hook-build/pocketop/qt-vfork.c`). Qt 는 이 이름이 보이면 `vfork` 대신 `fork` 를 쓴다.
- 12-20 부터 모든 커널: 상류 훅(DroidDeck#3594)이 `syscall()` 로 부른 `waitid(P_PIDFD)` 를 커널과 상관없이 `EINVAL` 로 답한다. Qt 는 그렇게 묻으므로 새 커널(S24U)에서도 `SIGCHLD` 길로 가고 같은 결함에 걸린다. 그래서 이름을 늘 낸다. 전에는 커널이 `P_PIDFD` 를 알면 숨겨 Qt 가 pidfd 를 썼다.
- 확인하는 법: `/proc/<pid>/status` 의 `SigCgt` 에 `0x10000`(SIGCHLD)이 있는지. 0 이면 아직 자식을 띄우지 않았거나 이것에 걸린 것이다.

<a id="f-04"></a>
### F-04. plasmashell·Chrome 이 아무 말 없이 죽는다
- 원인: PipeWire 클라이언트가 실시간 예산 0 을 `RLIMIT_RTTIME` 으로 걸고 자식이 물려받는다. 실시간 스레드가 생기면 커널이 SIGKILL 한다. `/proc/<pid>/limits` 의 `Max realtime timeout 0` 으로 안다.
- 대처: PipeWire 설정에 `module.rt = false`. 훅도 soft 0 을 걸지 않고 성공만 돌려준다.

<a id="f-05"></a>
### F-05. `/etc/machine-id` 가 비어 KDE 프로그램이 abort 한다
- 증상: `D-Bus library appears to be incorrectly set up`.
- 대처: `pocketop-desktop` 이 비어 있으면 만든다.

<a id="f-06"></a>
### F-06. 중첩 KWin 은 입력기에 키를 넘기지 않는다
- 증상: fcitx5 가 포커스는 받는데 키를 하나도 못 받는다. 원인은 찾지 못했다.
- 대처: 앱이 한글을 조합하고 `pocketop-ime` 가 글자만 넣는다 ([ADR-0008](adr/0008-desktop-hangul-ime.md)). 그래서 일본어·중국어 입력기는 쓸 수 없다.

<a id="f-16"></a>
### F-16. 컴포지터만 다시 뜨면 죽은 레이어가 화면을 가린다
- 증상: 재연결 뒤 화면이 옛 장면에 멈춘다. 통계는 `0 on screen`. `dumpsys SurfaceFlinger` 에 같은 이름의 레이어가 둘이다.
- 원인: zero-copy 레이어는 메인 프로세스의 SurfaceView 밑에 달려, `:wayland` 만 죽으면 남는다.
- 대처: `GuiClient` 가 다시 연결되면 SurfaceView 를 새로 만든다.

<a id="f-17"></a>
### F-17. 우분투 Chrome 은 영상 하드웨어 디코딩을 못 쓴다
- 원인: Linux Chrome 이 쓸 VA-API 경로가 없다. DroidDeck 의 가짜 V4L2 디코더는 Steam Remote Play 전용이다. 영상은 CPU 가 풀고 GPU 가 그린다.

<a id="f-48"></a>
### F-48. 데스크탑 알림이 안 뜨고 `notify-send` 가 25초 막힌다
- 원인: Plasma 는 시스템 트레이 안의 알림 위젯이 뜰 때 알림 서버를 연다. 패널에 트레이가 없으면 서버도 없다.
- 대처: 트레이가 없으면 `pocketop-tray.js` 가 한 번 단다. 트레이를 지우면 다시 난다.

<a id="f-58"></a>
### F-58. Firefox 창은 뜨는데 탭이 모두 바로 죽는다
- 증상: 어떤 주소도 열리지 않는다. 프로필의 `minidumps/` 에 탭 프로세스의 SIGSEGV 덤프가 쌓이고, 까닭은 `Shared memory PlatformHandle is not safe to map` 이다 (Firefox 162.0, Mozilla 의 arm64 패키지).
- 원인: Firefox 는 memfd 봉인을 쓸 수 있으면 `/proc/self/fd/N` 을 다시 열어 읽기 전용 fd 를 만든다. 안드로이드의 SELinux 는 그 다시 열기를 거부한다 (게스트에서 해 보면 EACCES, 봉인 자체는 된다). Gecko 소스는 main 을 읽은 것이고 162.0 의 것과 맞대 보지 않았다.
- 대처: `MOZ_SHM_NO_SEALS=1` 로 예전 길(`shm_open`)을 쓰게 한다. `/usr/local/bin/firefox` 감싸개가 Firefox 에만 준다. `/usr/bin/firefox` 를 바로 부르면 그대로 죽는다.
- 잃는 것: 봉인. Gecko 는 읽기 전용 fd 가 본래의 막는 길이고 봉인은 겹쳐 두는 방어라고 적는다. 탭의 샌드박스는 켜진 채다. 샌드박스를 끄는 변수로 풀지 않는다.
- 지금(12-20): 감싸개는 Firefox 를 공식 목록에서 내리며 이미 뺐다. 게스트 훅이 DroidDeck main(ff0338b5)으로 오르며 상류가 이 다시 열기를 풀었다: 거절된 읽기 전용 다시 열기에 같은 내용의 봉인한 memfd 를 준다 (DroidDeck#3734·#3905·#3942·#3767·#4279). 그래서 이 항목은 더는 해당하지 않는다. Chromium 158 계열 앱도 같은 고침을 받는다.

<a id="f-155"></a>
### F-155. 새로 뜬 터미널(ghostty)이 머신의 herdr 에 처음 붙을 때 드물게 세그폴트로 죽는다
- 증상: 붙은 지 몇 초 안에 종료 코드 139. 죽은 자리는 `io` 스레드, 주소 `0x108`, 우분투의 ghostty 1.3.0~us1-0ubuntu1.2 에서 `ghostty+0x14b63d4` ← `+0x148d7e4` (노트20, 2026-12-14). 죽지 않아도 herdr 가 물은 색의 답 일부가 사라질 수 있다. 백업 뒤에 처음 보였지만 백업과 상관없다.
- 원인: ghostty 1.3.x 의 버그. 셸에 보낼 글을 담는 32칸이 다 차 두 배로 늘릴 때, 줄의 맨 앞이 0번 칸이 아니면 아직 줄에 있는 칸을 다시 내준다 (`src/datastruct/segmented_pool.zig`). herdr 는 붙을 때 256색을 한꺼번에 물어 답이 260개쯤 밀린다. 한 번 크게 늘어난 뒤에는 넘치지 않아 새로 뜬 ghostty 에서만 난다. 죽는 것은 epoll 을 쓸 때뿐인데, 안드로이드는 io_uring 을 막아 늘 epoll 이다. 게스트 훅은 까닭이 아니다: 컨테이너에서 훅 없이 60번 중 13번, 훅을 끼우고 60번 중 11번 죽었다.
- 상류: [libxev#234](https://github.com/mitchellh/libxev/issues/234) 가 같은 죽음이다 (열려 있고, 칸 모음까지는 짚지 않았다). ghostty 1.4.0 은 이 모음을 없앴다 ([ghostty#13659](https://github.com/ghostty-org/ghostty/pull/13659)). 우분투 26.04 에는 1.4.0 이 없다 (2026-12-14).
- 대처: 훅이 ghostty 의 기계어에서 늘리는 셈을 두 배에서 네 배로 바꾼다 (`tools/hook-build/pocketop/ghostty-pool.c`). 고칠 네 자리는 모두 바꾸거나 하나도 바꾸지 않는다. 자리를 찾지 못하거나 바꾸지 못하면 그대로 두고 로그에 한 줄을 남긴다. 실행 파일에 적힌 꾸러미의 판이 1.4 이상이고 꼴이 없을 때만 조용하다 (우분투 꾸러미가 아니어서 판이 안 적힌 것은 1.4 여도 남긴다). 우분투의 ghostty 가 1.4 로 오르면 지운다.
- 다른 자리에서 죽으면: 우분투의 프로그램은 안드로이드의 tombstone 을 남기지 않으므로 `guest/libpocketopgpu/crash.c` 가 죽은 자리를 로그에 적는다. 문제 보고에 들어가고, 손으로는 `files/gui/app.log` 나 터미널 확장의 `~/.local/state/pocketop/ext/<확장>/log/` 에서 `pocketop-crash:` 를 찾는다.
  `#0` 의 파일이 `libgallium`·`libvulkan_*` 면 GPU 드라이버, `ghostty` 면 ghostty 다. 우분투는 ghostty 의 디버그 기호를 내지 않는다: 같은 판의 소스 꾸러미를 `-Dstrip=false` 로 빌드해 기계어를 맞대면 함수 이름이 나온다.

<a id="f-156"></a>
### F-156. Alt+1 을 눌러도 브라우저가 뜨지 않고 `kstart` 가 남는다
- 증상: 브라우저 창이 없을 때 Alt+1 을 누르면 아무 일도 없다. 누를 때마다 끝나지 않는 `kstart` 가 하나씩 늘어난다. 주소를 열 때는 `xdg-open` 이라 괜찮다.
- 원인: Plasma 6.6 의 `kstart --application` 은 `.desktop` 을 뗀 이름만 안다. 붙이면 `No such service ""` 를 내고, 띄우지도 끝나지도 않는다. 없는 프로그램의 이름을 줘도 같다. `xdg-mime` 의 답에는 `.desktop` 이 붙어 있다.
- 대처: `pocketop-browser` 가 이름에서 `.desktop` 을 떼고, 30초 안에 끝나지 않은 `kstart` 를 `KILL` 로 치운다 (되면 1초 안에 끝난다. 앱이 부르면 `TERM` 이 막혀 있다, F-61). 시험은 `tools/rootfs/browser-test.sh` (진짜 `kstart`)와 `desktop-default-test.sh`.

<a id="f-175"></a>
### F-175. CPU 로 그리는 프로그램이 GL 문맥을 만들자마자 `Illegal instruction` 으로 죽는다
- 증상: `LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe` 로 띄운 프로그램이 끝 코드 132 로 끝난다. Wine 없이 `es2gears_wayland` 도 같다. Wine 의 D3D 프로그램은 `EXCEPTION_ILLEGAL_INSTRUCTION`(c000001d) 뒤 `invalid frame` 을 남기고 끝난다 (12-20 S24U).
- 원인: Mesa 의 llvmpipe(LLVM 21)는 커널이 알리는 Features 가 아니라 CPU 이름을 보고 명령을 고른다. SM8650 의 코어 이름(cortex-a520·a720·x4)은 SVE2 를 뜻하지만 이 폰의 커널은 SVE 를 열어 주지 않는다 (`/proc/cpuinfo` 에 `sve` 없음). gdb 로 보면 JIT 코드의 SVE 명령(`index z1.s, #0, #1`)에서 죽는다. 같은 조건에서 softpipe 는 돈다.
- 대처: Wine 감싸개는 GPU(zink → Turnip)로 그리는 것이 기본이다. `POCKETOP_WINE_GPU=0` 으로 CPU 를 고르면 커널이 `sve` 를 알릴 때만 llvmpipe 이고, 아니면 softpipe 다 (`guest/rootfs/usr/local/lib/pocketop/wine/wine` 의 `cpu_driver`, [ADR-0071](adr/0071-wine-one-prefix-and-wrapper.md) 덧붙임).
- 남은 것: 데스크탑의 안전 모드(`pocketop-desktop.sh` 의 llvmpipe)에서 GL 을 쓰는 리눅스 프로그램은 같은 까닭으로 죽을 수 있다 (확인하지 않음). 정석은 Mesa 가 HWCAP 에 없는 SVE 를 끄는 것이다.

## 우분투 런타임

<a id="f-08"></a>
### F-08. 안드로이드 앱 샌드박스가 막는 것
- seccomp 이 `rseq`·`set_robust_list`·`clone3` 을 막는다 → glibc 를 패치한다 ([ADR-0004](adr/0004-glibc-patch-on-apt.md)).
- SELinux 가 앱 pty 의 `TCGETS2` ioctl 을 막는다 → glibc 2.42 이상에서 `isatty` 가 실패해 bash 가 빈 화면이 된다. 옛 번호(`TCGETS`)로 패치한다.
- `/sys/bus/pci/devices` 를 못 읽는다 → libpci 가 끝나 Chrome 의 GPU 프로세스가 죽는다. 빈 폴더를 묶어 준다.
- 이름 찾기: 12-20 부터 게스트 훅은 `getaddrinfo`·`gethostbyname` 을 DNS 서버에 직접 묻지 않고 rootfs 의 `run/nscd/socket` 으로 앱에 묻는다 (DroidDeck#4013). 앱은 안드로이드의 해석기로 답한다 (`guest/GuestNames`): 비공개 DNS·VPN(Tailscale 이름)을 따른다. 소켓이 없으면 rootfs 의 `/etc/hosts` 와 `localhost` 만 답하고 나머지는 `EAI_AGAIN` 이다 (`tools/hook-build/pocketop/names.c`). 훅은 답을 5초 기다리고 앱은 4.5초 안에 답한다: 기한이 지난 물음은 안드로이드에 묻지 않고, 같은 이름은 한 번만 묻는다. 소켓 파일이 지워지거나 rootfs 를 바꿔 넣으면 앱이 1초 안에 알아채 다시 연다. `resolv.conf` 의 서버는 그것을 직접 읽는 프로그램(`dig` 등)만 쓴다.

<a id="f-09"></a>
### F-09. dpkg 가 `Bad system call` 로 죽는다
- 원인: apt 가 libc6 를 올리면 위의 패치가 사라진다.
- 대처: apt 가 끝날 때마다 다시 패치한다 ([ADR-0004](adr/0004-glibc-patch-on-apt.md)).

<a id="f-10"></a>
### F-10. 있는 라이브러리를 `No such file or directory` 라 한다
- 원인: ld.so 는 RUNPATH 의 절대 경로를 훅을 거치지 않고 연다.
- 대처: 그 폴더를 `/etc/ld.so.conf.d/` 에 넣고 `ldconfig` 를 돌린다 (`pocketop-runpath-sync`, apt 뒤에 저절로).

<a id="f-11"></a>
### F-11. 게스트의 tar 가 폴더가 든 압축을 하나도 못 푼다: `openat2` ENOSYS
- 증상: `tar: a/f: Cannot open: Function not implemented`(함수를 구현하지 않았습니다), 종료 2. 크기와 상관없다. 폴더 없는 파일, 만들기(`tar c`), 파이썬 `tarfile`, `apt install` 은 된다. `dpkg-deb -x`, `apt-get source` 도 tar 를 띄우므로 같이 깨진다.
- 원인: 우분투의 tar 는 CVE-2025-45582 를 고친 1.35+dfsg-4ubuntu0.2(2026-06)부터 풀 폴더를 `openat2(RESOLVE_BENEATH)` 로 연다. 압축 안의 링크를 거쳐 폴더 밖에 쓰지 못하게 하려는 것이다. 안드로이드는 앱의 `openat2` 를 막는다.
  상류 훅은 "부르는 쪽(gnulib)이 스스로 걷는다" 고 보고 ENOSYS 를 돌려줬다. 우분투 26.04 는 glibc 2.43 에 `openat2` 가 있어 tar 에 그 코드가 묶이지 않았다.
- 언제부터: 게스트의 tar 가 ubuntu0.2 이상이면 앱의 모든 판(0.1.0~0.5.0)에서. 앱이 까는 우분투 base 26.04.1 에 이미 0.4 가 들어 있어 새로 깐 것도 같다. 전에는 "큰 압축" 이라고만 적혀 있었다.
- 대처: 훅이 길을 한 칸씩 `O_NOFOLLOW` 로 걸어 같은 약속을 지킨다 (`tools/hook-build/pocketop/openat2.c`). 밖으로 나가면 커널처럼 `EXDEV` 다. 플래그를 버리고 `openat` 으로 열거나 tar 를 낮은 판으로 묶어 두면 CVE 가 되살아나므로 하지 않는다.
- 남은 것: `RESOLVE_IN_ROOT`·`NO_XDEV`·`CACHED` 와 `syscall(SYS_openat2)` 로 직접 부른 것은 전처럼 ENOSYS 다. 우분투 데스크탑까지 깐 패키지 약 880개에서 glibc 의 `openat2` 를 부르는 것은 tar 하나였다.
- 시험: `tools/hook-build/test/openat2-test.sh` (진짜 커널의 답과 견주고, 진짜 tar 로 밖에 쓰기를 막는지 본다).

<a id="f-174"></a>
### F-174. 게스트의 망 장치 목록이 비어 Windows 프로그램이 망이 없다며 기다린다: netlink EACCES
- 증상: 망 어댑터를 묻는 Windows 프로그램(Wine)이 켜진 뒤 로그인까지 약 70초, 그 가운데 55초를 기다린다 (알아낸 것은 카카오톡). `WINEDEBUG` 기록에서 프로그램이 10초마다 `GetAdaptersInfo` 를 부르고, 그때마다 `err:nsi:update_if_table if_nameindex failed, errno 13.` 이 난다(12-15 실측 8번). 여섯 번쯤 뒤에 넘어간다. 앞서 `err:nsi:poll_events bind failed, errno 13.` 도 한 번.
- 원인 (SELinux 정책과 위 기록으로 확인, 폰에서 시스템 콜을 찍어 보지는 않음): 앱은 `targetSdk 28` 이라 SELinux 의 `untrusted_app_27` 이다. 안드로이드 13 부터 그 도메인에서 `NETLINK_ROUTE` 소켓의 `bind` 와 `RTM_GETLINK`(`nlmsg_readpriv`)가 빠졌다 (12 까지는 있었다, b/141455849). glibc 의 `if_nameindex`·`getifaddrs` 는 bind 한 뒤 `RTM_GETLINK` 를 보내므로 bind 에서 EACCES 로 끝난다. Wine 의 nsiproxy 는 `if_nameindex` 로 장치 표를 만들어 `GetAdaptersInfo` 가 빈 목록이다.
  같은 까닭으로 `SIOCGIFHWADDR` ioctl(앱에 열린 ioctl 목록 `unpriv_sock_ioctls` 에 없다), `/proc/net/*`(F-08), `/sys/class/net/*/` 의 파일도 앱은 못 읽는다.
- 대처: 진짜 함수가 EACCES·EPERM 일 때만 훅이 bionic 처럼 bind 없이 `RTM_GETADDR` 를 보내 주소를 받고(이것은 앱도 된다), 이름과 플래그는 `SIOCGIFNAME`·`SIOCGIFFLAGS` 로 채운다. netlink 가 아예 안 되면 `SIOCGIFCONF` 로 IPv4 만. `SIOCGIFHWADDR` 가 막히면 장치의 종류를 답한다: 루프백(0 주소), 또는 이더넷(브로드캐스트 장치). 그래야 Wine 이 lo 를 어댑터 목록에서 뺀다 (`tools/hook-build/pocketop/ifaddrs.c`).
- 기본 게이트웨이(0.5.5): 앱이 `/proc/net/route` 를 못 읽으면(EACCES) 훅이 netlink 경로 표로 같은 꼴의 파일을 만들어 준다. main 표에 더해, Android 가 망마다 따로 둔 표의 게이트웨이 있는 기본 경로도 넣는다. Windows 프로그램이 10초마다 `GetAdaptersInfo` 를 부르며 게이트웨이를 찾던 것(로그인이 느림) 때문이며, 폰에서 확인은 아직이다.
- MAC 과 연결 상태(0.6.0, ADR-0071): 0 주소면 `GetAdaptersInfo` 의 MAC 이 0 이라 MAC 으로 기기를 알아보는 윈도우 프로그램이 걸릴 수 있다. 진짜 MAC 은 앱이 못 읽고, 읽어도 남에게 기기를 알리는 값이라 쓰지 않는다.
  대신 게스트의 `/etc/machine-id`(데스크탑이 처음 뜰 때 무작위로 만든다)와 장치 이름의 해시로 지어낸 주소를 준다. 첫 바이트가 '로컬 관리·유니캐스트'(x2·x6·xA·xE)라 어느 제조사의 주소와도 겹치지 않고, 우분투를 다시 깔기 전까지 같다. machine-id 가 없으면 전처럼 0.
  Wine 의 nsiproxy 가 연결 상태(MediaConnectState)를 읽는 `/sys/class/net/<장치>/carrier` 도 막혀 늘 '모름' 이었다: 막혔을 때만 장치가 RUNNING 이면 1 을 준다. `address` 도 위의 주소로 준다.
- 남은 것: 주소가 없는 장치, `AF_PACKET` 항목(통계), 장치가 바뀌었다는 알림(Wine 의 `poll_events`)은 여전히 없다. 프로그램이 직접 여는 netlink(Chrome·Firefox 의 망 상태 감시)는 훅이 거치지 않는다.
- 시험: `tools/hook-build/test/ifaddrs-test.sh` (seccomp 로 netlink 의 bind 와 `SIOCGIFHWADDR`·`/sys/class/net/*/carrier` 를 막고, 막지 않은 glibc·커널의 답과 견준다. 지어낸 MAC 은 로컬 관리 비트·다시 물어도 같음·진짜 주소가 아님을 본다).

<a id="f-178"></a>
### F-178. 제 호스트 이름을 풀지 못한다: 빈 `/etc/hosts`
- 증상: Wine 이 `Failed to resolve your host name IP` 를 남기고, sudo 가 `unable to resolve host pocketop` 이라 한다 (12-20 S24U).
- 원인: 우분투 base 의 `/etc/hosts` 가 0바이트다. 게스트에는 제 이름을 알려 줄 다른 길(systemd-resolved 의 nss-myhostname 등)도 없다.
- 대처: 앱이 게스트를 준비할 때 `localhost` 줄과 제 이름 줄이 없으면 덧붙인다. 사람이 적은 줄은 그대로 둔다 (`guest/GuestHosts`). 훅의 이름 찾기는 앱의 소켓이 없을 때도 `/etc/hosts` 와 `localhost` 는 망 없이 답한다 (F-08).

<a id="f-12"></a>
### F-12. 훅을 빌드할 때 GCC 15 와 glibc 2.43 에서 막힌다
- 대처: `tools/hook-build/build-hook.sh` 가 `-Werror` 를 끄고 `pre.h` 로 `openat2` 선언 충돌을 피한다.
- 폰에 넣을 때는 임시 파일로 쓰고 `mv` 한다. 매핑된 파일을 제자리에서 고치면 쓰던 프로세스가 죽는다.

<a id="f-21"></a>
### F-21. 셸 맨 위에 `Failed to create stream fd` 가 세 줄 뜬다
- 원인: im-config 의 로그인 스크립트가 `systemd-cat` 을 부르는데 게스트에는 journald 가 없다.
- 대처: 그 스크립트가 알던 내용일 때만 빈 파일로 가린다 (`LinuxRuntime`).

<a id="f-115"></a>
### F-115. 한국어 폰인데 새로 깐 데스크탑의 글이 영어로 나온다
- 원인이 둘이다. 하나만 풀면 그대로 영어다.
- 원인 1 (번역 파일이 없다): 공식 Ubuntu base 의 `/etc/dpkg/dpkg.cfg.d/excludes` 가 `/usr/share/locale/*/LC_MESSAGES/*.mo` 를 뺀다. 데스크탑 팩에도 KDE 의 `.mo` 가 없다. `LANG`·`LANGUAGE` 와 로캘은 맞다.
  KDE 의 번역은 language-pack 이 아니라 각 패키지의 deb 안에 있다. language-pack 만 깔아서는 KDE 글이 바뀌지 않는다.
- 원인 2 (있어도 못 찾는다): glibc 는 `.mo` 를 안쪽의 open 으로 열어 훅을 지나지 않는다. `/usr/share/locale` 을 안드로이드의 루트에서 찾으므로 gettext 를 쓰는 모든 프로그램이 영어다. 노트20 에서 `bindtextdomain` 에 진짜 경로를 주면 한국어가 나오는 것으로 확인했다.
  훅이 없는 컨테이너에서는 드러나지 않는다: 폰과 다른 점이 훅인 시험은 훅을 얹고 돌린다.
- 대처 1: `pocketop-desktop-install` 이 한국어로 새로 깔 때 `path-include` 를 더하고(`dpkg.cfg.d/pocketop-lang`, 뒤의 `apt upgrade` 에도 남는다), 깔린 패키지의 deb 를 다시 받아 한국어 `.mo` 만 꺼낸다. 빠진 파일은 dpkg 의 파일 목록(`info/*.list`)으로 안다: 뺀 파일도 거기 적힌다.
- 수치 (컨테이너, rc7 팩): 138 MB 를 더 받는다. 영어면 0.
  이미 깔린 데스크탑은 바꾸지 않는다.
- 대처 2: 훅이 `bindtextdomain`·`textdomain` 을 받아 게스트 폴더의 진짜 자리를 glibc 에 준다 (`tools/hook-build/pocketop/gettext.c`). 우분투의 glibc 가 따로 보는 `/usr/share/locale-langpack`(GTK, coreutils 의 번역)도 맞춘다. 훅은 앱과 함께 바뀌므로 번역 파일이 이미 있는 우분투에는 앱 업데이트만으로 먹는다.
  폴더를 정하지 않고 번역만 찾는 프로그램에는 이것이 닿지 않는다. 셸 스크립트가 쓰는 `gettext` 명령이 그렇다. 이 명령은 `TEXTDOMAINDIR` 이 있으면 폴더를 정하므로 훅이 시작할 때 이 변수에 `/usr/share/locale` 을 넣어 준다. 이 변수를 보지 않으면서 `dgettext` 만 부르는 프로그램은 영어로 남는다 (아직 만나지 못했다).

<a id="f-30"></a>
### F-30. 우분투 파일을 Java 로 훑으면 앱이 통째로 죽는다
- 원인: 이름이 UTF-8 이 아닌 파일이 있으면 `File.list()` 가 debuggable 빌드에서 abort 한다. release 빌드에서는 이름이 깨진다.
- 대처: 우분투 트리는 Java 로 돌지 않는다. 묶기와 풀기는 tar(`GuestTar`), 지우기는 셸(`Trees`)로 한다.

<a id="f-56"></a>
### F-56. 복원한 우분투에서 절대 링크가 어떤 때만 열리지 않는다
- 증상: 절대 경로로 열면 되는데 그 폴더 안에서 이름으로 열거나 ld.so 가 열면 "No such file or directory".
- 원인: 훅은 절대 링크를 폰의 진짜 경로(`…/files/linuxfs/usr/…`)로 만들고, 읽을 때 앞부분을 뗀다. 그래서 게스트 tar 가 담은 백업에는 `/usr/…` 로 들어 있다. 그대로 풀면 커널이 폰의 `/usr` 를 찾는다. 훅은 절대 경로로 열 때만 링크를 대신 따라간다.
- 대처: 풀 때 지금 앱의 우분투 경로를 다시 붙인다 (`backup/Relocation`). 폰을 가리키는 것(`/proc`, `/sdcard` 들)은 둔다.

<a id="f-59"></a>
### F-59. 백업을 가져온 뒤 앱이 다시 열리지 않고 홈 화면에 멈춘다
- 증상: 앱이 꺼지고 폰 홈만 남는다. 세션 서비스는 되살아나지만 화면과 데스크탑이 없다 (노트20, 안드로이드 13).
- 원인: 알람에 화면 열기를 맡기고 프로세스를 끝냈다. 알람은 5초 뒤에 왔고, 그때는 보이는 화면이 없어 안드로이드가 막았다 (logcat `Abort background activity starts`).
- 대처: 앱이 앞에 있는 동안 다른 프로세스의 빈 화면을 띄우고, 그 화면이 앱을 끝낸 뒤 다시 연다 (`RestartActivity`).

<a id="f-37"></a>
### F-37. 게스트의 Claude Code 가 있는 파일을 못 연다
- 원인: 실행 파일이 `openat` 을 libc 를 거치지 않고 직접 불러, 훅이 경로를 바꾸지 못한다.
- 대처: 훅이 동적 프로그램의 `svc` 자리를 메모리에서 스텁으로 가는 분기로 바꿔 훅의 래퍼로 넘긴다. Cortex 의 방식을 옮겼다 (`tools/hook-build/pocketop/rawsys.c`, [조사](research/hook-direct-syscall-2026-12.md)). 12-20 까지는 Bun 실행 파일만 seccomp 덫으로 받았다.
- 새 판에서 다시 날 수 있다 (번호를 다른 꼴로 정하는 svc). 훅은 Bun 실행 파일에서 그런 것을 보면 게스트의 `/var/log/pocketop-rawsys.log` 에 한 줄 남긴다. 그 줄이 보이거나 새 판이 나오면 `tools/hook-build/count-svc.py` 로 훅이 못 받는 자리가 있는지 본다.
- 끄기는 `DDNATV_RAW_PATHS=0` 이나 게스트의 `/etc/pocketop/rawsys-off` ([DEBUGGING](DEBUGGING.md#직접-시스템-콜-받기-끄기)), 걸린 호출 보기는 `DDNATV_RAW_LOG=<절대 경로>`.
- dlopen 한 Go 라이브러리(Electron 의 `.node` 애드온 등)도 받는다 (12-21, 고루틴 스택이 작아 큰 스택으로 옮겨 처리한다. [조사](research/hook-direct-syscall-2026-12.md#dlopen-한-go-라이브러리-12-21)). 그 전에는 Go 런타임이 든 Electron 프로그램이 Go 코드의 임시 파일을 못 만들어 첫 동기화에서 멈췄다.
- 빼는 것: Widevine 모듈(`libwidevinecdm.so`). 0.6.0 시험판에서 Chrome 의 보호된 영상이 00:00 에서 돌기만 했다. 그 모듈의 직접 부른 `openat` 한 자리를 고치면 라이선스를 받은 뒤 세션이 끝나지 않는다 (S24U, Chrome 158, Widevine 4.10.3112: 임시 프로필로 끄고 켜며 견줌). 까닭은 모듈 안이라 보지 못했다.

<a id="f-38"></a>
### F-38. S24U 는 안드로이드 가상 머신(AVF)을 못 쓴다
- 원인: 퀄컴 칩이 보호되지 않는 VM 을 지원하지 않는다. `/dev/kvm` 이 없고 `ro.boot.hypervisor.vm.supported` 가 비어 있다.
- 뜻: 안드로이드의 리눅스 터미널이나 VM 으로 윈도를 돌리는 길은 없다. 게스트는 훅으로 돌린다 ([ADR-0003](adr/0003-proot-free-guest.md)).

<a id="f-44"></a>
### F-44. 데스크탑을 다시 설치하면 소리가 안 난다
- 원인: 데스크탑 팩의 dpkg 상태에 PipeWire 소리 묶음이 적혀 있다. 이름 없이 돌린 `apt -f install` 이 그 짝을 채우며 `pulseaudio` 를 지운다.
- 대처: 설치가 그 묶음을 먼저 지우고 `pulseaudio` 를 깐다. `/etc/apt/preferences.d/pocketop-sound` 가 다시 들어오는 것을 막는다.

<a id="f-51"></a>
### F-51. 바탕 터미널에 빨간 "Command failed" 띠가 늘 보인다
- 원인: ghostty 는 셸을 pidfd 로 지켜보는데, 5.10 보다 옛 커널은 그 여는 플래그(`PIDFD_NONBLOCK`)를 거절한다. ghostty 는 거절을 성공으로 읽어, 살아 있는 셸이 실패로 끝났다고 안다. 노트20(커널 4.19.113)에서 쟀다.
- 이때의 종료 코드는 정해지지 않은 값이다. 0 이 나오면 띠 대신 창이 바로 닫힌다.
- 대처: 훅이 ghostty 의 그 두 호출을 대신 답한다 (`tools/hook-build/pocketop/pidfd.c`). 셸이 정말 실패하면 띠가 그대로 나온다.

<a id="f-144"></a>
### F-144. 서버의 herdr 에 붙는 데 3~4초 걸린다, 뗄 때 ConnectionReset 한 줄이 남는다
- 증상: 서버에 붙고 첫 화면까지 3.4~4.3초 (노트20, 왕복 42ms). herdr 에서 떼면 `Error: Os { code: 104, kind: ConnectionReset … }` 가 한 줄 나온다.
- 원인 (시간): herdr 0.9.5 는 화면을 띄우기까지 ssh 를 다섯 번 차례로 부른다. 보통 리눅스에서는 herdr 가 스스로 `ControlMaster=auto` 를 주어 연결 하나를 나눠 쓰는데(`/tmp/hssh-<uid>`), 폰에서는 다섯 번 다 새로 맺는다.
- 컨테이너에서 왕복 42ms 로 잰 것: 나눠 쓰면 1.43초, 다섯 번 새로 맺으면 3.07초. 확장 ssh 1.0.2 와 1.1.0 은 같다.
- 확장이 나눠 쓰게 할 수는 없다: ssh 는 나눠 쓰는 소켓을 `link()` 로 제자리에 놓고, 안 되면 연결째 끝난다 (`link mux listener … No such device or address`). 폰에서 소켓의 `link` 가 안 되는 까닭은 [F-165](#f-165).
- 원인 (한 줄): herdr 가 내는 글이다. 떼는 것은 잘 됐고 해가 없다.

<a id="f-165"></a>
### F-165. 강제로 죽은 뒤 LibreOffice 가 아무 말 없이 열리지 않는다
- 증상: LibreOffice 를 켜 둔 채 데스크탑을 끄거나 프로그램이 강제로 죽으면 다시 열리지 않는다. 데스크탑을 다시 켜도 같다 (v0.4.0 까지, 노트20).
- 원인: 유닉스 소켓의 이름은 108바이트까지다. rootfs 의 경로가 55자라 게스트에서 53자가 넘는 이름은 들어가지 않고, 훅이 `/tmp/.ctx_sock_<해시>` 로 바꿔 묶는다. 원래 이름에는 파일이 없어서 `stat` 은 '없음' 이고, 프로그램은 남은 소켓이 있는 줄 모른 채 묶다가 `EADDRINUSE` 를 받는다. `chmod`·`rename` 도 같은 까닭으로 안 됐다. 소켓의 `link` 는 지금도 안 된다: 폰은 앱의 `link()` 자체를 막고, 훅의 흉내는 소켓을 열다 `ENXIO` 로 끝난다.
- 대처: 훅이 묶은 소켓 파일을 제 이름의 자리로 옮긴다 (`tools/hook-build/pocketop/long-sock.c`). 커널은 소켓을 이름이 아니라 파일로 찾으므로 옮겨도 붙는다. 해시한 이름은 그 파일을 가리키는 링크로 남는다.
- 소켓을 쥔 프로세스가 있는지는 **데이터그램** 소켓으로 붙어 보면 안다: 없으면 `ECONNREFUSED`, 있으면 `EPROTOTYPE`. 스트림으로 붙어 보면 묶고 아직 `listen` 하지 않은 서버도 `ECONNREFUSED` 라 죽은 것과 구별되지 않는다.
- 정적 Go 프로그램은 훅 대신 `gosys.c` 를 지나 해시한 이름에 바로 묶는다. 그래서 강제로 죽은 Go 서버는 스스로 다시 열지 못했다(#166). 이제 묶을 때 같은 법으로 죽은 것인지 보고 치운다 (`tools/hook-build/patches/pocketop-166-gosys.patch`, 훅과 같은 잠금). 얌전히 끝나면 남는 것이 없다: Go 는 `getsockname` 이 준 이름을 지운다.
- `sendto`·`sendmsg` 에 소켓의 경로를 주면 짧은 이름도 `ENOENT` 였다(#166). 훅과 `gosys.c` 가 이제 `connect` 처럼 바꾼다.
- `gosys.c` 는 프로그램 파일의 빈칸에 들어간다. 상류의 것(9216바이트)보다 커지면 빈칸이 모자라 고치지 못하는 Go 프로그램이 생기므로 빌드가 크기를 막는다.
- 하지 않는 것:
  - Go 가 아닌 정적 프로그램(musl 로 만든 Rust 등)과 1.19 전의 Go: 훅도 `gosys.c` 도 실리지 않아 손댈 자리가 없다. 게스트 경로 자체를 모르므로 소켓만의 문제가 아니다.
  - Go 서버의 긴 이름에는 여전히 파일이 보이지 않는다(`stat` 은 '없음'). 붙는 것은 된다. 산 Go 서버의 이름을 지우고 바로 같은 이름에 또 여는 것은 `EADDRINUSE` 다.
  - `sendmmsg` 에 준 유닉스 소켓 경로는 바꾸지 않는다. 쓰는 프로그램을 찾지 못했다.

<a id="f-180"></a>
### F-180. 저장소 권한을 선언하면 앱이 만든 파일도 경로로 열지 못하고, 받으면 묶지 않은 `/sdcard` 도 우분투에 보인다
우분투에서 폰 파일 쓰기([ADR-0078](adr/0078-phone-files-in-ubuntu.md))를 만들며 안드로이드 17 의 AOSP 소스(`android17-release`)와 진짜 훅으로 확인했다. 폰에서 잰 것이 아니다.
- targetSdk 28 인 앱은 READ·WRITE_EXTERNAL_STORAGE 를 받으면 공용 폴더 전체를 경로로 읽고 쓴다 (`SoftRestrictedPermissionPolicy` 의 `OP_LEGACY_STORAGE`, MediaProvider 의 `shouldBypassFuseRestrictions`). 제조사가 고친 폰은 다를 수 있다.
- 권한을 **선언만 하고 받지 않으면** 앞보다 좁아진다. 선언하지 않은 앱은 제가 만든 파일을 경로로 열 수 있지만, 선언한 앱은 옛 규칙을 따라 EACCES 를 받는다. MediaStore 로는 제 파일이 그대로 열린다. 그래서 앱이 내보낸 파일은 MediaStore 로 연다 (`phonefiles/PhoneStorage`).
- 훅은 `/sdcard` 와 `/storage` 를 안드로이드의 경로로 보고 rootfs 로 바꾸지 않았다 (상류 `hook/paths.c` 의 `is_android_host_path`). 묶기를 빼도 폰의 파일이 보이고, rootfs 에 `sdcard` 폴더가 있으면 `--one-file-system` 을 준 백업 tar 가 폰의 파일을 담았다.
  - 12-22 의 훅부터(DroidDeck#4626) 폰 저장소는 훅이 스스로 가린다. **켜는 신호는 묶기 목록이다**: `/storage/emulated/<숫자>` 를 제 이름으로 묶은 줄이 있으면 열고, 묶기가 하나라도 있는데 그 줄이 없으면 `/sdcard`·`/storage/emulated`·`/storage/self` 를 rootfs 의 것으로 본다. 앱이 그 줄 없이 `/storage/emulated/0:/sdcard` 만 주면 켜 두어도 `/storage/self/primary` 가 막혀서, 켤 때 그 줄도 준다 (`guest/PhoneBind`).
  - SD 카드(`/storage/<이름>`)와 `/storage` 의 목록은 여전히 지나가므로 두 이름을 묶어 가리는 것은 그대로 둔다.
- 두 이름을 rootfs 의 것으로 묶으면 그 이름으로는 막히지만 **폰을 가리키는 링크로는 그대로 읽고 쓰고 지운다**: 길 가운데의 링크와 상대 경로로 연 링크는 커널이 따라간다. 12-22 의 훅은 전체 경로로 연 파일 링크 하나만 막는다 (그 전에는 이것도 닿았다). 폰의 대역을 다른 이름으로 두고 시험하면 이것이 드러나지 않는다.
- 앱이 권한을 스스로 내려놓는 길은 안드로이드 13 부터의 `Context.revokeSelfPermissionsOnKill` 이다. 권한을 '이번만 허용' 으로 바꾸고, uid 의 프로세스가 모두 사라진 순간 거둔다 (`OneTimePermissionUserManager`, 스스로 거둔 것은 기다림 0. `android13-release` 와 `android17-release` 에서 확인). 포그라운드 서비스가 돌거나 같은 uid 의 프로세스가 하나라도 있으면 남는다. targetSdk 28 의 파일 접근은 READ·WRITE_EXTERNAL_STORAGE 만 보므로 (MediaProvider 의 `PermissionUtils`) 이 둘이 거둬지면 링크로도 막힌다. 안드로이드 13~16 에서는 끄는 중에 카메라·마이크·알림을 허용하면 이 예약이 취소되어 한 번 더 종료해야 한다.
- 대처: 두 이름을 늘 가리고 (`guest/PhoneBind`), 끄면 권한을 내려놓으며 거둬질 때까지 "끄는 중" 으로 보인다 (`phonefiles/PhoneFilesSwitch`). 시험은 `tools/hook-build/test/phone-files-test.sh`: 진짜 이름에서 링크 너머까지 본다.

<a id="f-168"></a>
### F-168. 프롬프트와 파이썬의 현재 폴더가 폰의 긴 경로로 나온다
- 증상: Konsole 의 프롬프트가 `~` 대신 `/data/user/0/…/files/linuxfs/home/ubuntu` 다. `env -u PWD bash -c pwd`, 파이썬의 `os.getcwd()` 도 같다 (v0.4.0 까지). 터미널이 `PWD` 를 넘기면 셸이 그 값을 믿어 드러나지 않는다.
- 원인: 훅이 `realpath` 와 `/proc/self/cwd` 의 답에서는 rootfs 의 앞부분을 떼지만 `getcwd` 에서는 바인드한 폴더(`/sdcard` 등)만 바꿨다.
- 상류(12-20 확인): DroidDeck#3481 은 `getcwd(NULL, …)` 의 바인드한 폴더만 고쳤고 rootfs 앞부분은 여전히 떼지 않는다. #3734 는 오히려 `/proc/self/cwd` 를 `getcwd` 처럼 긴 경로로 답하게 바꿨다. 우리는 둘을 함께 게스트 경로로 둔다 (Bun 실행 파일만 긴 경로, `pocketop-168-getcwd.patch`).
- 대처: `getcwd`·`getwd`·`get_current_dir_name` 이 게스트 경로로 답한다 (`tools/hook-build/pocketop/getcwd.c`). 바인드한 폴더와 폰의 폴더(`/proc`)는 전과 같다.
- **Bun 실행 파일(Claude Code)의 `getcwd` 에는 긴 경로를 그대로 준다.** Claude Code 는 현재 폴더의 이름으로 지난 대화를 찾는다(`~/.claude/projects/<경로>`). 바꿔 보니 2.1.346 이 새 폴더를 만들어 지난 대화가 안 보인다. Claude 가 띄운 셸과 프로그램은 게스트 경로를 본다.
- **그 대신 Bun 실행 파일이 뜰 때 훅이 `PWD` 를 지금 폴더의 게스트 경로로 맞춘다.** 이미 지금 폴더를 가리키면(링크로 들어간 이름 포함) 그대로 둔다. 맞추지 않으면 폴더만 바꿔 띄운 Claude(파이썬의 `subprocess.run(["claude", …], cwd=…)`)가 제 작업 폴더를 긴 경로로만 알아, 셸의 `pwd` 가 준 경로의 파일을 "작업 폴더 밖" 이라며 읽기와 쓰기를 거절한다.
  - Claude 의 권한을 시험할 때는 `--allowedTools` 에 `Read`·`Write` 를 넣지 않는다. 넣으면 작업 폴더를 따지지 않아 이 문제가 보이지 않는다.
  - Bun 실행 파일인지는 PIE 가 아닌 실행 파일의 "Bun" 노트로 안다. Claude Code 가 PIE 로 바뀌면 예외가 걸리지 않아 새 대화 폴더가 생긴다 (지난 대화는 남아 있다).
- 긴 경로로 전에 만들어 둔 것은 계속 열린다 (git, venv, CMake 의 빌드 폴더로 확인). 다른 것 셋:
  - 전에 만든 git worktree 는 안에서 일하는 것은 그대로인데, 지우거나 옮기면(`git worktree remove`·`move`) "is not a working tree" 나 "does not point back" 으로 끝난다. **본 저장소에서 경로를 주고** `git worktree repair ../wt` 를 한 번 한다(여럿이면 이어 적는다). 경로 없이 `git worktree repair` 만 하거나 worktree 안에서 하면 풀리지 않는다. `git worktree list` 가 보여 주는 긴 경로를 줘도 안 된다: `/home/…` 로 적는다. 새로 만드는 worktree 는 문제가 없다.
  - poetry 는 현재 폴더의 경로로 가상 환경의 이름을 지어, 전의 환경을 찾지 못한다(지워지지는 않는다). `poetry install` 을 다시 한다.
  - git 설정의 `includeIf "gitdir:…"` 는 이제 `~/` 로 적은 것이 듣는다. 거꾸로 긴 경로로 적어 둔 것은 듣지 않는다.
- 훅을 지나지 않는 시스템 콜로 물으면 여전히 긴 경로다. 정적 Go 프로그램은 `gosys.c` 가 게스트 경로로 바꾼다.

## 입력

<a id="f-13"></a>
### F-13. 삼성 키보드가 Ctrl+Space 를 먼저 가로챈다
- 대처: 창에 `FLAG_ALT_FOCUSABLE_IM`.

<a id="f-14"></a>
### F-14. 컴포지터에 붙기 전에 보낸 것은 사라진다
- 대처: `GuiLink` 가 원하는 상태(소리 출력, Surface)를 쥐고 붙을 때마다 다시 보낸다. 키·마우스·글자는 지금도 버린다.

<a id="f-19"></a>
### F-19. 다른 앱에 다녀오면 ⌘ 조합이 시스템으로 간다 (⌘K 가 캘린더를 연다)
- 원인: 삼성은 앱이 `requestMetaKeyEvent` 로 청해야 ⌘ 조합을 준다. 떠 있는 화면에 인텐트가 오면 창 포커스가 바뀌지 않아 다시 청하지 않았다.
- 대처: `onResume` 에서도 청한다.

<a id="f-50"></a>
### F-50. ESC 를 누를 때마다 "앱 끝내기" 안내가 뜨고, 1초 누르면 앱이 꺼진다
- 원인: 안드로이드 16 QPR2 부터, 공식 키 잡기(`setKeyboardCaptureEnabled`)를 켠 창에서는 ESC 길게 누르기가 앱 끝내기다.
- 대처: 삼성의 키 잡기만 쓴다. 공식 키 잡기와 `CAPTURE_KEYBOARD` 권한을 다시 넣으면 되돌아온다.

<a id="f-169"></a>
### F-169. ⌘N 을 누르면 데스크탑에서 새 창이 열리지 않고 안드로이드의 알림 창이 열린다
- 증상: 게스트에는 ⌘ 만 가서 시작 메뉴가 열린다. ⌘J 같은 다른 조합은 온다 (노트20, 안드로이드 13).
- 원인: 안드로이드가 창에 주기 앞에서 스스로 쓴다 (`PhoneWindowManager.interceptKeyBeforeDispatching` 의 `KEYCODE_N`. AOSP 13·14·16 이 같다). 삼성의 `requestMetaKeyEvent` 는 노트20 에서 이 조합을 막지 못했다.
- 막지 않은 까닭: 앱이 받기 전의 일이라 창의 키 처리로는 손댈 수 없다. 남는 길은 공식 키 잡기([F-50](#f-50) 때문에 쓰지 않고, 안드로이드 13 에는 없다)와 접근성 서비스(친 키를 모두 보는 권한이라 이 조합 하나로 청할 것이 아니다)뿐이다.
- 쓰는 법: 설정 › 키보드와 마우스의 '다른 앱을 열어도 모니터로' 를 켜면 안드로이드보다 먼저 읽는다 ([ADR-0037](adr/0037-input-read-in-shell.md). 무선 디버깅이 있어야 하고, 이 조합으로는 아직 재 보지 않았다). 터미널의 새 창은 Ctrl+Shift+N 으로도 열린다.

<a id="f-40"></a>
### F-40. 문라이트에서 키가 PC 에 안 간다
- 원인: 키보드 잡기가 꺼져 있었다. 또는 (추정) 키보드가 떨어질 때 뗌을 놓친 Ctrl 이 PC 에 눌린 채 남았다.
- 대처: 잡기가 꺼지면 머리줄에 보인다. 이미 눌린 글자 키가 다시 눌리면 떼고 다시 누른다. 입력 장치가 떨어지면 그 장치의 키만 뗀다.

<a id="f-54"></a>
### F-54. 데스크탑에서 치지 않은 백스페이스·글자가 들어가고, 친 키가 가끔 빠진다
- 증상: 한글을 치다 보면 앞 글자가 지워지거나 같은 글자가 줄줄이 들어간다. 단축키 뒤에 그 글자가 혼자 되풀이된다. 드물게 스페이스나 백스페이스 한 번이 먹지 않는다. 터미널에서도 Chrome 에서도 난다.
- 원인: `DesktopApp.key` 가 키마다 한글 조합기에 먼저 묻고, 조합기가 먹었다고 하면 뗌도 게스트에 보내지 않았다. 조합기는 키를 그 순간의 상태로만 본다. 누름을 게스트로 흘린 키를 쥔 사이에 상태가 바뀌면 그 키의 뗌은 먹는다:
  - 백스페이스를 떼기 전에 다음 자모를 누른다 (조합이 시작돼, 백스페이스의 뗌이 조합 중 백스페이스의 것으로 먹힌다)
  - Ctrl·Alt·⌘ 조합에서 수식키를 먼저 뗀다 (글자의 뗌이 한글 자모의 것으로 먹힌다)
  - 스페이스를 떼기 전에 Ctrl 을 누른다 (뗌이 한/영 바꾸기의 것으로 먹힌다. 영문에서도 난다)
  - 누른 사이에 한/영이 바뀌거나 입력란이 생긴다

  뗌을 받지 못한 키는 게스트에 눌린 채 남는다. Wayland 에서 키 반복은 받는 앱이 하므로, 터미널과 Chrome 이 그 키를 혼자 되풀이한다 (더 들어감). 그 키를 다시 누르면 컴포지터가 이미 눌린 키라며 누름을 버린다 (빠짐).
- 수치 (Galaxy Note20 Ultra, Android 13. 가상 USB 키보드로 넣고 데스크탑의 터미널이 받은 것을 기대 글과 견줌, `tools/debug/key-count.sh`):

  | 판 | 넣은 것 | 넣은 누름 → 앱이 받은 누름 | 기대 글자 | 받은 글자 | 빠짐 | 더 들어감 |
  |---|---|---|---|---|---|---|
  | 고치기 전 | 위의 첫 두 순서를 한 번씩 (`stuck`) | 17 → 17 | 11 | 135 | 0 | 124 (백스페이스 70) |
  | 고치기 전 | 한글 500번 | 564 → 564 | 209 | 273 | 1 | 65 (백스페이스 35) |
  | 고친 뒤 | 같은 두 순서 | 17 → 17 | 11 | 11 | 0 | 0 |
  | 고친 뒤 | 같은 한글 500번 | 564 → 564 | 209 | 209 | 0 | 0 |
  | 고친 뒤 | 영문 1만 번 | 11096 → 11096 | 10001 | 10001 | 0 | 0 |
  | F-55 까지 고친 뒤 | 영문 1만 번 | 11096 → 11096 | 10001 | 10001 | 0 | 0 |
  | F-55 까지 고친 뒤 | 한글 1만 번 | 11393 → 11393 | 4046 | 4046 | 0 | 0 |
  | F-55 까지 고친 뒤 | 섞어 1만 번 | 11473 → 11473 | 5724 | 5724 | 0 | 0 |

  안드로이드가 준 누름은 앱까지 모두 온다. 틀어지는 곳은 앱의 조합기와 그 뒤다. 순서만 흉내 낸 JVM 시험(`DesktopKeyCountTest`, 1만 번)에서는 고치기 전에 뗌이 안 간 횟수가 영문 13, 한글 172, 섞어 97 이었다.
- 대처: 누름을 게스트로 보낸 키는 뗄 때까지 게스트 것이다. 그 반복과 뗌은 조합기가 먹지 못한다 (조합기에는 뗌만 알린다). 뗌을 받지 못한 키가 다시 눌리면 게스트에서 먼저 뗀다 (로그 `데스크탑: 뗌을 받지 못한 키를 다시 눌러 게스트에서 먼저 뗌`). 잡기를 놓거나 포커스를 잃으면 데스크탑에 눌린 키를 모두 뗀다.
- 다시 잴 때: `tools/debug/key-count.sh` ([DEBUGGING](DEBUGGING.md)). 로그의 `키 갈래` 줄은 앱이 받은 누름의 수다. 고치기 전의 이 문제는 로그에 흔적을 남기지 않는다.
- 재지 못한 것: Chrome (시험한 폰의 우분투에 없다). 위 수치는 모두 터미널에서 잰 것이다.
- 남은 것: 조합 중에 백스페이스를 길게 누르면 조합 글자만 지우고 멈춘다 (조합기가 반복을 먹는다).

<a id="f-55"></a>
### F-55. 한글을 치다 누른 스페이스·숫자가 방금 친 글자 앞에 들어간다
- 증상: "대" 다음에 스페이스를 쳤는데 스페이스가 "대" 앞에 들어간다. 숫자도 같다. 드물게 한글 바로 뒤의 Ctrl 조합이 먹지 않는다.
- 원인: 조합하던 글자와 그 뒤의 키는 KWin 에 다른 길로 닿는다. 글자는 `pocketop-ime` 가 입력기 자리에서 넣고, 키는 컴포지터가 키보드로 넣는다. 앱은 글자를 보내고 `pocketop-ime` 의 답을 기다린 뒤에 키를 보내는데, `pocketop-ime` 는 글자를 KWin 의 소켓에 쓰자마자 답했다. KWin 이 두 소켓 가운데 키를 먼저 읽으면 키가 앞선다. (추정) 터미널은 조합 중에 온 Ctrl 조합을 버린다.
  답을 150ms 안에 받지 못하고 지나치면 그 답이 다음 글자의 답으로 읽혀, 그 뒤로는 기다리지 않고 지나갔다.
- 수치 (Galaxy Note20 Ultra, Android 13, 데스크탑의 터미널, `tools/debug/key-count.sh`. 앞뒤 모두 F-54 를 고친 판이고 넣은 순서도 같다):

  | 판 | 넣은 것 | 기대 글자 | 빠짐 | 더 들어감 | 자리 바뀜 |
  |---|---|---|---|---|---|
  | 고치기 전 | 한글 1만 번 | 4046 | 1 | 0 | 12 (스페이스 11, 숫자 1) |
  | 고치기 전 | 섞어 1만 번 | 5724 | 4 | 0 | 4 (스페이스 2, 숫자 2) |
  | 고친 뒤 | 한글 1만 번 | 4046 | 0 | 0 | 0 |
  | 고친 뒤 | 섞어 1만 번 | 5724 | 0 | 0 | 0 |

  자리 바뀜은 모두 키가 방금 조합하던 글자 앞에 들어간 것이고, 빠짐은 모두 한글 바로 뒤의 Ctrl 조합이다.
- 대처: `pocketop-ime` 가 `commit_string` 뒤에 `wl_display.sync` 를 보내고, 그 콜백이 온 뒤에(KWin 이 그 글자를 처리했다) 답한다. `GuiService` 는 밀린 답부터 세어 읽는다. 시험은 `tools/ci/pocketop-ime-test.py` (가짜 KWin).

<a id="f-29"></a>
### F-29. 커서가 손보다 늦고, 앞당겨 그리면 클릭이 빗나간다 (F-31 을 합침)
<a id="f-31"></a>
- 원인: 안드로이드는 마우스 이동을 모아 다음 박자에 준다. 커서를 모니터 창에 그리면 한두 박자가 더 붙는다.
- 대처: `requestUnbufferedDispatch` 로 오는 대로 받고, 커서는 레이어로 옮긴다.
- **해 보고 버린 것**: 표시될 때의 자리를 내다보고 앞당겨 그리기. 지연은 줄지만 멈출 때 넘쳤다 돌아오고, 그 사이의 클릭이 보이는 곳이 아닌 데로 간다. 보이는 커서는 늘 실제 자리에 그린다.

<a id="f-35"></a>
### F-35. 문라이트에서 커서가 둘로 보인다
- 원인: Apollo 의 PC 커서는 뒤집기만 있고 지금 켜졌는지 알려 주지 않는다. 앱의 기억이 한 번 어긋나면 그 뒤가 모두 반대다.
- 대처: PC 커서를 조금 움직여 보고 영상 속 커서가 따라왔는지로 안다 (`PcCursorLook`).
- 뒤집기만으로는 PC 가 새 프레임을 찍지 않는다. 먼저 한 번 움직여야 지금 모습이 온다.

<a id="f-151"></a>
### F-151. 셸에서 읽은 키를 돌려주면 재생/멈춤만 안 듣는다
- 증상: 입력을 셸에서 읽는 길(ADR-0037)을 켜면 키보드의 재생/멈춤이 듣지 않는다. 볼륨과 다음 곡은 된다. 시스템 로그에는 뗌만 전달된다.
- 원인: `dispatchMediaKeyEvent` 에 준 뗌의 `downTime` 이 누른 때가 아니라 뗀 때였다. 안드로이드는 재생/멈춤과 이어폰 단추의 누름을 쥐고(길게 누르면 음성 비서) `downTime` 이 같은 뗌이 올 때 둘을 앱에 준다 (AOSP `MediaSessionService` 의 `needTracking`). 다르면 뗌만 간다. 다른 미디어 키는 쥐지 않고 바로 넘긴다.
- 대처: 반복과 뗌에 처음 누른 때를 싣는다 (`DownTimes`). 상주가 넣는 키(전원·홈·밝기)도 같은 것을 쓴다.

<a id="f-158"></a>
### F-158. 비밀값 창에 친 글이 안 들어가고 Enter 가 창을 닫는다
- 증상 (Galaxy Note20 Ultra, Android 13, 가로): 확장이 비밀값을 물을 때 화면 키보드가 뜨면 입력칸과 '입력' 이 안 보인다. `adb input` 으로 친 글은 사라지고(진짜 물리 키보드로는 보지 않았다) Enter 는 창을 '나중에' 로 닫는다.
- 원인: 하나가 다른 하나를 부른다. 키보드가 뜨면 창이 438px(156dp)로 줄고, 세로 `LinearLayout` 은 위의 글부터 자리를 줘 입력칸의 줄이 높이 0 이 된다. 안드로이드는 크기가 0 이 된 뷰에서 포커스를 뺏고(targetSdk 28 부터), 다음 차례인 창의 바깥이 포커스를 받는다. `setOnClickListener` 를 단 뷰는 저절로 포커스도 받기 때문이다. 바깥이 포커스를 가지면 Enter 는 바깥을 누른 것이다.
- 대처: 글이 줄고 줄은 줄지 않게 자리를 나눈다 (`screen/notice/SecretCard`). 바깥과 카드는 `setFocusable(false)`, 포커스가 어디 있든 글은 입력칸으로 보낸다 (`ModalRule.secretKey`).
- 화면 키보드와 함께 뜨는 창을 새로 만들 때도 같다: 입력칸이 눌려 0 이 될 수 있는지, 바깥이 포커스를 받는지 본다.

<a id="f-159"></a>
### F-159. 파일을 연 LibreOffice 에 한글만 안 들어가고 영문·숫자·빈칸은 들어간다
- 증상 (Galaxy Note20 Ultra, 우분투 26.04, Qt 6.10.2): xlsx 를 열고 바로 한글을 치면 열 번에 한 번쯤 한글만 사라진다. CPU 가 바쁠수록 잦다. 다른 창에 갔다 오거나, 작업 표시줄에서 내렸다 올리거나, 앱 메뉴를 여닫으면 풀린다. 같은 창의 다른 자리를 눌러서는 풀리지 않는다.
- 원인: Qt 의 결함이다 (2026-12 의 dev 도 견주기는 그대로). 입력기와 KWin 은 글을 제대로 보낸다. LibreOffice 는 파일을 열 때 아이콘을 맞추려고 보이는 창을 숨겼다 바로 띄운다. 포커스가 '없음' 이나 **먼저 열어 둔 창**으로 갔다가 같은 창으로 잇달아 돌아온다. Qt 는 바뀐 것을 줄에 넣어 나중에 푸는데, 넣을지는 줄이 풀리기 전의 지금 포커스와 견줘 정한다 (`QWaylandDisplay::handleWaylandSync`). 앞의 것이 줄에 있는 채로 같은 창이 돌아오면 바뀐 것이 없다고 보고 버린다. 그다음 앞의 것만 풀려 포커스 창이 비거나 다른 창이 된다.
- 6.10.1 까지는 Wayland 의 사건을 받을 때마다 줄도 비워 가려져 있었다. 6.10.2 가 그 한 줄을 뺐다 (qtbase `44b6b62d83`). 창을 숨겼다 바로 띄우는 다른 Qt 프로그램도 걸릴 수 있다.
- 대처: 훅이 Qt 의 함수 둘을 받아, 그 견주기에만 어느 창과도 같지 않은 값을 답한다 (`tools/hook-build/pocketop/qt-focus.c`). 그러면 늘 줄에 넣고, 정말 바뀐 것이 없으면 Qt 가 줄을 풀 때 거른다. '없음' 이 줄에 있을 때만 막으면 문서가 하나 열린 채 둘째 파일을 열 때 그대로 빠진다. LibreOffice 의 설정(`--nologo`, `ForceFocusAndToFront`)으로는 막지 못한다.
- 확인하는 법: `QT_LOGGING_RULES=qt.qpa.input.methods=true WAYLAND_DEBUG=1` 로 띄운다. 마지막 `wl_keyboard.enter` 뒤에 `text_input` 의 `enable` 이 안 나가면 이것이다. 코어 하나로 묶은 컨테이너에서는 거의 늘 난다 (`CPUSET=0 tools/rootfs/libreoffice-ext-test.sh`).

<a id="f-171"></a>
### F-171. 앱 메뉴를 열고 바로 한글을 치면 첫 글자만 영문으로 들어간다 ("rㅏ나다")
- 증상 (Galaxy Note20 Ultra, Plasma 6.6.7): 메뉴를 열고 "가나다" 를 치면 늘 이렇게 된다.
- 원인: KDE 앱 메뉴(Kickoff)의 동작이다. 열렸을 때 포커스는 검색칸이 아니라 앱 눈금에 있고, 눈금이 받은 키를 검색칸에 넘겨 글자가 들어간 뒤에야 검색칸이 포커스를 받는다. 입력란이 없으니 앱은 첫 키를 영문 그대로 보낸다 (ADR-0008). 다른 입력기도 걸리고 KDE 에 열려 있다 ([477701](https://bugs.kde.org/show_bug.cgi?id=477701)). F-159 와는 다른 일이다.
- 대처: KWin 스크립트 `pocketop-menu` 가 메뉴가 열린 것을 세션 버스로 `pocketop-ime` 에 알리고, `pocketop-ime` 는 `pocketop-ime.menu` 를 둔다. 앱은 그 메뉴에 첫 글자를 보내기 전에 검색칸의 단축키 Ctrl+F 를 보내고, `pocketop-ime` 는 검색칸이 포커스를 받을 때까지 글자를 쥔다 (`DesktopText`).
- Ctrl+F 는 검색칸의 글을 모두 고르므로, 무엇이든 친 메뉴나 마우스로 누른 메뉴에서는 쓰지 않는다. 그때는 전과 같이 첫 글자가 영문이다.
- 검색칸이 없는 위 막대의 창에서는 첫 글자부터 0.5초 안에 친 글자가 버려지고, 그다음부터는 키 그대로 간다.
- **바탕화면에서 바로 치면 뜨는 KRunner 는 그대로 첫 글자가 영문이다.** 첫 글자가 들어가기 전에는 KRunner 가 뜰지 알 길이 없다. KRunner 를 먼저 띄우고 치면 된다.
- 쓰지 않은 길: 영문으로 들어간 글자를 나중에 지우고 한글로 바꾸기. 입력란의 글이 친 글자와 같다는 것만으로는 그 키가 넣은 글인지 알 수 없다. Kate 에서 글이 `s` 뿐인 줄에 커서를 두고 파일 메뉴의 `s` 를 누르면 그 줄이 `ㄴ` 으로 저장됐다.
- 시험: `tools/rootfs/desktop-ext-test.sh menu-hangul` (진짜 메뉴와 Kate), `DesktopTextTest`, `tools/ci/pocketop-ime-test.py`.

<a id="f-162"></a>
### F-162. 폰 터미널에서 마우스를 움직이면 셸에 화살표 키가 들어간다
- 증상 (Galaxy Note20 Ultra, Android 13): 폰 터미널에서 외부 마우스를 움직이면 `^[[C`·`^[[B` 가 쏟아진다. `dumpsys input` 의 Pointer Capture 는 켜져 있다.
- 원인: 포인터 캡처는 뷰가 아니라 창의 것이라 `setContentView` 로 화면을 바꿔도 남는다. 새 화면에 받는 뷰가 없으면 안드로이드는 잡힌 마우스를 트랙볼로 보고 이동을 화살표 키로, 버튼을 가운데 키(`DPAD_CENTER`)로 바꾼다 (AOSP `ViewRootImpl` 의 `SyntheticInputStage`). 안드로이드 15 부터는 바꾸지 않는다: 글자는 안 들어가지만 마우스가 아무 데도 듣지 않는다.
- 대처: 폰 터미널을 열 때 캡처를 풀고 닫을 때 다시 잡는다 (`InputCapture.phoneTerminal`). 떨어진 뷰의 `releasePointerCapture` 는 아무 일도 하지 않으므로 창의 decor view 로 푼다. 받은 뷰가 없는 사건은 `PocketopActivity.onTrackballEvent` 가 버린다.
- `PocketopActivity` 의 화면을 통째로 바꾸는 것을 새로 만들면 같이 본다. Activity 나 포커스를 받는 창이 따로 뜨면 안드로이드가 캡처를 푼다.

## 소리·카메라·클립보드

<a id="f-43"></a>
### F-43. 복사할 때마다 삼성의 "복사했어요" 팝업이 뜬다
- 원인: 출처가 셸이나 시스템 UI 이고 억제 표시가 붙은 클립만 팝업 없이 지나간다. 앱 이름으로 넣으면 어떤 표시를 붙여도 뜬다.
- 대처: 셸 uid 로 도는 상주가 대신 넣는다 (`ClipDoor`, `ShellClipboard`). 상주가 없으면 팝업이 뜬다.

<a id="f-45"></a>
### F-45. 게스트 Chrome 이 카메라를 못 찾고, 마이크 소스가 없다
- 카메라: Chrome 은 V4L2 요청 번호를 `int` 로 넘겨 위 비트가 부호 확장된다. 훅의 `ioctl` 이 아래 32비트만 보게 했다.
- 마이크: pulseaudio 의 pipe-source 는 fifo 가 이미 있으면 실패한다. pulse 가 없을 때 남은 fifo 를 지운다.

<a id="f-46"></a>
### F-46. 마이크를 바꾼 직후 장치 이름이 예전 것으로 보인다
- 원인: `startRecording` 바로 뒤의 `getRoutedDevice()` 는 지난 경로를 준다. 소리는 맞는 장치에서 온다.
- 대처: `OnRoutingChangedListener` 로 다시 읽는다.

<a id="f-170"></a>
### F-170. 폰에서 이어 복사한 뒤로 폰과 데스크탑 사이 복사가 끊긴다
- 증상: 폰 글이 두 번 이어 데스크탑으로 들어간 뒤 데스크탑에서 복사하면 그때부터 양쪽 다 옮겨지지 않는다. 데스크탑을 다시 켜야 돌아온다. 로그는 `[pocketop-clip] 다리 끝: wayland-1: 프로토콜 오류 0 invalid object 9` 나 `다리 끝: [Errno 32] Broken pipe`.
- 원인: 같은 프로그램이 선택을 이어 바꾸면 KWin 6.6 은 물러난 source 에 `cancelled` 를 두 번 보낸다. 클립보드 다리가 받을 때마다 `destroy` 를 보내 두 번째가 없는 객체를 가리켰고, KWin 이 연결을 끊었다. 다리는 세션의 자동 시작이 한 번만 띄워, 죽으면 되살릴 것이 없었다.
- 대처: 이미 치운 source 와 offer 에는 `destroy` 를 다시 보내지 않는다. 다리는 지킴이(`pocketop-plasmashell-keeper.sh`)가 띄우고 5초 안에 되살린다. 잇달아 죽으면 5분까지 쉬는 사이를 늘리고, KWin 이 없으면 되살리지 않는다.
- 되살아날 때: 두 쪽이 마지막으로 들고 있던 글의 해시를 지킴이가 쥔 이름 없는 파일에 적어 두고 견준다 (`Memory`). 한쪽에서만 새로 복사했으면 그 글만 옮기고, 둘 다이거나 모르면 그대로 둔다.
- 시험: `tools/dev/clip-bridge-test.py`, 진짜 KWin 으로는 `--kwin` (docker).

<a id="f-172"></a>
### F-172. 데스크탑을 켜면 폰에서 방금 복사한 글이 옛 데스크탑 글로 바뀐다
- 증상: 데스크탑을 끈 사이 폰에서 복사하고 데스크탑을 켠 뒤 폰에 붙이면, 전에 데스크탑에서 복사해 둔 글이 나온다. 검색창의 클립보드 기록에도 그 글이 방금 복사한 것으로 들어간다. 로그는 `wayland-0 → wayland-1` 바로 뒤에 `wayland-1 → wayland-0`.
- 원인: Klipper 는 뜰 때 기록의 맨 위 글을 다시 선택으로 내놓는다. 클립보드에 이미 글이 있어도 그렇고, 빈 자리를 메울 때와 달리 표시(`application/x-kde-onlyReplaceEmpty`)도 없다. 클립보드 다리가 2초쯤 먼저 붙어 폰 글을 넣어 두었으므로, 그것을 새로 복사한 글로 보고 폰으로 옮겼다.
- 대처: 다리가 처음 뜰 때 Klipper 기록(`~/.local/share/klipper/history3.sqlite`)에서 맨 위 글의 해시를 읽어 둔다. 2분 안에 데스크탑에서 그 글이 나오면 되살린 것으로 치고 폰이 들고 있는 글을 도로 넣는다. 처음 나온 뒤 2초가 지나면 그만 본다. 폰이 비어 있었으면 전처럼 폰으로 보낸다.
- 되살리기보다 먼저 데스크탑의 클립보드가 한 번 비면(복사한 프로그램이 바로 끝남) Klipper 는 빈 자리를 메우는 것과 되살리기를 겹쳐 같은 글을 몇 ms 사이에 여러 번 내놓는다. 그래서 데스크탑이 비어도 폰의 글을 잊지 않고, 한 번이 아니라 2초 동안 본다.
- KDE 설정으로는 풀지 않았다: `KeepClipboardContents=false` 면 되살리지 않지만 남은 기록까지 지운다. `PreventEmptyClipboard=false` 는 듣지 않는다.
- 시험: `tools/dev/clip-bridge-test.py`, 진짜 Klipper 로는 `--kwin`.

<a id="f-181"></a>
### F-181. 전체 화면 프로그램이 얼마 뒤 멈춘다: KWin 이 직접 넘긴 화면 버퍼를 돌려주지 않는다
- 증상: 전체 화면 프로그램의 그림이 멈춘다. 프로그램은 다음 장면을 그릴 빈 버퍼를 기다리고, 데스크탑의 다른 것은 돈다. 직접 넘기기를 끄면 멈추지 않는다.
- 원인: 중첩 KWin 6.6 은 전체 화면 프로그램의 버퍼를 합성하지 않고 그대로 컴포지터에 넘긴다. 그때 버퍼를 먼저 잠그고 화면 층에 붙이는데, 그 층이 commit 되지 않은 채 다음 버퍼가 붙으면 앞 버퍼는 컴포지터가 본 적이 없어 release 가 오지 않는다. KWin 은 그 버퍼를 영영 쥔다. 한 번에 하나씩 새어, 프로그램의 버퍼(보통 셋)가 다 없어지면 멈춘다.
  - 새는 때 (가상 머신, `WAYLAND_DEBUG`): 커서가 나타나는 장면은 합성으로 그려지며 프로그램 버퍼의 바뀐 곳이 그때 쓰인다. 프로그램이 새 장면을 내기 전에 KWin 이 한 장면을 더 그리면 같은 버퍼를 직접 넘기려고 붙이지만, 바뀐 곳이 없어 그 층은 commit 하지 않는다 (`attach(69)` → 바깥 표면만 `commit` → `attach(73)` → `commit`).
  - 그래서 화면보다 느리게 그리면서 커서를 숨겼다 보이는 프로그램에서 난다. 빠르게 그리는 프로그램은 커서를 바꿔도 새지 않을 때가 많다.
  - 상류의 글이 적은 길은 다르다: 직접 넘기려다 합성으로 되돌리는 장면에서도 같은 일이 난다 (오른쪽 Ctrl 로 포인터를 가둔 중첩 KWin). 이 길은 소스로만 보았다.
  - 폰에서 멈춘 프로그램이 이 순서로 샜는지는 재지 않았다.
- 고침: 상류 커밋 [5b20548dcb8e](https://invent.kde.org/plasma/kwin/-/commit/5b20548dcb8e26ecfd091104a0f531830e6399af) 는 버퍼를 commit 하는 때에만 잠근다. KWin 6.7.0 부터 들어 있고 우분투 26.04 의 6.6.7 에는 없다. 그것 하나를 얹은 `libkwin6` 를 우리가 지어 넣는다 ([ADR-0084](adr/0084-fixed-kwin-package.md)).
- 시험: `tools/kwin-build/leak-test.sh` (폰 없이. 고치기 전에는 멈추고 고친 뒤에는 끝까지 도는지).

<a id="f-179"></a>
### F-179. 폰의 다른 앱에서 복사한 글이 우분투에 붙지 않는다
- 증상: '다른 앱을 열어도 모니터로' 를 켜고 폰에서 다른 앱의 글을 복사한 뒤 모니터에서 바로 붙이면 옛 글이 나온다. Pocketop 을 한 번 앞에 냈다 붙이면 된다. 컴포지터 기록에 `Android clipboard → guest` 줄이 없다.
- 원인: 안드로이드는 앞에 있는 앱에게만 클립보드를 읽히고 바뀜을 알린다. 키보드와 마우스는 셸이 읽어 모니터로 가므로, Pocketop 이 앞에 오지 않은 채 붙일 수 있다.
- 대처: 그동안은 셸 uid 의 상주가 듣고 앱에 알린다 ([ADR-0079](adr/0079-clipboard-watch-while-behind.md)). 안 되는 까닭은 `pocketop capture status` 와 설정의 그 줄에 나온다.
- 같이 고친 것: 데스크탑에서 A 를 복사한 뒤 폰에서 B, 다시 A 를 복사하면 데스크탑에 B 가 남았다. 컴포지터(`wl_clipboard.c`)가 데스크탑이 준 글 A 를 계속 기억해 메아리로 보고 버렸다. 폰의 새 글이 들어오면 잊는다.
- 시험: `ClipAwayTest`, `ClipDoorTest`, `tools/ci/compositor-test.sh`.

## Wine

<a id="f-176"></a>
### F-176. mimalloc 을 싣고 오는 x64 Windows 프로그램이 Wine 에서 `mimalloc.dll` 접근 위반으로 죽는다
- 증상: mimalloc(과 mimalloc-redirect)을 함께 싣고 오는 x64 프로그램이 뜨는 도중 `mimalloc.dll` 안에서 c0000005 로 끝난다. 죽는 스레드와 때가 그때그때 다르다 (12-20 S24U, 9번 가운데 6번).
- 원인: mimalloc-redirect 가 Wine 의 ucrtbase 에서 `_msize_base`·`_expand_base`·`_recalloc_base` 를 찾지 못해(`MIMALLOC_VERBOSE=1` 의 경고) 반만 걸린다. 그래서 mimalloc 이 할당하지 않은 메모리를 mimalloc 의 free 로 푼다. 어느 호출이 섞는지는 확인하지 못했다. Wine 버그 56227 과 비슷하다.
- 대처: Wine 감싸개가 `MIMALLOC_DISABLE_REDIRECT=1` 을 기본으로 준다 (사람이 준 값은 그대로). redirect 는 빠르게 하는 장치일 뿐이라 꺼도 프로그램은 ucrtbase 의 할당기로 돈다. 끈 뒤 8번 모두 죽지 않았다.
- 남은 것: 근본 고침은 Wine 의 ucrtbase 에 위 세 함수를 더하는 것이다.

<a id="f-177"></a>
### F-177. Qt 6.9 이후로 만든 x64 Windows 프로그램이 Wine 에서 첫 화면 뒤 다시 그리지 않는다
- 증상: 창은 뜨지만 글을 쳐도, 체크 상자를 눌러도 화면이 그대로다. 사람에게는 "입력이 안 먹는다" 로 보인다 (12-20 S24U, 알아낸 것은 카카오톡의 Qt6 판). 입력은 들어간다: Qt 의 캐럿 자리는 친 만큼 옮겨 가고, `trace+dxgi` 의 `Present` 는 창이 뜰 때 한 번뿐이다.
- 원인 (확정): 둘이 겹쳤다.
  - Qt 6.9 부터 Windows 의 `QWindowsWindow::requestUpdate()` 는 D3D11/12 swapchain 이 있는 창의 다시 그리기를 vblank 스레드(`QDxgiVSyncService`)에 맡긴다. 그 스레드는 `IDXGIOutput::WaitForVBlank()` 가 실패하면 쉬기만 하고 그리기를 청하지 않는다. 물러설 타이머가 없다.
  - Wine 의 `dxgi_output_WaitForVBlank` 는 `E_NOTIMPL` 을 돌려주는 스텁이다 (Wine master, Hangover 11.16 모두). 그래서 첫 프레임 뒤로 그리기가 오지 않는다.
- 고침: 감싸개가 `WINEQT_D3D_NO_VBLANK_THREAD=1` 을 기본으로 준다 (사람이 준 값은 그대로). Qt 는 vblank 스레드를 끄고 6.8 까지의 타이머 길로 돈다. 가상 KWin 에서 확인: 그대로면 `Present` 1번·WaitForVBlank 1044번·화면 그대로, 고친 뒤 `Present` 36번·WaitForVBlank 0번·친 글이 보임. Qt 가 아닌 프로그램에는 아무 일도 없다.
- `WINE` 을 앞에 붙이는 까닭: Wine 은 유닉스 환경의 `QT_`·`VK_` 로 시작하는 변수 등을 Windows 쪽에 넘기지 않고(`dlls/ntdll/unix/env.c` 의 `is_ignored_env_var`), 이름 앞의 `WINE` 은 떼고 넘긴다. 그래서 앞선 조사에서 "해 보고 듣지 않은 것" 으로 적었던 `QT_D3D_NO_VBLANK_THREAD=1`·`QT_D3D_MAX_FRAME_LATENCY=0`·`QT_QUICK_BACKEND=software` 는 프로그램에 닿지 않은 시험이었다 (`WINEQT_QUICK_BACKEND=software` 로 주면 다시 그려진다). `HKCU\Environment` 레지스트리로 준 값은 걸러지지 않는다.
- 상류: Wine MR 10246 "dxgi: Implement IDXGIOutput::WaitForVBlank()" (아직 합쳐지지 않음, 설명이 바로 Qt 6.9 의 갱신). 뺄 때: 그 MR 이 깔리는 Hangover 에 들어와 `WINEDEBUG=+dxgi` 에 `WaitForVBlank … stub` 이 없을 때.

## 확장

> 0.6.0 에서 마켓·확장 엔진·공식 확장을 없앴다 ([ADR-0069](adr/0069-app-features-and-ubuntu-features.md)). 아래는 지난 일의 기록이고, 적힌 경로는 이제 저장소에 없다.

<a id="f-173"></a>
### F-173. 다시 띄운 KWin 스크립트가 떠 있다고 나오는데 아무 일도 하지 않는다
- 증상: 터미널 확장을 데스크탑을 켠 채 올리면 독으로 창을 내리고 올리지 못한다. `isScriptLoaded` 는 true 이고 단축키 이름(`PocketopDesktopTerm`)도 등록되어 있고 `invokeShortcut` 도 성공하는데 창이 움직이지 않는다. 껐다 켜면 된다 (노트20, 컨테이너의 Plasma 6.6 에서 재현).
- 원인: `Scripting.loadScript` 는 번호를 지금 떠 있는 스크립트의 수로 정한다. 가운데 것을 내리고 새로 띄우면 이미 쓰는 번호를 받아 D-Bus 의 자리(`/Scripting/Script<번호>`)에 오르지 못하고, 그 번호로 부른 `run` 은 남의 스크립트로 간다. 게스트에는 `pocketop-menu` 가 늘 떠 있어 우리 것이 마지막이 아니다. 시험 컨테이너에는 그것이 없어 보이지 않았다.
- 내리기만 해도 탈이 난다: 수가 하나 줄어, 다음에 잠깐 띄우는 스크립트(런처의 앱 앞뒤, 검색창의 창 찾기)가 겹친 번호를 받아 돌지 않는다. 다음 로그인까지 그렇다.
- 대처 (`extensions/desktop-terminal/reload.sh`): 띄운 뒤 번호로 부르지 않고 `Scripting.start` 를 부른다. 아직 돌지 않는 것을 모두 돌린다. 내리기만 할 때는 할 일 없는 스크립트를 하나 띄워 수를 맞춘다. 빈 파일은 KWin 이 읽고 치우므로 주석 한 줄을 넣고, 파일은 `/run/pocketop` 에 남겨 둔다.
- 같은 때 나온 다른 흠: 한 번도 쓰지 않은 데스크탑의 첫 시작에서는 plasmashell 이 클립보드 목록의 ⌘V 를 데스크탑이 뜬 뒤에 등록하기도 한다 (노트20 에서 다섯 번 가운데 세 번). 그 전에 끄려 하면 끌 것이 없다. 터미널 확장은 뒤에서 5분까지 기다렸다 끈다 (`desktop-terminal paste-wait`).

<a id="f-100"></a>
### F-100. 확장이 연 터미널에서 띄운 Claude Code 가 Pocketop MCP 에 붙지 못한다
- 증상: `pocketop-mcp` 가 "확장이 띄운 프로그램에서는 Pocketop MCP 를 쓸 수 없어요" 로 끝난다. 확장이 처음 띄운 tmux·herdr 서버 안의 셸도 같다: 서버가 확장의 환경을 물려받는다.
- 원인: 앱이 조상의 환경에서 확장의 id 를 보고 거절한다 ([ADR-0048](history/adr/0048-extension-asks-caller-from-process.md)). 일부러 그렇게 했다. `permissions.mcp` 를 허락받은 공식 확장 "터미널" 의 창만 된다 (#148).
- 대처: 폰 터미널이나 데스크탑 터미널을 새로 열어 띄운다. 공식 확장 "터미널" 인데도 안 되면 그 확장을 파일로 깔았거나(공식이 아니다), 안이나 바깥에 다른 확장이 있다. 누가 걸렸는지: `tr '\0' '\n' < /proc/<pid>/environ | grep POCKETOP_EXT_` 를 부모로 올라가며 본다.

<a id="f-140"></a>
### F-140. GitHub 에서 남의 저장소를 볼 때 태그의 번호가 커밋이 아니고, 한 시간에 60번뿐이다
- 증상: `git ls-remote` 나 `git/refs/tags` 가 준 번호로 저장소를 고정하면 커밋이 아닌 것을 가리킬 수 있다. 몇 번 시험하다 "요청이 너무 많다" 는 답을 받는다.
- 원인: 설명이 달린(annotated) 태그는 제 번호가 따로 있다. 토큰이 없는 요청은 주소마다 한 시간에 60번이다 (`x-ratelimit-limit: 60`. 2026-12-13, 공개 저장소로 확인).
- 대처: `GET /repos/<소유자>/<이름>/tags` 의 `commit.sha` 는 커밋으로 풀린 것이다. 판이 높은 것부터 100개씩 오지만 판이 아닌 태그가 섞이므로 장을 넘겨 가며 본다. 기본 브랜치의 끝은 이름을 몰라도 `/commits/HEAD` 가 준다.
  이름이 바뀐 저장소는 301 로 `/repositories/<번호>/…` 에 넘겨 주니 따라간다. 주소로 확장 하나를 더하고 까는 데 서너 번 묻는다 (`GitHubCatalog`).

<a id="f-152"></a>
### F-152. KDE 의 설정 파일을 되돌려도 떠 있는 데스크탑은 그대로다
Plasma 6.6 을 컨테이너(X11)에서 띄워 쟀다 (2026-12-13, `tools/rootfs/theme-plasma-test.sh`).
- 색: `plasma-apply-colorscheme` 은 `kdeglobals` 말고도 `gtkrc`·`gtkrc-2.0`·`Trolltech.conf` 를 쓴다. 되돌린 뒤 `KGlobalSettings.notifyChange int32:0 int32:0` 신호를 보내면 앱과 막대가 바로 다시 읽는다 (창 제목줄은 아니다: F-163). 이 도구들은 화면에 붙지 못하면 죽으므로(코드 134) `QT_QPA_PLATFORM=offscreen` 으로 부른다.
- 배경화면: 막대의 배치와 한 파일(`~/.config/plasma-org.kde.plasma.desktop-appletsrc`)에 있다. 파일을 되돌려도, 위의 신호를 보내도 바뀌지 않고 plasmashell 을 다시 띄워야 바뀐다. 통째로 되돌리면 그 사이 막대에 더한 위젯도 사라진다.
- 떠 있을 때 배경화면을 바꾸는 길은 D-Bus 의 `org.kde.PlasmaShell.evaluateScript` 다. 이때 두 가지를 조심한다.
  - 그림의 값을 빈 글로만 쓰면 보던 그림이 남는다. 종류(`wallpaperPlugin`)를 다른 것으로 바꿨다가 돌려놓으면 기본 그림이 보인다.
  - 이미 단색인 바탕에 색을 `r,g,b` 로 다시 쓰면 **까맣게** 그린다. 설정값은 맞게 적혀 있어 값만 보는 시험은 잡지 못한다. 한 스크립트 안에서 종류를 바꿨다 돌려놓아도 까맣다. `#rrggbb` 로 쓰거나, 종류를 바꾸는 스크립트를 따로 먼저 부른다.
- `plasma-apply-wallpaperimage` 는 데스크탑이 꺼져 있으면 실패한다. 한 번도 뜨지 않은 데스크탑에는 배치 파일이 없다.

<a id="f-163"></a>
### F-163. 테마를 해제해도 창 제목줄만 테마의 색으로 남는다
- 증상: KDE 가 밝은 색일 때 어두운 테마를 입혔다 해제하면 앱과 막대는 밝아지는데 제목줄은 어둡다 (Galaxy Note20 Ultra, 컨테이너의 KWin 6.6.7).
- 원인: 제목줄의 색은 KWin 이 `kdeglobals` 에서 읽어 쥐고 있고, KConfig 의 알림(`/kdeglobals` 의 `org.kde.kconfig.notify.ConfigChanged`)이 올 때만 다시 읽는다. 입힐 때는 `plasma-apply-colorscheme` 이 그 알림도 보내지만, 파일을 사본으로 되돌릴 때는 아무도 보내지 않는다. `KGlobalSettings.notifyChange` 는 KWin 이 듣지 않고, `KWin.reconfigure` 만으로는 이 값을 다시 읽지 않는다.
- 하나 더: 되돌린 `kdeglobals` 에 색이 전혀 없으면(색을 고른 적 없는 KDE) KWin 은 알림을 듣고 다시 읽지만 다시 그리지 않는다 (`DecorationPalette::update` 가 `changed` 를 내지 않고 끝난다).
- 대처: 테마의 `revert.sh` 가 그 알림을 보내고 이어서 `KWin.reconfigure` 를 부른다. 둘 다 있어야 하고 차례도 이대로다. `dbus-send` 는 적지 않으면 신호를 보내므로 `--type=method_call` 을 준다. 시험은 `tools/rootfs/theme-plasma-test.sh` 의 "제목줄" 줄.

<a id="f-167"></a>
### F-167. 데스크탑 없는 우분투에서 dbus 를 쓰는 패키지가 설치되지 않고, 그 뒤의 apt 도 모두 실패한다
- 증상: 우분투를 홈만 남기고 다시 설치한 뒤 "확장을 다시 설치할까요?" 를 허용하면 실패한다 (v0.4.0, 노트20). 터미널만 쓰는 우분투에 `ghostty` 를 까는 확장을 처음 깔아도 같다. 데스크탑이 있으면 나지 않는다.
- 원인은 둘이다.
  - 상류의 훅이 `systemd-sysusers` 의 실행을 이름으로 가로채 아무것도 하지 않고 0 으로 끝낸다 (`hook/exec.c`). dbus 는 설치하며 이것으로 만든 `messagebus` 를 바로 다음에 쓴다. 데스크탑 팩은 계정을 들고 와서 드러나지 않았다.
  - 엔진의 되돌리기가 딸려 온 패키지를 하나도 치우지 못한다. dbus 가 끌고 온 `systemd-sysv` 에 Protected 표시가 있어, apt 가 `--allow-remove-essential` 없이는 purge 전체를 거절한다. 반쯤 깔린 dbus 가 남아 다음 확장의 apt 까지 실패한다. 성공한 설치를 제거할 때도 패키지가 남았다.
- 대처: 훅이 게스트의 `/usr/local/lib/pocketop/sysusers` 를 대신 띄운다 (`tools/hook-build/pocketop/sysusers.c`). 진짜 `systemd-sysusers` 는 이 서버의 게스트에서는 되지만, SELinux 처럼 폰에서만 막히는 것을 지나므로 쓰지 않는다. 엔진은 그 옵션을 주고, 반쯤 깔린 것이 있으면 계정을 만들고 마저 설정한 뒤에 깐다: 옛 앱이 망가뜨려 둔 우분투도 풀린다.
- `systemd-tmpfiles`·`start-stop-daemon`·`mandb` 같은 것은 지금도 아무것도 하지 않고 0 으로 끝난다. 패키지 설치가 "없는 파일" 로 실패하면 여기부터 본다.
- 데스크탑보다 먼저 생긴 계정은 데스크탑 팩의 계정과 같은 번호를 받을 수 있다 (노트20 에서 `messagebus` 와 팩의 `crontab` 이 그룹 997). 팩을 합칠 때(`desktop_pack.py`) 새로 더하는 쪽이 빈 번호를 받는다. 이미 겹쳐 깔린 우분투는 고치지 않는다.
- 다시 깐 우분투에서 확장을 지워도 그 패키지가 하나도 지워지지 않는다 (노트20: LibreOffice 를 지웠는데 `libreoffice-*` 16개, 430 MB 가 남고 결과에 "남긴 패키지" 가 190개쯤 나왔다). 다시 깔기 자체가 아니라 **확장이 데스크탑보다 먼저 깔린 것**이 까닭이다.
  - 데스크탑 설치는 kwin 과 Mesa 를 hold 로 묶는다. apt 3 은 hold 된 패키지가 기대는 것을 지울 이름에 하나만 넣어도 `apt-get -s purge` 를 100 으로 끝낸다 ("Reached two conflicting assignments"). 엔진은 그때 이름을 모두 남겼다.
  - 먼저 깔린 `desktop-terminal` 이 패키지 약 170개를 들이고, 그중 165개(`dbus`, `libgl1`, `wl-clipboard`)는 데스크탑 팩에도 있는 이름이다. 그 확장을 지우거나 올리면 이것들이 주인 없는 것으로 장부(`packages.json`)에 남아, 그 뒤의 모든 제거에 지울 후보로 섞였다.
  - 대처 (엔진): 데스크탑의 것(아래)과 남이 기대는 것을 먼저 빼고 apt 에 묻는다. 기대는지는 dpkg 의 `Depends`·`Pre-Depends`·`Provides` 로 가린다. 알리는 것은 지우는 확장의 것뿐이다. 이미 그렇게 된 장부는 고칠 것이 없다: 다음 제거부터 제대로 지워진다.
  - hold 만 피하면 더 나쁘다: 팩은 이미 있던 패키지를 제 것으로 적지 않아, 기대는 패키지가 없는 `wl-clipboard` 는 `ssh` 확장을 지울 때 함께 지워진다. 데스크탑보다 먼저 있었고 팩에도 있는 이름은 지우지 않는다. 팩의 이름은 합칠 때 푼 팩에서 적는다 (`/var/lib/pocketop/desktop-pack-names`). 그것을 적지 않던 앱이 깐 데스크탑을 위해 rc7 의 목록을 `/usr/local/share/pocketop/desktop-pack.list` 로 싣는다: 팩을 바꿔도 고치지 않는다.
  - 남은 틈: 까는 중에 끊기고 앱이 되돌리기 전에 사람이 같은 이름을 `apt install` 하면, 되돌리기가 그것을 지운다. 앱이 뜨자마자 되돌리므로 틈이 짧고 전부터 같아 그대로 두었다.
- 설치 실패 쪽은 폰 없이 재현된다: 공식 base 를 풀고 훅과 게스트 파일을 얹어, 앱이 띄우는 방식(ld.so, `LD_PRELOAD`, `DDNATV_ROOT`, root 가 아닌 uid)으로 컨테이너에서 돌린다.

<a id="f-160"></a>
### F-160. 테마를 입은 채 데스크탑을 껐다 켜면 KDE 가 테마의 파일을 고친다
온 세션(`startplasma-wayland`, Plasma 6.6)을 컨테이너에서 껐다 켜며 쟀다 (2026-12-14, `tools/rootfs/theme-plasma-test.sh --session`). plasmashell 만 띄우는 시험에는 보이지 않는다.
- 증상: 사람이 고친 것이 없는데도 해제할 때 "입힌 뒤에 바뀌었다" 고 묻는다. 제 색 구성을 담은 테마는 해제한 뒤에도 `~/.config/kdedefaults/kdeglobals` 에 그 이름이 남는다.
- 옛 앱의 파일: KDE 는 켜질 때마다 `gtkrc`·`gtkrc-2.0` 을 새로 쓰고 첫 줄에 때를 적는다. 색은 들어 있지 않다. 그 줄은 데스크탑의 언어로 번역된다 (`# created by KDE Plasma, …`, `# KDE Plasma, …이(가) 생성함`). `Trolltech.conf` 에도 켜질 때마다 지금 색을 쓰고, `font` 와 `GUIEffects` 두 줄을 보탠다. 색이 같으면 달라지는 것이 없다.
- 색 구성의 지문: `kdeglobals` 의 `ColorSchemeHash` 가 색 구성 파일의 sha1 과 다르면 KDE 가 켜지며 색을 다시 입히고, 이름(`ColorScheme`)을 `kdeglobals` 에서 빼 `kdedefaults/kdeglobals` 로 옮긴다. `plasma-apply-colorscheme` 은 이 지문을 고치지 않아 앞 색 구성의 것이 남는다.
  이름이 그리로 옮겨진 밝은 KDE 에 `theme-dark` 1.0.1 을 입히면 색이 어두워지지 않았다. 세션 밖에서 부른 `plasma-apply-colorscheme` 은 그 층을 읽지 않아, 우리 기본값(`/etc/xdg`)의 BreezeDark 를 보고 이미 그 색이라며 끝난다. `XDG_CONFIG_DIRS` 앞에 `~/.config/kdedefaults` 를 두고 부른다.
- 창틀: KWin 은 `~/.config/kwinrc` 에 화면마다의 타일 나누기(`[Tiling]`)를 스스로 적는다. 통째로 사본을 떠 되돌리면 그 사이의 것을 잃는다.
  KDE 의 기본값 층 `~/.config/kdedefaults/kwinrc` 에 적으면 바로 먹고 (`KWin.reconfigure`), 사람이 시스템 설정에서 고른 것이 이긴다. 이 층은 한 번도 뜨지 않은 데스크탑이 처음 뜰 때 KDE 가 새로 쓴다. `kdedefaults/package` 에 지금의 모양 묶음 이름이 있으면 쓰지 않는다.
- 창틀이 사라진다: 테마를 입은 채 껐다 켜고 해제하면 모든 창의 제목줄과 단추가 없다. 다시 켜도, 다른 테마를 입혀도 그대로다 (노트20 에서 두 번 다, 컨테이너에서도).
  - 원인: KWin 은 켜질 때 창틀이 `library=org.kde.kwin.aurorae` 에 `theme=__aurorae__svg__…` 이면 새 부품으로 옮긴다 (KWin 6.6 `decorationbridge.cpp` 의 `migrateAuroraeTheme`). 읽는 것은 기본값 층까지인데 쓰는 곳은 사람의 `~/.config/kwinrc` 라, 거기에 `library=org.kde.kwin.aurorae.v2` 한 줄이 남는다.
    해제하면 층의 `theme` 만 사라져 이름 없는 그림 창틀이 된다.
  - 대처 (지금은 내린 `theme-pebble` 의 [`frame.sh`](https://github.com/gjaku1031/pocketop/blob/87d70fc6cf369bd5ca7c7afd7bc84937c690c26b/extensions/theme-pebble/theme/frame.sh). 같은 법이 규격 3.7 (0.5.6 에 뺐다) 에 있다): 처음부터 `.v2` 로 적는다. 입힐 때와 해제할 때 사람의 `kwinrc` 에서 이름 없는 그림 창틀(`org.kde.kwin.aurorae…` 인데 `theme` 이 없거나 이 테마의 것)과 `library[$d]` 를 지운다. 시스템 설정은 그림 창틀을 늘 이름과 함께 적으므로 사람이 고른 것이 아니다. 이미 줄이 남은 우분투도 다시 입히거나 해제하면 낫는다.
  - `kwriteconfig6 --delete` 로 지우지 않는다. 기본값 층에 값이 있으면 `library[$d]`("기본값도 쓰지 않는다")를 남겨 다음에 입힐 때 테마의 창틀을 막는다.
  - KDE 는 고른 값이 기본값 층과 같으면 적지 않는다. 층이 `.v2` 인 동안 다른 그림 창틀을 고르면 `theme` 만 적히므로, 해제할 때 `library` 를 채워 고른 창틀을 남긴다.
  - `--session` 시험이 놓친 까닭: 사람의 `kwinrc` 를 견주지 않았고, KWin 이 그리는 창틀도 묻지 않았다 (화면은 찍기만 했다). 게다가 처음에 입혔다 해제하며 남긴 줄이 그 뒤의 모든 "입히기 전" 에 들어, 견줘도 같아 보인다. 이제 둘 다 보고, 처음의 해제 뒤를 KDE 의 창틀과 바로 견준다. 색만 바꾸는 `theme-dark` 와 `paper` 는 창틀을 적지 않아 이 길이 없다.
- GTK 앱(Firefox 등): kded 가 `gtk-3.0`·`gtk-4.0` 의 `settings.ini` 로 옮기는데, KConfig 의 알림에 **항목 이름까지** 있어야 듣는다 (`General`/`ColorScheme`, `Icons`/`Theme`, `kwinrc` 의 `org.kde.kdecoration2`/`ButtonsOnLeft`).
- 같은 까닭의 다른 증상: 켜진 데스크탑에서 해제하면 GTK 의 `gtk-application-prefer-dark-theme` 가 테마의 것으로 남고, 껐다 켜야 돌아온다 (노트20 에서 네 번 다, 컨테이너에서도). `revert` 의 알림에 `General`/`ColorScheme` 이 없어서다.
- 대처 (엔진): `ext_engine.py` 의 `KDE_LINES`. KDE 가 스스로 고치는 줄만 다르면 바뀐 것으로 치지 않아 묻지도 알리지도 않고 되돌린다. 사람이 색 구성을 바꾸면 색의 값이 달라지므로 그대로 묻는다.
  `gtkrc`·`gtkrc-2.0` 은 글이 아니라 자리로 알아본다: 맨 앞의 주석 두 줄까지. Plasma 6.6.7 의 번역 53개가 모두 `#` 로 시작하는 두 줄이다. 영어 글만 알아볼 때는 한국어 데스크탑에서 껐다 켠 뒤마다 물었고 (노트20), 시험 세션은 영어로만 돌아 놓쳤다.
- 대처 (테마): `apply.sh` 는 지문을 함께 적고, `revert.sh` 는 `General`/`ColorScheme` 도 알린다 (`theme-dark` 와 예제 `paper` 1.0.2, [`theme-pebble`](https://github.com/gjaku1031/pocketop/tree/87d70fc6cf369bd5ca7c7afd7bc84937c690c26b/extensions/theme-pebble) 1.0.0). `theme-dark` 는 그 뒤 `starter-mac` 1.2.0 의 테마 `dark` 가 되었다 (`extensions/starter-mac/dark/`). `theme-pebble` 은 `gtkrc`·`gtkrc-2.0` 을 쓰기 전의 것으로 도로 놓아 `files` 에 적지도 않는다.
- 벗은 테마의 색이 `Trolltech.conf` 에 남아, 다음 테마를 벗길 때 묻는다: 조약돌을 입고 껐다 켜고 해제한 뒤 다시 켜지 않고 `theme-dark` 를 입고 껐다 켜면 "`Trolltech.conf` 가 바뀌었다" 고 한다 (노트20 과 컨테이너에서).
  - 원인: 그 파일을 `files` 에 적지 않은 테마를 입고 켜면 KDE 가 테마의 색을 쓰는데, 엔진은 모르는 파일이라 되돌리지 않고 KDE 도 다음에 켜질 때까지 고치지 않는다. 그때 KDE 의 색이 이미 BreezeDark 면 `theme-dark` 의 `plasma-apply-colorscheme BreezeDark` 는 "이미 그 색" 이라며 아무것도 쓰지 않아, 남은 색이 테마가 쓴 것으로 기록된다. 다음에 켜질 때 KDE 가 바로잡으면 사람이 바꾼 것처럼 보인다.
  - 대처: 색을 바꾸는 테마는 `Trolltech.conf` 를 `files` 에 적는다 (`theme-pebble` 도). 도구가 쓰는 색과 KDE 가 켜질 때 쓰는 색이 같아 껐다 켜도 묻지 않고, 해제하면 입히기 전의 색이 바로 돌아온다.

<a id="f-157"></a>
### F-157. 확장을 지우면 데스크탑 위 막대의 칩이 깨진 그림으로 남는다
- 증상: 앱의 옛 손질을 쓰는 데스크탑에서 맥 스타일 스타터를 지우면 위 막대의 칩 자리에 깨진 그림(초록 언덕)이 남는다. 데스크탑을 껐다 켜면 돌아온다.
- 원인: 같은 ID 의 위젯이 홈(확장 `topbar-chips`)과 `/usr/share`(앱) 두 곳에 있고 홈의 것이 먼저다. 스타터를 지우면 plasmashell 을 다시 띄우고, 바로 이어 `topbar-chips` 의 파일을 지운다. 뜨는 도중의 plasmashell 은 이미 홈의 것을 골라 두어서, 읽을 때 파일이 없으면 다른 자리를 찾지 않고 깨진 그림을 그린다. 컨테이너에서는 띄운 지 0.6~1.7초 사이에 지우면 그랬고, 2.1초 뒤면 이미 읽어서 괜찮았다.
- 대처: `topbar-chips` 의 `reload.sh` 가 지운 뒤에도 plasmashell 을 다시 띄운다 (막대에 그 위젯이 있을 때만). 시험은 `tools/rootfs/starter-test.sh`.
