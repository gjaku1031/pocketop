# 겪은 문제와 원인

증상이 다시 보이면 여기부터 찾는다. 항목은 증상 → 원인 → 대처 순이다.
번호는 코드 주석이 가리키는 이전 번호 그대로다. 빠진 번호(15·18·25·27·48·100·140·144·152·157·160·163)는 없어진 기능의 것이고(48 부터는 [물러난 기록](history/README.md#물러난-문서와-실측)에서 찾는다), 42 는 처음부터 없다.
수치는 따로 적지 않으면 Galaxy S24 Ultra(One UI 9, Android 17)와 QHD 모니터에서 잰 것이다. 다른 기기에서는 다를 수 있다.

## 화면과 주사율

<a id="f-01"></a>
### F-01. 외부 모니터가 60Hz 로 붙는다 (연결 순간 경주로 풀림)
- 증상: 모니터가 120·144Hz 를 받는데 폰에서는 늘 60Hz 다.
- 원인: 연결되는 순간 퀄컴 HWC 가 EDID 의 선호 모드(1440p60)를 고른다. 그 뒤의 모드 바꾸기는 퀄컴이 고친 SurfaceFlinger 가 외부 화면이면 모두 거절한다. 대역폭 문제가 아니고, DeX 도 모드를 바꾸지 못한다.
- 대처: 연결을 알아챈 뒤 몇 ms 안에 셸 uid 로 디스플레이 HAL 에 고주사율을 건다. SF 가 그 모드를 읽어 간다 ([ADR-0030](adr/0030-connect-race-resident-shell-process.md), [조사](research/external-display-120hz-2026-12.md)). 이겼는지는 SF 의 `activeMode` 로 본다 (F-39).
- 같이 알게 된 것: 모니터를 빼도 SF 는 강제로 건 기준 화면을 지우지 않는다. 앱이 `sfdo reset-forced-pacesetter` 로 푼다.
  - 다시 볼 것: 12-05 실기에서는 남았는데, 안드로이드 공개 소스의 `Scheduler::unregisterDisplay` 는 뽑힌 화면의 강제 지정을 푼다. 삼성 판의 차이인지, 잰 때의 차이인지 모른다. 앱이 뽑을 때마다 풀기 전·푼 뒤·3초 뒤의 값을 남긴다 (`UnplugRecord`): 모니터를 한 번 뽑고 `pocketop log read display` 의 끝을 본다.

<a id="f-200"></a>
### F-200. 모니터를 꽂아도 데스크탑이 뜨지 않는다: 안드로이드 17 은 포커스를 쥔 앱의 모니터 창만 받는다
- 증상: One UI 9 의 S26 에서 모니터를 꽂은 뒤 `Presentation 실패: InvalidDisplayException … the specified display can not be found` 가 되풀이되고, 폰을 한 번 누르면 바로 뜬다. DeX 의 홈에서 앱을 열어도 같은 글이 나온다.
- 원인: 디스플레이는 있다. 안드로이드가 거절할 때도 같은 글을 낸다. 안드로이드 17 의 규칙(`PresentationController.canPresent`, QPR2 소스)은 둘이다. 창을 띄우는 앱의 태스크가 그 모니터에 있으면 거절하고, 앱을 띄울 수 있는 모니터(DeX)이면 그 태스크가 모든 화면을 통틀어 포커스를 쥐고 있어야 한다. DeX 는 꽂히는 순간 포커스를 가져간다. 이미 떠 있는 창은 포커스를 잃어도 남는다.
- 대처: 띄우기 전에 폰 화면을 `setLaunchDisplayId(0)` 으로 다시 불러 포커스를 되찾는다. 거절되면 횟수로 멈추지 않고 폰 화면이 맨 앞이 될 때(`onTopResumedActivityChanged`) 띄운다. 모니터 쪽에서 열린 앱은 닫고 폰에 새로 연다: 있는 화면을 옮기면 `Activity.getDisplay()` 가 옛 화면을 답하는 채로 남았다(37.2 에뮬레이터. 창에 묻는 `View.getDisplay()` 는 맞다). 폰과 DeX 가 서로 빼앗지 않게 횟수를 센다 (`PhoneSide`). 포커스는 태스크의 것이라 권한 화면이나 가이드가 위에 떠 있어도 우리 것으로 세고, 그때는 위의 화면이 닫히지 않게 `AppTask.moveToFront()` 로 되찾는다 (`PhoneFront`). 폰에서 다른 앱을 쓰거나 화면을 나눠 쓰는 중이면 되찾지 않는다. 다른 앱을 쓰던 중이면 Pocketop 으로 돌아올 때 띄운다.
- 창이 뜬 뒤에도 키가 모니터로 넘어간다. 안드로이드 17 은 창이 떠 있는 모니터의 홈을 보이지 않는 것으로 치는데, 앱의 화면이 하나 닫히는 것처럼 대상 없이 화면을 다시 세울 때마다(`RootWindowContainer.resumeFocusedTasksTopActivities`) 보이는 것이 없는 모니터의 홈을 깨우고 그 모니터를 맨 위로 올린다. `topResumedActivity` 는 여전히 폰의 우리 화면이라 `onTopResumedActivityChanged` 가 오지 않고, `moveToFront()` 나 맨 위 화면을 다시 부르는 것도 같은 길을 지나 도로 빼앗긴다. 폰의 창이 포커스를 잃거나 모니터 창이 얻는 것으로 알아채고(뒤의 것은 몇 초 늦기도 하다), 같은 태스크에 들 화면(`FocusActivity`)을 `NEW_TASK | RESET_TASK_IF_NEEDED` 로 불러 태스크와 디스플레이만 올린다. 새 화면이 생기거나 닫히지 않는다 (37.2 에뮬레이터).
- avf 판만 이렇게 한다(`PhoneSide.lead`). 지금 판은 안드로이드 17 에서도 이 증상이 그대로다: 하던 대로 두기로 했다.

<a id="f-201"></a>
### F-201. 모니터 아래에 DeX 작업 표시줄이 남아 데스크탑이 작게 뜬다
- 증상: DeX 가 켜진 모니터(One UI 9 의 S26)에서 데스크탑이 1920x1080 대신 1920x1024 로 뜨고, 아래에 작업 표시줄이 보인다.
- 원인: 시스템 바는 그 화면에서 포커스를 쥔 창만 숨길 수 있는데, 모니터 창은 키가 폰 화면으로 가도록 `FLAG_NOT_FOCUSABLE` 이다. 바를 뺀 자리만 받는다.
- 대처: 안드로이드 17 은 보이는 Presentation 에 그 화면만의 포커스를 주고 키가 가는 화면은 옮기지 않는다(`DisplayContent.findFocusedWindowIfNeeded`). 그래서 그 판에서, 바가 있는 모니터일 때만 플래그를 빼고 바를 숨긴다 (`MonitorPresentation.watchBars`). 창을 누르면 키가 가는 화면이 모니터로 옮겨 갈 수 있어 폰 화면으로 되돌린다. 안드로이드 16 이하는 그대로다: 거기서 포커스를 받는 창은 폰의 키보드·마우스 잡기를 푼다.
- F-200 처럼 avf 판만 이렇게 한다. 미러링으로 둔 모니터에는 바가 없어 아무것도 바뀌지 않는다. 가이드의 "확장 대신 미러링" 은 그대로 맞다.

<a id="f-205"></a>
### F-205. DeX 를 처음 쓰는 폰은 안내 창이 우분투를 덮고, 닫은 뒤에도 위아래에 검은 띠가 남는다
- 증상: DeX 를 한 번도 쓰지 않은 폰(One UI 9 의 S26+)에서 "Get a productivity boost with DeX" 창이 데스크탑 위에 남고 작업 표시줄이 숨지 않는다. 데스크탑을 껐다 켜도 같다. Start 를 누르면 창은 1920x1080 이 되는데 데스크탑은 1920x1024 인 채다.
- 원인: 안내는 DeX 런처의 `SYSTEM_DIALOG` 창이라 우리 창보다 위에서 그 모니터의 포커스를 쥔다. 바는 포커스를 쥔 창의 말만 듣는다(F-201). Pocketop 이 마우스를 잡고 있으면(pointer capture) 안드로이드의 커서가 없어 단추를 누를 수 없다. 데스크탑의 크기는 이을 때 정해지고 도중에 바뀌지 않는다: 다시 이으면 GPU 를 쓰던 프로그램이 죽는다 (`ScreenOwner`).
- 대처: 숨긴 바가 1.5초 넘게 보이면 다른 창이 가린 것으로 보고, 그동안 마우스를 안드로이드에 돌려주고 한 줄 알린다. 바가 없어지면 다시 잡는다 (`InputCapture.monitorCovered`). 바를 숨길 모니터의 창은 바 자리를 비우지 않는다(`setDecorFitsSystemWindows(false)`): 데스크탑이 처음부터 모니터 크기로 이어지고, 안내가 떠 있는 동안만 작업 표시줄이 아래를 덮는다.
- 놓아 둔 마우스의 커서가 모니터에 오면 DeX 가 작업 표시줄을 잠깐 꺼내는데(transient), 마우스를 다시 잡으면 커서가 없어져 스스로 들어가지 않는다. 그때 바를 보이라고 했다가 곧바로 숨기라고 한다 (`MonitorPresentation.pointerCaptured`). 이렇게 나온 바는 앱을 닫아도 남고, 새로 뜬 창에는 안 보인다고 온다. 그래서 바가 있는지는 `getInsetsIgnoringVisibility` 로 묻고, 새 창이 포커스를 받은 뒤 한 번 더 거둔다.
- 창이 닫힌 뒤의 타이머: 안내가 막 떴을 때 모니터를 뽑으면 1.5초 타이머가 닫힌 창에서 돌아, 다음 창의 마우스까지 놓인 채로 남았다. 안드로이드는 창을 뗀 뒤에 `onStop` 을 부르고, 떼어진 뷰의 `removeCallbacks` 는 이미 걸린 타이머를 지우지 못한다. 타이머가 `MonitorPresentation.closed` 를 보고 그만둔다.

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
  - **밀림**: SF 가 표시를 한 번 놓친 뒤 모든 장이 두 박자 걸려 표시된다 (`SF_STUFFING`, 집음→표시 7.0~7.8 → 15~16ms). 화면 하나의 일이라 커서와 문라이트 영상도 같이 늦는다.
  - **줄**: 장 하나가 집는 때를 놓쳐 다음 장과 함께 선다. 레이어가 backpressure 라 한 박자에 하나씩만 집힌다 (보냄→집음이 한 박자를 넘음).
- **평소 쓰는 화면에서는 보지 못했다**: 글이 흐르는 터미널, 60fps 영상, 마우스만 움직이는 바탕화면에서 0%. 박자마다 새 장이 나오는 화면에서만 0~100% 로 들쭉날쭉하다. 창 끌기와 부드러운 스크롤은 재지 못했다. 그래서 고치지 않고 둔다.
- S24U 에서 해 보고 안 된 것:
  - 밀리면 한 박자 비우기: 12번 가운데 바로 풀린 것은 1번.
  - 더 길게 끊기: 풀리지만 이어지지 않는다 (0.2초는 46초 또는 1.1초, 2초는 3.9초 갔다).
  - 한 장을 버려 줄 비우기: 1~6초 안에 다시 선다. 멈춤과 안 나간 장이 분당 3~6 → 25.
  - 컴포지터의 1초 규칙(`HOLD_RETRY_NS`)을 50ms 로: 차이 없음.
  - 박자 오프셋 −4000~+2000us (`debug pace commit …`): 게스트가 장을 보내는 때가 옮겨지지 않는다.
- 함정: 켠 때와 끈 때를 한 번씩 재면 속는다. 밀림은 아무것도 안 바꿔도 몇십 초씩 있다 없다 한다. 보낸 뒤 처음 집힌 것과 짝지으면 지연을 한 박자 짧게 센다.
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
- **디코더의 입력 스레드에서 로그나 통계를 만들지 않는다.** 10초마다 한 장이 20~38ms 늦었다. 1초 통계도 그 스레드는 수만 넘기고, 글과 망 바이트는 통계 스레드가 만든다 (`StreamPerf`).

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
- 그 밖에 배운 것 (12-01 실측, QHD 60Hz, 5GHz 와이파이): 60Hz 에서 넣음 → 표시의 바닥은 29ms 다. 스트림이 모니터보다 조금 느려야 줄이 비어 13ms 가 준다. PC 의 처리는 연결마다 3.5~10.3ms 로 달라, 견줄 때는 여러 번 다시 붙어 잰다.
- 효과가 없던 것: H.264 로 바꾸기(HEVC 와 같다), NVENC 2패스 끄기(전송량이 38% 늘어 번 것을 도로 쓴다), 비트레이트 20Mbps 상한(1ms), PC 의 캡처를 늦추기.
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
- 얼마나: 120fps 로 화면 전체를 다시 그릴 때 컴포지터의 fd 가 초당 약 116개 는다. 7분이 못 되어 죽었다. 글 스크롤, 작은 창, 포인터 움직임에서는 새지 않는다.
- 대처: 커서 dmabuf 를 다음 버퍼가 붙을 때까지 쥔다 (`compositor.c` 의 `cursor_hold_buffer`). KWin 은 버퍼 둘을 번갈아 쓴다. 한도를 올리는 것은 죽는 때만 미룬다.
- 확인하는 법: KWin 의 `showfps` 효과를 켜고 컴포지터(`:wayland`)와 `kwin_wayland` 의 `/proc/<pid>/fd` 수를 센다.

<a id="f-61"></a>
### F-61. KWin 이 죽었는데 앱이 모른다
- 증상: 모니터가 안내 없이 검고, 폰의 우분투 데스크탑 타일을 눌러도 뜨지 않는다. 데스크탑을 끄고 켜야 뜬다.
- 원인 (폰에서 본 것): 죽은 KWin 이 끝나지 않는다. KCrash 가 충돌 보고 도구 `drkonqi` 를 띄우고 그것이 끝나기를 기다리는데, 창을 그릴 데스크탑이 없다. `ps` 에 `kwin_wayland` 아래 `drkonqi` 가 보인다.
- 원인 (끝나더라도): `startplasma-wayland` 가 띄운 `kwin_wayland_wrapper` 는 KWin 이 죽으면 열 번까지 혼자 다시 띄우고, 세션의 맨 위 프로세스는 그대로 산다. 앱은 맨 위만 지켜본다. 뜨는 도중에 거듭 죽으면 래퍼가 끝난 뒤에도 세션이 멈춘 채 남는다. `wayland-1` 소켓은 래퍼가 열어 쥐고 있어 KWin 이 없어도 연결된다 (Plasma 6.6.7, 컨테이너에서 잼).
- 대처: `pocketop-kwin` 이 KWin 에만 `KDE_DEBUG=1` 을 주어 KCrash 를 끈다. 래퍼가 KWin 을 두 번째로 부르면 `pocketop-kwin` 이 맨 위 프로세스를 끝낸다. 떴는지는 연결이 아니라 `wl_display.sync` 의 답으로 본다 (`GuiService.answers`).
- 5초 늦게 안다: 앱이 띄운 프로세스는 SIGTERM 이 막힌 채 뜨고(`/proc/<pid>/status` 의 `SigBlk`) 자식도 물려받는다. `pocketop-kwin` 이 보낸 SIGTERM 이 듣지 않아, 세션이 `plasma_session` 을 5초 기다리다 제 힘으로 끝났다. 로그의 `데스크탑 종료` 가 143 이 아니라 0 이면 이것이다. `pocketop-desktop` 이 데스크탑을 띄우기 바로 전에 막힘을 푼다. 안드로이드의 `Process.destroyForcibly()` 도 SIGTERM 이라 같은 까닭으로 듣지 않는다: 막힘을 풀지 않는 프로그램은 `android.os.Process.sendSignal` 로 SIGKILL 을 보낸다 (영상 해독 데몬, [ADR-0085](adr/0085-guest-video-decode.md)). 컨테이너에서 5.3초가 0.4초 안이 됐고, 5.6초 걸리던 로그아웃도 같이 빨라졌다.
- SEGV 일 때만 늦다 (CI): 커널이 코어 덤프를 프로그램에 넘기는 곳에서는 다 넘길 때까지 KWin 이 `CoreDumping` 상태로 남는다. GitHub runner(systemd-coredump, RSS 100MB 의 KWin)에서 36번에 375~793ms, 그 뒤 데스크탑이 끝나기까지는 20ms 안이고, KILL 은 덤프가 없어 모두 25ms 안이다. 시험의 1초를 두 번 넘겼다(1050·1130ms). `pocketop-kwin` 이 코어 크기 한도를 1 로 두면 36번 모두 20ms 안이다 (2026-12-31). 폰의 `core_pattern` 과 한도는 재지 않았다.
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
- KWin 은 이때 끝내려고 하지만(`Exiting.`) 이벤트 루프가 돌기 전이라 끝나지 않고 소프트웨어 그리기로 물러난다. GPU 로 그리는 프로그램의 창은 그리지 못한다. KWin 이 GPU 로 그리면서 장치의 이름만 모르는 때(`No render node have been found`)도 화면은 검다.
- 드물다: 덮어 깐 뒤 열기 15번에 한 번 났다. GPU 열기만 되풀이해서는, 파일을 다시 쓰지 않으면 1,500번에 0번이다.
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
- 대처: `vfork` 한 자식이 `pthread_once` 안에서 단 `SIGCHLD` 처리기를 상류 훅이 부모에게도 단다 (DroidDeck#4760, `hook/borrowed.c`). 0.7.0 까지는 우리 훅이 `__interceptor_vfork` 라는 이름을 내놓아 Qt 가 `fork` 를 쓰게 했다. 진짜 Qt 6.10.2 로 쟀다 (12-24): 둘 다 없으면 `waitForFinished` 가 기한 3초를 다 쓰고, 상류 것만으로 3 ms 안에 끝난다.
- 12-20 부터 모든 커널: 상류 훅(DroidDeck#3594)이 `syscall()` 로 부른 `waitid(P_PIDFD)` 를 커널과 상관없이 `EINVAL` 로 답한다. Qt 는 그렇게 묻으므로 새 커널(S24U)에서도 `SIGCHLD` 길로 가고 같은 결함에 걸린다.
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
- 증상: fcitx5 가 포커스는 받는데 키를 하나도 못 받는다.
- 원인: KWin 은 환경 변수 `KWIN_DEVICE_SKIPS_INPUT_METHOD` 에 이름이 있는 자판의 키를 입력기에 주지 않는다. 변수가 없으면 빈 글 하나가 든 목록과 견주는데, 중첩 KWin 의 자판은 이름이 빈 글이라 늘 걸린다 (KWin 6.6.7 의 `src/input.cpp`, `src/backends/wayland/wayland_backend.cpp`).
- **지금 판에는 이 변수를 넣지 않는다** (가상 머신은 자판에 이름이 있어 거꾸로 넣어야 한다, [F-193](#f-193)). 다른 값이 들어가면 KWin 이 키의 누름과 뗌마다(Shift 도) 조합 중인 글자를 확정한다. 컨테이너의 중첩 KWin 에서 Chrome 159 의 `있` 이 `이있있` 이 됐다. 없으면 Chrome·Kate·Konsole 모두 맞다.
- 대처: 앱이 한글을 조합하고 `pocketop-ime` 가 글자만 넣는다 ([ADR-0008](adr/0008-desktop-hangul-ime.md)). 그래서 일본어·중국어 입력기는 쓸 수 없다.

<a id="f-16"></a>
### F-16. 컴포지터만 다시 뜨면 죽은 레이어가 화면을 가린다
- 증상: 재연결 뒤 화면이 옛 장면에 멈춘다. 통계는 `0 on screen`. `dumpsys SurfaceFlinger` 에 같은 이름의 레이어가 둘이다.
- 원인: zero-copy 레이어는 메인 프로세스의 SurfaceView 밑에 달려, `:wayland` 만 죽으면 남는다.
- 대처: `GuiClient` 가 다시 연결되면 SurfaceView 를 새로 만든다.

<a id="f-17"></a>
### F-17. 우분투 Chrome 이 영상을 CPU 로 푼다
- 원인: 리눅스 Chrome 은 VA-API 로만 하드웨어에 닿는데 게스트에는 그 드라이버가 없었다. DroidDeck 의 가짜 V4L2 디코더는 Steam Remote Play 전용이다.
- 대처: 0.7.0 부터 '우분투 영상 하드웨어 해독' 을 켜면 우리 드라이버로 푼다 ([ADR-0085](adr/0085-guest-video-decode.md)). 기본은 꺼져 있고 확인한 폰에서만 켜진다. 끈 폰에서는 전처럼 CPU 가 풀고 GPU 가 그린다.

<a id="f-58"></a>
### F-58. Firefox 창은 뜨는데 탭이 모두 바로 죽는다
- 증상: 어떤 주소도 열리지 않는다. 탭 프로세스가 SIGSEGV 로 죽고 까닭은 `Shared memory PlatformHandle is not safe to map` 이다.
- 원인: Firefox 는 memfd 를 `/proc/self/fd/N` 으로 다시 열어 읽기 전용 fd 를 만드는데, 안드로이드의 SELinux 가 그 다시 열기를 거부한다 (EACCES).
- 지금: 12-20 에 게스트 훅이 DroidDeck main(ff0338b5)으로 오르며 상류가 풀었다. 거절된 읽기 전용 다시 열기에 같은 내용의 봉인한 memfd 를 준다 (DroidDeck#3734·#3905·#3942·#3767·#4279). Chromium 158 계열도 같은 고침을 받는다. 그 전에는 `MOZ_SHM_NO_SEALS=1` 을 주는 감싸개로 피했다 (감싸개는 뺐다).
- 다시 나면 샌드박스를 끄는 변수로 풀지 않는다.

<a id="f-155"></a>
### F-155. 새로 뜬 터미널(ghostty)이 머신의 herdr 에 처음 붙을 때 드물게 세그폴트로 죽는다
- 증상: 붙은 지 몇 초 안에 종료 코드 139. 죽은 자리는 `io` 스레드, 주소 `0x108` (우분투의 ghostty 1.3.0~us1-0ubuntu1.2). 죽지 않아도 herdr 가 물은 색의 답 일부가 사라질 수 있다.
- 원인: ghostty 1.3.x 의 버그. 셸에 보낼 글을 담는 32칸이 다 차 두 배로 늘릴 때, 줄의 맨 앞이 0번 칸이 아니면 아직 줄에 있는 칸을 다시 내준다 (`src/datastruct/segmented_pool.zig`). herdr 는 붙을 때 256색을 한꺼번에 물어 답이 260개쯤 밀린다. 한 번 크게 늘어난 뒤에는 넘치지 않아 새로 뜬 ghostty 에서만 난다. 죽는 것은 epoll 을 쓸 때뿐인데, 안드로이드는 io_uring 을 막아 늘 epoll 이다. 게스트 훅은 까닭이 아니다: 컨테이너에서 훅이 있든 없든 60번에 열 몇 번 죽었다.
- 상류: [libxev#234](https://github.com/mitchellh/libxev/issues/234) 가 같은 죽음이다. ghostty 1.4.0 은 이 모음을 없앴다 ([ghostty#13659](https://github.com/ghostty-org/ghostty/pull/13659)). 우분투의 ghostty 가 1.4 로 오르면 고침을 지운다 (2026-12-14 에는 없었다).
- 대처: 훅이 ghostty 의 기계어에서 늘리는 셈을 두 배에서 네 배로 바꾼다 (`tools/hook-build/pocketop/ghostty-pool.c`). 자리를 찾지 못하거나 바꾸지 못하면 그대로 두고 로그에 한 줄을 남긴다.
- 다른 자리에서 죽으면: 우분투의 프로그램은 안드로이드의 tombstone 을 남기지 않으므로 `guest/libpocketopgpu/crash.c` 가 죽은 자리를 적는다. 문제 보고에 들어가고, 손으로는 `files/gui/app.log` 에서 `pocketop-crash:` 를 찾는다.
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
- 대처: 훅이 길을 한 칸씩 `O_NOFOLLOW` 로 걸어 같은 약속을 지킨다 (`tools/hook-build/pocketop/openat2.c`). 밖으로 나가면 커널처럼 `EXDEV` 다. 플래그를 버리고 `openat` 으로 열거나 tar 를 낮은 판으로 묶어 두면 CVE 가 되살아나므로 하지 않는다.
- 남은 것: `RESOLVE_IN_ROOT`·`NO_XDEV`·`CACHED` 와 `syscall(SYS_openat2)` 로 직접 부른 것은 전처럼 ENOSYS 다. 우분투 데스크탑까지 깐 패키지 약 880개에서 glibc 의 `openat2` 를 부르는 것은 tar 하나였다.
- 시험: `tools/hook-build/test/openat2-test.sh` (진짜 커널의 답과 견주고, 진짜 tar 로 밖에 쓰기를 막는지 본다).

<a id="f-174"></a>
### F-174. 게스트의 망 장치 목록이 비어 Windows 프로그램이 망이 없다며 기다린다: netlink EACCES
- 증상: 망 어댑터를 묻는 Windows 프로그램(Wine)이 켜진 뒤 로그인까지 약 70초, 그 가운데 55초를 기다린다. `WINEDEBUG` 기록에 10초마다 `err:nsi:update_if_table if_nameindex failed, errno 13.` 이 난다 (12-15 실측 8번).
- 원인 (SELinux 정책과 위 기록으로 확인, 폰에서 시스템 콜을 찍어 보지는 않음): `targetSdk 28` 인 앱은 `untrusted_app_27` 이고, 안드로이드 13 부터 `NETLINK_ROUTE` 소켓의 `bind` 와 `RTM_GETLINK` 가 막혔다 (b/141455849). glibc 의 `if_nameindex`·`getifaddrs` 가 EACCES 로 끝나 Wine 의 장치 목록이 빈다. `SIOCGIFHWADDR`, `/proc/net/*`(F-08), `/sys/class/net/*/` 도 앱은 못 읽는다.
- 대처 (`tools/hook-build/pocketop/ifaddrs.c`, 까닭과 길은 그 머리에): 막혔을 때만 훅이 bionic 처럼 bind 없이 `RTM_GETADDR` 로 채운다. lo 는 루프백, 나머지는 이더넷이라고 답해 Wine 이 lo 를 어댑터 목록에서 뺀다.
  - 기본 게이트웨이(0.5.5): `/proc/net/route` 를 netlink 경로 표로 만들어 준다. Android 가 망마다 따로 둔 표의 기본 경로도 넣는다. 폰에서 확인은 아직이다.
  - MAC(0.6.0, ADR-0071): 진짜 MAC 은 기기를 알리는 값이라 쓰지 않고, `/etc/machine-id` 와 장치 이름의 해시로 지어낸 '로컬 관리' 주소를 준다. 우분투를 다시 깔기 전까지 같다. machine-id 가 없으면 0 이다. `carrier` 는 장치가 RUNNING 이면 1.
- 남은 것: 주소가 없는 장치, `AF_PACKET` 항목(통계), 장치가 바뀌었다는 알림(Wine 의 `poll_events`)은 없다. 프로그램이 직접 여는 netlink 는 Chrome 처럼 묻는 것만 된다 ([F-187](#f-187)).
- 시험: `tools/hook-build/test/ifaddrs-test.sh`.

<a id="f-186"></a>
### F-186. Chrome 에서 Passkey 로그인 창이 뜨지 않는다: 앱에게 막힌 uevent netlink
- 증상: 사이트에서 Passkey 로그인을 누르면 창도 오류도 없이 기다린다. `chrome://device-log` 의 FIDO 가 "Transport availability not yet ready" 에서 멈추고, Chrome 의 stderr 에 `Failed to initialize a udev monitor.` 가 있다.
- 원인: 안드로이드의 SELinux 가 장치 소식 소켓(`NETLINK_KOBJECT_UEVENT`)을 EACCES 로 막아 (12-22 S24U) libudev 의 감시가 NULL 이 된다. Chrome 158 의 HID 쪽(`hid_service_linux.cc`)은 감시가 없으면 첫 열거가 끝났다고 알리지 않고, Passkey 창은 모든 찾기가 시작돼야 뜬다.
- 대처 (`tools/hook-build/pocketop/uevent.c`): 막혔을 때만 훅이 묶지 않은 `NETLINK_ROUTE` 소켓을 대신 주고 `bind` 는 됐다고 답한다. 소식은 오지 않는다. 우분투에는 udevd 가 없어 진짜 소켓의 "udev" 감시도 조용하다.
- 같이 달라진 것 (S24U, 창 없는 Chrome): WebHID 의 `getDevices` 가 0개로 바로 답한다. libudev 로 감시를 여는 다른 프로그램(SDL, KDE)도 감시를 얻는다.
- 남은 것: 폰에 꽂은 USB 보안 키는 보이지 않는다 (장치 파일이 막혀 있다). Wine 과, libc 를 거치지 않는 프로그램은 전처럼 막힌 채다. SDL 은 감시를 얻으면 `/dev/input` 을 직접 보지 않는다: 게임패드를 게스트에 넘기게 되면 이 소켓에 소식을 넣거나 `SDL_JOYSTICK_DISABLE_UDEV=1` 이 필요하다.
- 시험: `tools/hook-build/test/uevent-test.sh`.

<a id="f-187"></a>
### F-187. 게스트의 Chrome 에서 WebRTC 가 연결되지 않는다: 비어 있는 망 장치 목록
- 증상: WebRTC 가 폰의 안드로이드 Chrome 에서는 되고 우분투의 Chrome 에서만 연결되지 않는다 (12-25 S24U). `RTCPeerConnection` 이 `gathering` 에 머물고 후보가 하나도 나오지 않는다. Chrome 의 stderr 에 `Could not bind NETLINK socket: Permission denied (13)`.
- 원인: Chrome 은 `getifaddrs`(F-174 가 고친 것)를 쓰지 않고 `NETLINK_ROUTE` 소켓을 묶어 `RTM_GETADDR`·`RTM_GETLINK` 를 보낸다 (`address_tracker_linux.cc`). 앱은 묶기와 `RTM_GETLINK` 가 막혀 목록이 빈다. 켜진 장치로 알려 주지 않은 장치의 주소는 빼므로 묶기만 풀어서는 안 된다. `setopt`·`connect`·`nlmsg_read` 는 앱에 열려 있다 (AOSP `net.te`).
- 대처 (`tools/hook-build/pocketop/webrtc.c`, 길은 그 머리에): 커널이 거절했을 때만, 주소의 소식은 `NETLINK_ADD_MEMBERSHIP` 으로 청하고 장치 목록은 지어낸 MAC(F-174)으로 훅이 만들어 그 소켓의 받는 줄에 넣는다. 장치의 소식은 진짜 MAC 이 실려 와 청하지 않는다 (ADR-0071).
- 같이 달라지는 것: Chrome 과 Electron 이 망이 끊기고 바뀐 것을 안다. `navigator.onLine` 이 움직이고, 받던 중에 망이 바뀌면 `ERR_NETWORK_CHANGED` 가 날 수 있다.
- 남은 것: 이웃·경로의 소식까지 청하는 묶기(Firefox, GLib)와 `ip` 는 전처럼 막힌 채로 둔다: 반만 되는 감시로 망이 끊겼다고 여길 수 있다. Wine 과 libc 를 거치지 않는 프로그램도 그대로다. 폰에서 연결되는 것까지 봤다 (12-25 S24U). `NETLINK_ADD_MEMBERSHIP` 이 되는지는 정책으로만 봤다: 안 되는 기기라면 Chrome 을 켤 때의 장치만 안다.
- 시험: `tools/hook-build/test/webrtc-test.sh`, 진짜 Chrome 은 `webrtc-chrome.sh` (손으로. 고침이 없으면 후보 0개).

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
- 원인 1 (번역 파일이 없다): 공식 Ubuntu base 의 `/etc/dpkg/dpkg.cfg.d/excludes` 가 `/usr/share/locale/*/LC_MESSAGES/*.mo` 를 뺀다. 데스크탑 팩에도 KDE 의 `.mo` 가 없다.
  KDE 의 번역은 각 패키지의 deb 안에 있어, language-pack 만 깔아서는 바뀌지 않는다.
- 대처 1: `pocketop-desktop-install` 이 한국어로 새로 깔 때 `path-include` 를 더하고(`dpkg.cfg.d/pocketop-lang`, 뒤의 `apt upgrade` 에도 남는다), 깔린 패키지의 deb 를 다시 받아 한국어 `.mo` 만 꺼낸다 (138 MB 를 더 받는다). 빠진 파일은 dpkg 의 파일 목록(`info/*.list`)으로 안다: 뺀 파일도 거기 적힌다. 이미 깔린 데스크탑은 바꾸지 않는다.
- 원인 2 (있어도 못 찾는다): glibc 는 `.mo` 를 안쪽의 open 으로 열어 훅을 지나지 않는다. `/usr/share/locale` 을 안드로이드의 루트에서 찾으므로 gettext 를 쓰는 모든 프로그램이 영어다.
  훅이 없는 컨테이너에서는 드러나지 않는다: 폰과 다른 점이 훅인 시험은 훅을 얹고 돌린다.
- 대처 2: 훅이 `bindtextdomain`·`textdomain` 을 받아 게스트 폴더의 진짜 자리를 glibc 에 준다 (`tools/hook-build/pocketop/gettext.c`). 우분투의 glibc 가 따로 보는 `/usr/share/locale-langpack`(GTK, coreutils 의 번역)도 맞춘다.
  폴더를 정하지 않고 번역만 찾는 셸 스크립트의 `gettext` 명령에는 훅이 `TEXTDOMAINDIR` 을 넣어 준다. 이 변수를 보지 않으면서 `dgettext` 만 부르는 프로그램은 영어로 남는다 (아직 만나지 못했다).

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

<a id="f-165"></a>
### F-165. 강제로 죽은 뒤 LibreOffice 가 아무 말 없이 열리지 않는다
- 증상: LibreOffice 를 켜 둔 채 데스크탑을 끄거나 프로그램이 강제로 죽으면 다시 열리지 않는다. 데스크탑을 다시 켜도 같다 (v0.4.0 까지, 노트20).
- 원인: 유닉스 소켓의 이름은 108바이트까지인데 rootfs 의 경로가 55자다. 게스트에서 53자가 넘는 이름은 훅이 `/tmp/.ctx_sock_<해시>` 로 바꿔 묶어, 원래 이름에는 파일이 없다. 프로그램은 남은 소켓이 있는 줄 모른 채 묶다가 `EADDRINUSE` 를 받는다.
- 대처: 훅이 묶은 소켓 파일을 제 이름의 자리로 옮긴다 (`tools/hook-build/pocketop/long-sock.c`, 규칙은 그 머리에). 커널은 소켓을 이름이 아니라 파일로 찾는다. `sendto`·`sendmsg` 의 경로도 `connect` 처럼 바꾼다. 소켓의 `link` 는 지금도 안 된다: 폰이 앱의 `link()` 를 막는다.
- 소켓을 쥔 프로세스가 있는지는 **데이터그램** 소켓으로 붙어 보면 안다: 없으면 `ECONNREFUSED`, 있으면 `EPROTOTYPE`. 스트림으로는 아직 `listen` 하지 않은 서버와 구별되지 않는다.
- 정적 Go 프로그램은 `gosys.c` 가 해시한 이름에 바로 묶고, 죽은 소켓은 같은 법으로 보고 치운다 (`patches/pocketop-166-gosys.patch`). 이 코드는 프로그램 파일의 빈칸에 들어가므로 커지면 고치지 못하는 Go 프로그램이 생긴다: 빌드가 크기를 막는다.
- 하지 않는 것: Go 가 아닌 정적 프로그램과 1.19 전의 Go(손댈 자리가 없다), Go 서버의 긴 이름에 파일 보이기(붙는 것은 된다. 산 서버의 이름을 지우고 바로 또 여는 것은 `EADDRINUSE`), `sendmmsg` 의 경로(쓰는 프로그램을 찾지 못했다).

<a id="f-180"></a>
### F-180. 저장소 권한을 선언하면 앱이 만든 파일도 경로로 열지 못하고, 받으면 묶지 않은 `/sdcard` 도 우분투에 보인다
안드로이드 17 의 AOSP 소스(`android17-release`)와 진짜 훅으로 확인했다. 폰에서 잰 것이 아니다. 설계는 [ADR-0078](adr/0078-phone-files-in-ubuntu.md).
- targetSdk 28 인 앱은 READ·WRITE_EXTERNAL_STORAGE 를 받으면 공용 폴더 전체를 경로로 읽고 쓴다 (`OP_LEGACY_STORAGE`). 제조사가 고친 폰은 다를 수 있다.
- 권한을 **선언만 하고 받지 않으면** 선언하지 않은 앱보다 좁아진다: 제가 만든 파일도 경로로는 EACCES 다. MediaStore 로는 열린다. 그래서 앱이 내보낸 파일은 MediaStore 로 연다 (`phonefiles/PhoneStorage`).
- 훅은 `/sdcard` 와 `/storage` 를 안드로이드의 경로로 보고 지나가게 했다. 묶기를 빼도 폰의 파일이 보이고, `--one-file-system` 을 준 백업 tar 가 폰의 파일을 담았다.
  - 12-22 의 훅부터(DroidDeck#4626) 훅이 스스로 가린다. **켜는 신호는 묶기 목록이다**: `/storage/emulated/<숫자>` 를 제 이름으로 묶은 줄이 있으면 연다. 그래서 켤 때 `/storage/emulated/0:/sdcard` 말고 그 줄도 준다 (`guest/PhoneBind`).
  - 훅이 못 가리는 것: `/proc/self/root/sdcard`, 묶기 목록을 받지 않는 정적 Go 프로그램(코드로만 확인), SD 카드(`/storage/<이름>`)와 `/storage` 의 목록. 뒤의 것 때문에 두 이름을 묶어 가리는 것도 그대로 둔다.
- 이름을 묶어 가려도 **폰을 가리키는 링크로는 그대로 읽고 쓰고 지운다**: 길 가운데의 링크와 상대 경로로 연 링크는 커널이 따라간다. 폰의 대역을 다른 이름으로 두고 시험하면 드러나지 않는다. 그래서 막는 것은 권한 내려놓기다.
- 스스로 내려놓는 길은 안드로이드 13 부터의 `Context.revokeSelfPermissionsOnKill` 이다. uid 의 프로세스가 모두 사라진 순간 거둔다: 포그라운드 서비스나 같은 uid 의 프로세스가 하나라도 있으면 남는다. 두 권한이 거둬지면 링크로도 막힌다. 안드로이드 13~16 에서는 끄는 중에 카메라·마이크·알림을 허용하면 예약이 취소되어 한 번 더 종료해야 한다.
- 대처: 두 이름을 늘 가리고 (`guest/PhoneBind`), 끄면 권한을 내려놓으며 거둬질 때까지 "끄는 중" 으로 보인다 (`phonefiles/PhoneFilesSwitch`). 시험은 `tools/hook-build/test/phone-files-test.sh`.

<a id="f-168"></a>
### F-168. 프롬프트와 파이썬의 현재 폴더가 폰의 긴 경로로 나온다
- 증상: Konsole 의 프롬프트가 `~` 대신 `/data/user/0/…/files/linuxfs/home/ubuntu` 다. 파이썬의 `os.getcwd()` 도 같다 (v0.4.0 까지). 터미널이 `PWD` 를 넘기면 드러나지 않는다.
- 원인: 상류의 훅은 `realpath` 와 `/proc/self/cwd` 의 답에서는 rootfs 의 앞부분을 떼지만 `getcwd` 에서는 바인드한 폴더만 바꿨다 (12-20 에도 같다: DroidDeck#3481·#3734).
- 대처: `getcwd`·`getwd`·`get_current_dir_name` 이 게스트 경로로 답한다 (`tools/hook-build/pocketop/getcwd.c`). 정적 Go 프로그램은 `gosys.c` 가 바꾼다. 훅을 지나지 않는 시스템 콜로 물으면 긴 경로다.
- **Bun 실행 파일(Claude Code)에는 긴 경로를 그대로 준다**: 현재 폴더의 이름으로 지난 대화를 찾아(`~/.claude/projects/<경로>`) 바꾸면 안 보인다. 그 대신 뜰 때 `PWD` 를 게스트 경로로 맞춘다: 그러지 않으면 폴더만 바꿔 띄운 Claude 가 제 폴더의 파일을 "작업 폴더 밖" 이라며 거절한다.
  - 이것을 시험할 때 `--allowedTools` 에 `Read`·`Write` 를 넣으면 작업 폴더를 따지지 않아 문제가 보이지 않는다.
  - Bun 인지는 PIE 가 아닌 실행 파일의 "Bun" 노트로 안다. Claude Code 가 PIE 로 바뀌면 새 대화 폴더가 생긴다 (지난 대화는 남는다).
- 긴 경로로 전에 만들어 둔 git·venv·CMake 폴더는 계속 열린다. 다른 것 셋:
  - git worktree 를 지우거나 옮기면 "is not a working tree" 나 "does not point back" 으로 끝난다. **본 저장소에서 `/home/…` 경로를 주고** `git worktree repair ../wt` 를 한 번 한다. 경로 없이 하거나 worktree 안에서 하면 풀리지 않는다.
  - poetry 는 전의 가상 환경을 찾지 못한다. `poetry install` 을 다시 한다.
  - git 설정의 `includeIf "gitdir:…"` 는 `~/` 로 적은 것만 듣는다.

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
- 증상: 한글을 치다 보면 앞 글자가 지워지거나 같은 글자가 줄줄이 들어간다. 단축키 뒤에 그 글자가 혼자 되풀이된다. 드물게 스페이스나 백스페이스 한 번이 먹지 않는다.
- 원인: `DesktopApp.key` 가 키마다 한글 조합기에 먼저 묻고, 조합기가 먹었다고 하면 뗌도 게스트에 보내지 않았다. 누름을 게스트로 보낸 키를 쥔 사이에 상태가 바뀌면 그 뗌이 먹힌다: 백스페이스를 떼기 전에 다음 자모를 누름, 조합 키에서 수식키를 먼저 뗌, 스페이스를 떼기 전에 Ctrl 을 누름, 누른 사이에 한/영이 바뀜.
  뗌을 받지 못한 키는 눌린 채 남아, 받는 앱이 혼자 되풀이한다 (Wayland 의 키 반복은 앱이 한다). 다시 누르면 컴포지터가 이미 눌린 키라며 버린다 (빠짐).
- 대처: 누름을 게스트로 보낸 키는 뗄 때까지 게스트 것이다. 뗌을 받지 못한 키가 다시 눌리면 게스트에서 먼저 뗀다 (로그 `데스크탑: 뗌을 받지 못한 키를 다시 눌러 게스트에서 먼저 뗌`). 잡기를 놓거나 포커스를 잃으면 눌린 키를 모두 뗀다.
- 수치 (노트20, 터미널): 고치기 전 한글 500번에 65자가 더 들어가고 하나가 빠졌다. 고친 뒤 영문·한글·섞어 1만 번씩에서 모두 0. 다시 잴 때는 `tools/debug/key-count.sh` ([DEBUGGING](DEBUGGING.md)). Chrome 에서는 재지 못했다.
- 남은 것: 조합 중에 백스페이스를 길게 누르면 조합 글자만 지우고 멈춘다.

<a id="f-55"></a>
### F-55. 한글을 치다 누른 스페이스·숫자가 방금 친 글자 앞에 들어간다
- 증상: "대" 다음에 스페이스를 쳤는데 스페이스가 "대" 앞에 들어간다. 숫자도 같다. 드물게 한글 바로 뒤의 Ctrl 조합이 먹지 않는다.
- 원인: 조합하던 글자와 그 뒤의 키는 KWin 에 다른 길로 닿는다. 글자는 `pocketop-ime` 가 입력기 자리에서 넣고, 키는 컴포지터가 키보드로 넣는다. 앱은 글자를 보내고 `pocketop-ime` 의 답을 기다린 뒤에 키를 보내는데, `pocketop-ime` 는 글자를 KWin 의 소켓에 쓰자마자 답했다. KWin 이 두 소켓 가운데 키를 먼저 읽으면 키가 앞선다. (추정) 터미널은 조합 중에 온 Ctrl 조합을 버린다.
  답을 150ms 안에 받지 못하고 지나치면 그 답이 다음 글자의 답으로 읽혀, 그 뒤로는 기다리지 않고 지나갔다.
- 수치 (노트20, 터미널): 고치기 전에는 한글 1만 번에 자리 바뀜 12·빠짐 1, 섞어 1만 번에 4·4 였다. 고친 뒤 모두 0 이다. 빠짐은 모두 한글 바로 뒤의 Ctrl 조합이었다.
- 대처: `pocketop-ime` 가 `commit_string` 뒤에 `wl_display.sync` 를 보내고, 그 콜백이 온 뒤에(KWin 이 그 글자를 처리했다) 답한다. 시험은 `tools/ci/pocketop-ime-test.py` (가짜 KWin).
- **폰이 바쁠 때 남아 있던 것 (0.7.2)**: 답을 0.15초까지만 기다려, 입력기나 KWin 이 그보다 오래 멎으면 다시 뒤바뀌었다. 한도를 늘리기만 하면 이번에는 글자가 앞의 스페이스를 앞지른다: 누름에는 답이 없었고, Qt 는 받은 키를 제 줄에 세우면서 입력기의 글자는 바로 넣는다.
  이제 `gui/InputOrder` 가 두 쪽 모두 답으로 맞춘다. 누름 뒤의 글자는 빈 `C` 의 답과 30ms 를 기다린다. 키의 뗌은 기다리는 글자를 앞지른다: 막히면 프로그램이 스페이스를 되풀이한다. 답이 3초 없으면 입력기가 멎은 것으로 보고 다시 답할 때까지 기다리지 않는다.
- 수치 (컨테이너의 중첩 KWin 6.6.7, 두 글자 낱말 일곱 개를 한 타 70ms 로, 치는 동안 두 번 멈춤): 전에는 0.5초와 2초를 멈추면 Kate·Konsole·Chrome 모두 잰 것마다 틀렸다 (0.2초는 넷 가운데 많아야 둘). 고친 뒤 0.2·0.5·2초를 때를 바꿔 여섯 번씩, 스페이스를 떼기 전에 다음 자모를 누르는 것까지 차례가 모두 맞다. 폰에서는 재지 않았다. 재는 법은 `tools/debug/key-count.sh`
- 남은 것: 프로그램 스스로 멎었다 풀리면 Qt 에서는 여전히 바뀔 수 있다. 키를 누른 순간 KWin 이 0.5초 넘게 멎으면 뗌이 전해지지 않아 프로그램이 그 키를 되풀이한다 (2초에 스페이스 서른 몇 개). 영문만 쳐도 같다.

<a id="f-192"></a>
### F-192. Chrome 에서 한글 낱말의 마지막 글자가 두 번 들어간다
- 증상: "한글" 뒤에 스페이스를 치면 "한글글" 이 된다. Kate 와 Konsole 은 괜찮다. 실제 KWin 6.6.7 과 Chrome 159 를 서버의 컨테이너에서 돌려 봤다 (12-31). 지금 판의 중첩된 KWin 에서는 스페이스로는 나지 않고, **조합하다 마우스로 다른 곳을 누를 때** 난다. 드물다: 입력기가 답한 바로 뒤에 바빠야 한다. 그 순간을 만들면 네 번에 네 번이다.
- 원인: `pocketop-ime` 는 조합 중인 글자를 `preedit_string` 의 `commit` 값에도 넣어 맡긴다. 포커스가 떠나면 그 자리에 확정되게 하려는 것이다. KWin 은 `commit_string` 을 받아도 맡은 값을 지우지 않고, 키가 오거나 마우스를 누르면 그 앞에서 맡은 값을 확정한다 (중첩된 KWin 은 마우스만이다, [F-06](#f-06)). 앱은 완성된 글자, 빈 조합, 키를 차례로 보내지만 답을 기다리는 것은 완성된 글자뿐이라, 키가 빈 조합보다 먼저 KWin 에 닿으면 같은 글자가 한 번 더 들어간다.
- 대처: `pocketop-ime` 가 `commit_string` 바로 뒤에 빈 `preedit_string` 을 보내 맡긴 값을 비우고, KWin 이 거기까지 처리한 뒤에 답한다. 시험은 `tools/ci/pocketop-ime-test.py`.

<a id="f-193"></a>
### F-193. 가상 머신의 Chrome 에서 조합 중에 다른 키가 섞이면 글자가 두 번 들어간다
- 증상: "있" 을 치면 "이있" 이 된다. 겹자음에 Shift 를 누를 때, 빈칸을 떼기 전에 다음 자모를 칠 때, 조합 중에 Ctrl 을 누를 때 난다. Kate 와 Konsole 은 괜찮다. 실제 KWin 6.6.7 과 Chrome 159 를 서버의 컨테이너에서 돌려 봤다 (12-31).
- 원인: KWin 은 키 사건마다(누름, 뗌, 수식키) 입력기가 맡긴 조합 중인 글자를 확정한다 (`InputEventFilter::passToInputMethod` → `InputMethod::commitPendingText`). text-input v3 를 쓰는 프로그램(Chrome)만 해당한다. Qt 는 v2 라 맡겨 두지 않는다.
- 지금 판은 키로는 걸리지 않는다: 중첩된 KWin 은 이름이 빈 자판의 키를 입력기에 주지 않는다 ([F-06](#f-06)). 가상 머신의 자판에는 이름이 있어 걸린다. 마우스로 다른 곳을 누를 때 나는 것은 [F-192](#f-192) 다.
- 대처: 가상 머신에서는 `KWIN_DEVICE_SKIPS_INPUT_METHOD` 에 우리 자판의 이름을 적는다 (`vm/session/ime/user-units/`). 키를 받아 조합하는 fcitx5 같은 입력기는 지금 판처럼 쓸 수 없다. 이름이 relay 의 것과 같은지는 `tools/ci/pocketop-ime-test.py`, 섞어 친 글은 실제 KWin 과 Chrome 에서 `vm/session/test/run.py` 의 `chrome` 이 본다 (F-192 도).
- **안 되는 다른 길**: 조합 중인 글자를 KWin 에 맡기지 않기. 포커스가 떠날 때 Konsole 은 그 글자를 잃고 Chrome 은 두 번 넣는다.

<a id="f-194"></a>
### F-194. 키 바로 뒤의 한글이 그 키보다 먼저 들어간다: Qt 는 키를 줄에 세우고 입력기의 글자는 바로 넣는다
- 증상: Kate 와 Konsole 에서 빈칸과 다음 글자를 틈 없이 보내면 " 가" 가 "가 " 로 된다. Chrome 은 틈이 없어도 맞다.
- 수치 (서버의 컨테이너, KWin 6.6.7, Qt 6.10.2, 세 번씩): Kate 는 틈 2ms 까지 모두 틀리고 5ms 부터 모두 맞다. Konsole 은 10ms 부터 모두 맞다.
- 대처: 누름이 KWin 을 지났다는 답을 받고 30ms 를 둔 뒤 글자를 보낸다 (`gui/InputOrder`, 두 판이 함께 쓴다, [F-55](#f-55)). 가상 머신에서는 KWin 에 묻기 전에 그 누름이 게스트의 커널에 들어갔다는 답부터 받는다 (`gui/ImeLine`). 밀린 것을 몰아 보낼 때만 기다리게 된다.
- **남은 것**: 프로그램 자체가 멎었다 풀리면 그사이에 친 빈칸이 글자 뒤로 밀린다. 한 타에 70ms 로 치며 Kate 와 Konsole 을 0.3초 멈추니 났다. 프로그램이 키를 처리했는지 KWin 이 알려 주지 않아 앱이 기다릴 것이 없다.

<a id="f-195"></a>
### F-195. 자판 배열을 바꿔도 가끔 그대로다: kwriteconfig6 의 알림이 사라진다
- 증상: `kxkbrc` 는 `us` 인데 KWin 은 앞의 배열(`de`)로 키를 푼다. 다시 바꾸거나 데스크탑을 껐다 켤 때까지 그대로다.
- 원인: KWin 은 `kwriteconfig6 --notify` 가 세션 D-Bus 로 보내는 알림(`org.kde.kconfig.notify`)을 듣고 다시 읽는다. `kwriteconfig6` 은 알림을 보내는 줄에 세우고 바로 끝나서, 바쁠 때는 줄이 비기 전에 연결이 닫힌다.
- 수치 (12-31): QEMU 에서 8번에 1번. CPU 를 0.4 개로 묶은 컨테이너에서 30번에 1번, 아래의 대처를 넣으면 30번에 0번.
- 대처: `pocketop-keyboard-layout --live` 가 같은 알림을 `busctl` 로 한 번 더 보낸다 (두 판). `busctl` 은 다 보내고 끝난다.

<a id="f-29"></a>
### F-29. 커서가 손보다 늦고, 앞당겨 그리면 클릭이 빗나간다 (F-31 을 합침)
<a id="f-31"></a>
- 원인: 안드로이드는 마우스 이동을 모아 다음 박자에 준다. 커서를 모니터 창에 그리면 한두 박자가 더 붙는다.
- 대처: `requestUnbufferedDispatch` 로 오는 대로 받고, 커서는 레이어로 옮긴다.
- **해 보고 버린 것**: 표시될 때의 자리를 내다보고 앞당겨 그리기. 지연은 줄지만 멈출 때 넘쳤다 돌아오고, 그 사이의 클릭이 보이는 곳이 아닌 데로 간다. 보이는 커서는 늘 실제 자리에 그린다. macOS·Windows·KWin·Mutter 도 커서의 자리를 만들어 내지 않는다.
- 커서가 덜덜거리면 멈춤을 "한 박자" 와 "두 박자 넘게" 로 나눠 센다. 한 박자 멈춤은 마우스가 모니터보다 느리면 어디에나 있다 (125Hz 마우스와 144Hz 모니터에서 박자의 9~13%). **두 박자 넘는 멈춤은 메인 스레드가 3ms 넘게 막힌 것이라 앱의 몫이다** (12-06 기록의 10.8%, 전부).

<a id="f-188"></a>
### F-188. 데스크탑에서 보이는 커서와 눌리는 자리가 어긋난다: 오른쪽 Ctrl 이 켜는 KWin 의 포인터 잠금
- 증상: 커서가 가리키는 데가 아닌 데가 눌린다. 오른쪽 Ctrl 을 한 번 더 누르면 돌아온다 (12-25 S24U). 로그에는 `lock requested by kwin_wayland` 와 `pointer frozen at` 이 있다.
- 원인: 중첩 KWin(6.6.4)은 창에 든 채로 쓰라고 오른쪽 Ctrl 이 눌릴 때마다 포인터 잠금을 켜고 끈다 (`wayland_backend.cpp` 의 `togglePointerLock`). 끄는 설정은 없다. 잠기면 컴포지터는 자리를 보내지 않고, KWin 은 상대 이동을 더해 자리를 따로 센다. 앱은 제 자리에 커서를 계속 그린다. 상대 이동은 절대 자리와 달리 한 번 놓치면 다시 맞지 않는다.
  - 놓치는 곳 하나는 로그로 보인다: 잠긴 뒤 KWin 이 상대 이동을 받겠다고 할 때까지(최대 10ms) 움직인 것은 어디로도 가지 않는다. 화면 끝에서 멈추는 자리의 차이 같은 다른 까닭이 더 있는지는 재지 않았다.
  - KWin 은 꺼진 것까지 출력마다 잠금을 청한다. 뒤에 온 둘째 출력(WL-1)의 잠금이 첫째 것을 밀어내고 포인터의 초점까지 가져간다.
- 대처: 컴포지터가 KWin 의 잠금을 받기만 하고 걸지 않는다 (`compositor.c` 의 `constraint_create`). 프로토콜은 언제 걸리는지 약속하지 않아, KWin 은 하던 대로 절대 자리를 받고 다음 오른쪽 Ctrl 에 청을 거둔다. 키는 오른쪽 Ctrl 그대로 간다. KWin 을 거치지 않고 컴포지터에 바로 붙은 프로그램의 잠금과 가두기는 그대로다.
- 잃은 것: 데스크탑 안의 게임은 마우스로 시점을 돌리지 못한다. KWin 은 절대 자리만 받으면 상대 이동을 0 으로 전하기 때문이고, 전에도 그랬다. 전에는 오른쪽 Ctrl 로 잠근 동안에만, 앱의 커서가 화면 끝에 닿을 때까지 돌았을 것이다 (소스로만 보았다). 제대로 되게 하려면 KWin 이 절대 자리의 차이를 상대 이동으로 전해야 한다.
- 시험: `tools/ci/compositor-test.sh` 의 `pointer_lock`.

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
- 확인하는 법: `QT_LOGGING_RULES=qt.qpa.input.methods=true WAYLAND_DEBUG=1` 로 띄운다. 마지막 `wl_keyboard.enter` 뒤에 `text_input` 의 `enable` 이 안 나가면 이것이다. 코어 하나로 묶은 컨테이너에서는 거의 늘 난다. 훅의 시험은 `tools/hook-build/test/qt-focus-test.sh`.

<a id="f-171"></a>
### F-171. 앱 메뉴를 열고 바로 한글을 치면 첫 글자만 영문으로 들어간다 ("rㅏ나다")
- 증상 (Galaxy Note20 Ultra, Plasma 6.6.7): 메뉴를 열고 "가나다" 를 치면 늘 이렇게 된다.
- 원인: KDE 앱 메뉴(Kickoff)의 동작이다. 열렸을 때 포커스는 검색칸이 아니라 앱 눈금에 있고, 눈금이 받은 키를 검색칸에 넘겨 글자가 들어간 뒤에야 검색칸이 포커스를 받는다. 입력란이 없으니 앱은 첫 키를 영문 그대로 보낸다 (ADR-0008). 다른 입력기도 걸리고 KDE 에 열려 있다 ([477701](https://bugs.kde.org/show_bug.cgi?id=477701)). F-159 와는 다른 일이다.
- 대처: KWin 스크립트 `pocketop-menu` 가 메뉴가 열린 것을 세션 버스로 `pocketop-ime` 에 알리고, `pocketop-ime` 는 `pocketop-ime.menu` 를 둔다. 앱은 그 메뉴에 첫 글자를 보내기 전에 검색칸의 단축키 Ctrl+F 를 보내고, `pocketop-ime` 는 검색칸이 포커스를 받을 때까지 글자를 쥔다 (`DesktopText`).
- Ctrl+F 는 검색칸의 글을 모두 고르므로, 무엇이든 친 메뉴나 마우스로 누른 메뉴에서는 쓰지 않는다. 그때는 전과 같이 첫 글자가 영문이다.
- 검색칸이 없는 위 막대의 창에서는 첫 글자부터 0.5초 안에 친 글자가 버려지고, 그다음부터는 키 그대로 간다.
- **바탕화면에서 바로 치면 뜨는 KRunner 는 그대로 첫 글자가 영문이다.** 첫 글자가 들어가기 전에는 KRunner 가 뜰지 알 길이 없다. KRunner 를 먼저 띄우고 치면 된다.
- 쓰지 않은 길: 영문으로 들어간 글자를 나중에 지우고 한글로 바꾸기. 입력란의 글이 친 글자와 같다는 것만으로는 그 키가 넣은 글인지 알 수 없다. Kate 에서 글이 `s` 뿐인 줄에 커서를 두고 파일 메뉴의 `s` 를 누르면 그 줄이 `ㄴ` 으로 저장됐다.
- 시험: `tools/rootfs/menu-hangul-test.sh` (진짜 메뉴와 Kate), `DesktopTextTest`, `tools/ci/pocketop-ime-test.py`.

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
  - 상류의 글이 적은 길은 다르다: 직접 넘기려다 합성으로 되돌리는 장면에서도 같은 일이 난다 (오른쪽 Ctrl 로 포인터를 가둔 중첩 KWin). 이 길은 소스로만 보았고, F-188 뒤로는 그 잠금이 걸리지 않는다.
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

<a id="f-183"></a>
### F-183. Chrome 에서 하드웨어로 푼 영상의 색이 조금 틀리다
- 증상: 1080p 영상의 초록과 빨강이 CPU 로 풀 때와 조금 다르다(빨강 246 → 225). Chrome 이 해독한 버퍼를 복사 없이 화면에 쓰는 길에서만 그렇고, **실행 옵션이 없는 Chrome 158 의 기본이 이 길이다**.
- 원인: Chrome 158 의 `native_pixmap_egl_binding.cc` 가 제한 범위의 BT.709 영상에 일부러 `EGL_ITU_REC601_EXT` 를 준다. 드라이버의 흠이 아니다. 159 와 12-23 의 main 도 같다.
- 대처: `video-decode-2` 의 드라이버가 그 Chrome 에만 709 장면을 601 로 고쳐 써서 준다 ([ADR-0085](adr/0085-guest-video-decode.md) 결정 3). 정지 화면을 CPU 재생과 견준 값(서버의 Chrome 158, 소프트웨어 GL):

  | 영상 | 고치기 전 | 고친 뒤 | 옵션 둘 (전후 같음) |
  |---|---|---|---|
  | 1080p 709, H.264·HEVC·VP9·AV1 / 480p VP9 709 | 28dB | 52dB | 43 / 40dB |
  | 601: 1080p VP9·AV1, 480p H.264 | 53~54dB | 54dB | 27dB |
  | 480p H.264·HEVC, 709 | 28dB | 28dB | 40dB |
  | 1080p H.264, 601 | 54dB | **26dB** | 27dB |
  | 1080p H.264, 전범위 709 | 58dB | **25dB** | 39dB |

  굵은 두 줄은 나빠진 것이다: H.264 와 HEVC 의 색 표시(VUI)는 VA-API 로 넘어오지 않아 줄 수로 추정한다. HEVC 는 Chrome 에 CPU 해독기가 없어 같은 그림의 H.264 와 견줬다.
- **폰에서도 맞다** (S24U, Chrome 158, 12-23): 1080p 709 가 25.8dB → 45.2dB, 옵션 둘은 46.5dB. H.264·VP9·AV1 이 같은 값이다. HEVC 와 601·전범위·480p 는 폰에서 재지 않았다.
- 폰에서는 Chrome 의 자식 프로세스가 모두 `--type=zygote` 로 보인다 (까닭은 확인하지 않았다. argv 와 환경 변수가 메모리에 이어져 있지 않으면 서버에서도 그렇게 된다). **GPU 프로세스를 찾을 때는 인자 말고 `/proc/<pid>/maps` 에 드라이버가 있는지로 찾는다.**
- 옵션 `--disable-features=AcceleratedVideoDecodeLinuxZeroCopyGL` 은 그 길을 끈다: 폰에서 H.264·VP9·AV1 모두 41~42dB (12-22).
- EGL 을 가로채 709 로 바꾸지 않는다: Chrome 이 601 과 709 를 같은 값으로 주어 어느 쪽인지 알 수 없다.

<a id="f-184"></a>
### F-184. 하드웨어를 못 쓰게 된 H.264 영상이 안드로이드 CPU 해독기에서 거의 멎는다
- 증상: 재생 중에 하드웨어 해독기를 못 쓰게 되면 H.264 만 1초에 몇 장으로 떨어지고 끝내 오류가 난다. VP9·AV1·HEVC 는 이어진다.
- 원인: `c2.android.avc.decoder`(libavc)는 뒤에 두 장이 더 들어와야 한 장을 내놓는다. SPS 의 `max_num_reorder_frames` 를 0 으로 적어도 같다. Chrome 은 장면을 여섯 장만 쥐고 방금 보낸 장을 곧바로 기다리기도 해서, 둘이 서로를 기다린다.
- 해 보고 듣지 않은 것: AUD·SEI·filler·스트림 끝 표시로 밀어내기. 아무것도 바꾸지 않는 작은 장을 뒤에 붙이면 하나는 늦음이 한 장 줄고, 둘이면 해독기가 멎는다. 같은 입력을 서버의 libavc 에 넣으면 멎지 않아 까닭은 모른다.
- 대처: 하드웨어를 한 번 더 열어 보고, 그래도 안 되면 이 해독기로 가되 12ms 를 기다려도 안 나오는 장은 보이는 차례가 바로 앞인 장으로 대신한다. ffmpeg 로는 300장 가운데 2~6장만 달랐다. Chrome 에서는 멎지 않고 이어졌고, 그동안 움직임은 조금 거칠다.

<a id="f-185"></a>
### F-185. 하드웨어로 풀던 영상이 끝없이 멎는다: 해독기가 장면 하나를 버렸다
- 원인: MediaCodec 이 한 장을 내놓지 않고 다음 장으로 넘어가면, 상류의 드라이버는 다른 장이 계속 오는 한 그 장을 영영 기다린다. 조용함을 재는 시계가 다른 장이 올 때마다 처음으로 돌아가서다.
- 대처: 어떤 장이든 10초를 넘겨 기다리지 않고, 해독기가 2.5초 조용하면 멎은 것으로 본다. 그때는 마지막 열쇠 장면부터 새 세션에 다시 보낸다. VP9 와 AV1 은 차례대로만 나오므로 뒤 장이 먼저 오면 바로 안다.
- CPU 해독기도 그 장을 버리면 앞의 잘 나온 그림으로 대신하고 이어 간다. 처음에는 H.264 만 이렇게 했고([F-184](#f-184)), 나머지 셋은 거기서 오류로 끝났다. 두 해독기가 97장마다 한 장씩 버리게 한 시험에서 300장 가운데 2~6장이 대신한 그림이고, 이어서 많아야 두 장이다 (S24U, ffmpeg, 12-22).
- 깨진 VP9 가 29초 걸려 끝나는 것은 멎은 것이 아니다: 폰의 해독기가 깨진 뒤로 장마다 0.1초씩 쓴다.

<a id="f-189"></a>
### F-189. WebRTC 로 오는 HEVC 가 한 장도 풀리지 않는다: 드라이버가 첫 장을 쥐고 다음 장을 기다렸다
- 증상: 우분투 영상 하드웨어 해독을 켠 Chrome 158 에서 실시간 HEVC 가 연결만 되고 그림이 없다(`framesDecoded` 0). 해독기가 뜬 뒤 약 2.6초 만에 닫히는 일이 되풀이된다 (12-25 S24U).
- 원인: HEVC 의 슬라이스는 참조 목록을 SPS 에 둔 표의 번호로 적을 수 있는데(하드웨어 인코더가 흔히 그런다), VA-API 는 그 표를 넘기지 않는다. 상류의 드라이버는 표를 짐작하려고 많게는 32장을 쥐었다. 넣은 장이 나오기를 기다리는 프로그램과 서로를 기다리다 2.5초 뒤 실패로 끝났다.
  - 나는 때: 참조 목록이 SPS 에 있는 HEVC 이고 프로그램이 장마다 기다릴 때. 복사 없는 길을 끄는 옵션의 Chrome 과 ffmpeg 는 이런 HEVC 의 파일도 못 풀었다. 옵션이 없는 Chrome 은 32장 뒤에야 첫 그림이 나왔다. H.264·VP9·AV1 과 x265 의 기본은 원래 풀린다.
- 대처 (`video-decode-3`): VA-API 가 넘기는 참조 장면으로 목록을 만들어 슬라이스 머리에 바로 적는다 (`tva_h265_inline_rps`). 쥐는 장이 없다. 머리를 읽지 못하면 그 영상은 오류로 끝낸다.
- 서버에서 본 것: Chrome 158 의 WebRTC 가 0장 → 계속 풀림. 한 장씩 넣기, 여러 슬라이스, B 프레임, 데몬을 죽였다 살리기는 그림이 CPU 재생과 바이트까지 같다 (MediaCodec 은 libavcodec 으로 흉내).
- 보지 못한 것: 고친 드라이버를 폰의 칩으로 돌린 것, 증상이 난 영상의 SPS 와 그때의 실행 옵션, 장기 참조를 쓰는 HEVC.
- 이런 HEVC 가 또 안 되면: Chrome 을 `TERMUX_VA_DISABLE_HEVC=1` 로 띄운다. WebRTC 의 코덱에서 H265 가 빠지고 상대가 다른 코덱을 고른다 (서버에서 확인). HEVC 파일은 재생하지 못하게 된다.
- 시험: `tools/video-decode-test/link-test.sh` 의 "한 장씩" (arm64).

<a id="f-190"></a>
### F-190. 브라우저의 화면 공유에서 '창'·'전체 화면' 을 고를 수 없다: PipeWire 서버가 없다
- 증상: 웹 회의에서 화면을 공유하려 하면 고르는 창의 공유 단추가 눌리지 않는다. KWin 의 로그에 `kwin_screencast: Failed to connect PipeWire context`.
- 원인: Wayland 의 브라우저는 포털에 묻고, KWin 은 화면을 PipeWire 로만 내보낸다. 게스트에는 패키지만 있고 띄우는 것이 없었다. X11 로 띄운 브라우저도 같은 길을 쓴다.
- 대처: 화면 공유용 PipeWire 를 데스크탑과 함께 띄운다 ([ADR-0007](adr/0007-audio-pipe.md)). 브라우저의 '탭' 공유는 PipeWire 없이도 된다.
- 서버에서 본 것 (Plasma 6.6.7, Chrome 159, 훅 아래에서도): 전체 화면과 창 하나, 커서, 멈춘 화면에서는 장이 오지 않음. dmabuf 를 못 쓰면 메모리로 넘긴다.
- 보지 못한 것: 폰의 GPU. 가짜 렌더 노드에는 syncobj 가 없어 덜 그려진 장이 보일 수 있다. `desktop-no-gpu` 에서는 KWin 이 화면을 내보내지 않아 되지 않는다.
- 시험: `tools/rootfs/screen-share-test.sh`.

<a id="f-191"></a>
### F-191. Chrome 의 작은 아이콘이 흰 네모로 나온다: Mesa 가 앞 렌더 패스의 정보를 다음 패스에 준다
- 증상: 페이지의 벡터 아이콘 여럿이 한꺼번에 제 자리 크기의 꽉 찬 네모가 된다. 글자와 사진은 멀쩡하다. 한 번 틀리면 그대로 남고, 페이지를 확대했다 되돌리면 돌아온다.
- 원인: zink 는 GL 명령을 기록하는 스레드와 실행하는 스레드를 나누고, 패스마다 "스텐실을 쓰는가" 같은 정보를 순서대로 넘긴다. Mesa 의 공통 코드(`u_threaded_context.c`)가 어떤 순서에서 기록 쪽만 한 칸 나아가, 그 뒤의 패스들이 앞 패스의 정보를 받는다. Chrome 은 작은 도형을 한 그림에 모아, 스텐실에 모양을 찍고 그 자리만 흰색으로 덮는다. 앞 패스가 스텐실을 쓰지 않았으면 스텐실이 붙지 않아 네모 전체가 덮인다. Turnip 과는 상관없다: CPU 로 그리는 Vulkan 에서도 같은 수로 틀린다.
- 재현 순서: 한 그림에 그린다 → 그 그림을 복사한다(`glCopyTexSubImage2D`, `glBlitFramebuffer`)거나 거기에 작은 그림을 올린다(`glTexSubImage2D`) → 같은 그림에 이어 그린다 → 다른 그림에 스텐실을 찍고 덮는다.
- 대처: `ZINK_DEBUG=norp` 로 zink 의 렌더 패스 추적을 끈다. 데스크탑(`pocketop-desktop`)과 Wine 감싸개가 준다. 데스크탑에서는 `~/.config/pocketop/desktop-env` 에 적은 값이 이긴다. KWin 은 `GALLIUM_THREAD=0` 으로 돌아 처음부터 이 길을 쓰지 않는다. 데스크탑 밖 터미널의 다른 GL 프로그램은 zink 를 쓰지 않는다. 걷는 조건은 [UPSTREAM](UPSTREAM.md) 의 U-26.
- Mesa 의 판: 26.0.8 은 위 순서에서 늘 틀린다. 26.2.4 는 명령 묶음의 경계가 그 순서에 걸릴 때만 틀린다 (1200번에 6번). 남은 구멍은 26.2.7 의 소스에서 메워졌다 (돌려 보지는 않았다).
- 잰 것 (12-31 S24U, Mesa 26.0.8, 창 없는 Chrome 158): 복사와 아이콘이 섞인 시험 페이지에서 320장에 18장이 틀렸고, 끈 뒤에는 160장에 0장이다. 견준 장면(WebGL 하나, CPU 로 푼 1080p60 영상의 세 장)은 끄기 전과 픽셀까지 같고, WebGL·영상·창 없는 GL 프로그램 모두 느려지지 않았다. 스레드를 아예 끄는 `GALLIUM_THREAD=0` 으로도 낫지만 CPU 를 20% 더 쓴다.
- 보지 못한 것: 증상이 처음 보인 페이지에서 무엇이 그 순서를 만들었는지. 모니터에 띄운 Chrome, 해독 칩으로 푸는 영상, Wine 의 게임에서 끈 뒤의 속도.
- 시험: `tools/debug/zink-desync.sh` (폰 없이, 컨테이너에서).

<a id="f-207"></a>
### F-207. 가상 머신의 Chrome 에서 폰이 해독한 영상이 통째로 초록이다: 폰의 Vulkan 이 그림의 offset 을 읽지 않는다
- 증상: 영상 칩의 해독은 돈다(`VaapiVideoDecoder`, 데몬의 기록도 모두 씀). 밝기 무늬는 맞는데 색이 온통 초록이다 (01-02 S26, Xclipse 960). QEMU 에서는 맞게 나온다.
- 원인: 영상 한 장은 자원 하나에 밝기 면과 색 면이 이어져 있고, 색 면은 `VkImageDrmFormatModifierExplicitCreateInfoEXT` 의 `offset` 으로 가리킨다. Xclipse 는 이 값을 무시한다. 되물으면 0 이라고 답하고, 색 면을 들인 그림이 자원의 맨 앞(밝기 면)을 100% 그대로 읽는다. 들이는 크기를 늘려도 같다.
- 대처: 게스트의 Venus 가 그림을 만든 뒤 offset 을 되묻고, 달라는 것과 다르면 offset 0 으로 다시 만들어 `vkBindImageMemory` 의 자리로 옮긴다. 옮길 수 없으면 못 만든다고 답한다. 폰 이름으로 가르지 않는다. 걷는 조건은 [UPSTREAM](UPSTREAM.md) 의 U-35.
- 확인: S26 에서 색 면 읽기 네 가지와 EGL 의 NV12 가 모두 맞고, VP9 4K 가 제 색으로 나온다.
- 카메라와 화면 공유는 이 길을 쓰지 않는다: 카메라는 CPU 로 넘기고, KWin 이 내주는 화면은 한 면짜리 RGB 다 (짜임으로 본 것이고, 이 일로 따로 재지는 않았다).

<a id="f-210"></a>
### F-210. 높이 720 아래의 회의 영상을 칩으로 풀면 색이 조금 다르다: 드라이버가 작은 H.264 를 601 로 짐작한다
- 증상: Chrome 이 캔버스나 화면을 640x360 으로 보낸 것을 칩으로 풀면 빨강 (200,40,40) 이 (186,24,42) 로 보인다. 누가 만들었는지와 상관없다. CPU 로 풀면 맞고, 720p 는 칩으로도 맞다 (01-02 QEMU, Chrome 159).
- 원인: 영상에 적힌 색은 VA-API 로 넘어오지 않아, 드라이버가 Chrome 이 파일에 하는 짐작(720줄부터 709)을 따른다 (`tva_picture_is_709`). Chrome 의 회의는 크기와 상관없이 709 로 읽는다. 위의 값은 709 를 601 로 읽은 계산과 같다.
- 대처: 없다. 드라이버는 파일과 회의를 가르지 못한다. 회의에 맞추면 작은 파일의 색이 어긋난다. 카메라의 그림은 원래 601 이라 오히려 지금 쪽이 본래의 색에 가깝다.

<a id="f-209"></a>
### F-209. Exynos 의 H.264 인코더가 두 번째 열쇠 장면부터 머리를 빼고, 말하지 않은 색을 적는다
- 머리: SPS·PPS 를 맨 처음 한 번만 준다 (01-02 S26, `c2.exynos.h264.encoder`). 도중에 부탁한 열쇠 장면에는 없다. 그 장면부터 받는 쪽은 풀 수 없다.
- 색: 아무도 말하지 않았는데 SPS 에 "BT.709, limited" 를 적는다. 데몬은 넣은 그림의 색을 모른다: Chrome 159 가 보내는 것은 카메라면 601, 캔버스면 709 이고, 카메라일 때 제 CPU 인코더는 SPS 에 색을 적지 않는다 (서버의 Chrome 에서 확인).
- 대처: 데몬이 머리를 기억했다가 열쇠 장면마다 붙이고, 색 표시(`video_signal_type`)를 지운다 (`vm/video/patches/termux-va-with-encode.patch`). 폰이 낸 세 영상에서 지운 뒤에도 푼 그림은 바이트까지 같다.
- 그대로 둔 것: 레벨을 늘 5.2 로 적는다. 720p 에 견주면 지나치다. 레벨을 따지는 기기가 받는 것은 보지 못했다.
- 시험: 폰에서는 `vm/video/phone/venc.c`, 흉내는 `vm/video/test/lavc-mediandk.c`.

<a id="f-208"></a>
### F-208. 가상 머신의 Chrome 에서 AV1 이 열몇 장 뒤 멈춘다: 안드로이드의 AV1 해독기는 입력마다 그림이 하나씩 나와야 한다
- 증상: AV1 만 17장쯤에서 멎고, 1.5초 뒤 폰의 CPU 해독기로 바뀐 것도 일곱 장쯤에서 멎는다 (01-02 S26, Exynos). H.264, HEVC, VP9 는 된다. libavcodec 으로 흉내 낸 QEMU 에서는 드러나지 않았다.
- 원인: 안드로이드의 해독기는 그림이 나오지 않은 입력의 자리를 돌려주지 않는다. Chrome 이 VA-API 로 넘기는 꼴 그대로 장마다 입력 하나를 만들면 AV1 의 안 보이는 장(뒤의 장이 참조하기만 하는 것)도 입력 하나를 쓴다. 자리가 칩은 16개, 안드로이드의 dav1d 는 6개라 곧 다 찬다. VP9 는 안 보이는 장이 이어져도 괜찮았다: AV1 만의 일이다.
- 또 Exynos 는 한 입력 안에서 보이는 장 뒤에 `show_existing_frame` 이 붙어 있으면 그것에는 답하지 않는다.
- 대처: 드라이버가 입력 하나에 보이는 장이 꼭 하나 들게 묶는다 (`vm/video/patches/mesa-window.patch`): `[TD][안 보이는 장들][보이는 장]` 하나, 이미 푼 장을 보이라는 것은 `[TD][show_existing_frame]` 으로 따로.
- 확인: S26 에서 182개 입력에 182장이 CPU 해독과 같고, Chrome 이 1080p 2063장과 4K 를 끝까지 냈다.
- 시험: QEMU 의 흉내(`vm/video/test/lavc-mediandk.c`)가 그 자리를 세고 같은 규칙으로 멎는다. `vm/video/test-qemu.sh decode` 의 `av1-units` 가 입력마다 그림이 하나씩인지 본다. 폰에서는 `vm/video/phone/vunits.c`.

<a id="f-203"></a>
### F-203. 가상 머신의 데스크탑이 통째로 언다: 공유 창이 차 KWin 이 GPU 장치를 잃고, 그것을 치우다 끝나지 않는다
- 증상: 화면 공유를 되풀이하던 중 화면이 멎고 KWin 이 CPU 를 90% 쓴다. 죽지 않으므로 아무도 다시 띄우지 않는다 (01-01 S26, 화면 1920x1024, 공유 창 384MB). 기록은 `zink: couldn't allocate memory: heap=0 size=7864320` 다음에 `GL_CONTEXT_LOST`.
- 원인은 둘이다.
  - 공유 창(가상 머신과 앱이 함께 보는 메모리)이 찼다. 게스트의 Venus 가 다른 프로그램에 넘기는 버퍼마다 `HOST_VISIBLE` 을 달아, CPU 로 볼 일이 없는 KWin 의 그림과 창마다의 버퍼까지 창에 자리를 잡았다. 실패한 7864320 바이트가 화면 한 장이다.
  - Mesa 의 `zink_context_destroy` 가 제 목록을 잇다 고리를 만든다. core 에서 `screen->last_free_batch_state->next` 가 자기 자신이고 `screen->device_lost` 가 참이다. 같은 배치가 목록에 두 번 들어간 것으로 보인다 (코드로 읽음).
- 대처: CPU 로 볼 일이 없는 것은 공유 창 밖에 잡는다 ([약속](../vm/venus/PROTOCOL.md#창-밖의-자원)). 다 차도 KWin 의 몫은 남긴다. 그래도 KWin 이 멎으면 KWin 만 다시 띄운다. 걷는 조건은 [UPSTREAM](UPSTREAM.md) 의 U-32, U-33.
- 서버에서 잰 것 (QEMU, lavapipe, 공유 창 192MB): 4K 그림 8장에 공유 창은 0KB, 창 밖은 253MB 늘었다. 한 프로그램이 둘을 다 채운 뒤에 뜬 컴포지터가 120장을 모두 맞게 냈다. 프로그램 하나의 고정 몫은 공유 창 9~10MB 이고 8MB 가 Mesa 의 명령 자리다.
- 시험: `vm/venus/test-qemu.sh crowd`.

<a id="f-202"></a>
### F-202. 가상 머신에서 창을 닫거나 숨기면 Qt 프로그램이 통째로 죽는다: 드라이버가 없어진 창에 그림을 낸다
- 증상: 화면 공유를 고르는 순간 고르는 창이 죽고 공유가 되지 않는다 (12-31 S26, 여섯 번에 네 번). 그 창만의 일이 아니다. 그림이 움직이는 QtQuick 창을 닫거나 숨기는 프로그램이면 같다. 끊긴 프로그램에는 `The Wayland connection experienced a fatal error` 가 남고, 앞줄은 `invalid object`, `invalid method 1`, `xdg_surface must not have a buffer at creation` 처럼 때마다 다르다.
- 원인은 둘이고 따로 난다. OpenGL 창은 zink 이 Vulkan 으로 바꾸고 게스트의 Venus 드라이버가 컴포지터에 낸다.
  - Venus 는 Mesa 26.0 부터 그림 내기를 스레드로 미룬다. 스레드는 GPU 가 다 그리기를 기다렸다가 낸다. 그사이 Qt 가 창을 없애거나 숨기면 뒤늦은 그림이 규약을 어겨 KWin 이 연결을 끊는다.
  - zink 은 창을 `wl_surface` 의 메모리 주소로 기억하고, 닫은 뒤에도 한동안 쥐고 있다. 새 창이 같은 주소를 받으면 그 그림을 없어진 옛 표면에 낸다 (상류에 열려 있는 [mesa#17092](https://gitlab.freedesktop.org/mesa/mesa/-/issues/17092)).
- 대처: 게스트의 Venus 에 패치 둘 (`vm/venus/patches/mesa-0001`, `mesa-0002`, 걷는 조건은 [UPSTREAM](UPSTREAM.md) 의 U-30, U-31). zink 이 낸 Wayland 창은 미루지 않고, 표면이 바뀌었으면 스왑체인을 새로 만들게 한다. Vulkan 을 바로 쓰는 프로그램은 그대로 미룬다.
- **안 되는 다른 길**: `ZINK_DEBUG=flushsync`. zink 의 스레드만 끄고 Venus 의 것은 남는다 (S26 열 번에 아홉 번 죽음). `VN_PERF=no_async_present` 는 첫째만 막는다 (S26 공유 열 번에 0번 죽음). 같은 창을 닫았다 다시 열면 그래도 죽는다.
- 서버에서 본 것 (컨테이너, weston, 진짜 Qt 6.10.2 와 zink 26.2.4, GPU 는 lavapipe, 한 가지에 150번): 고치기 전에는 숨기기, 팝업 숨기기, 닫았다 열기, 새로 만들기가 모두 20번 안에 죽는다. 환경 값만 주면 닫았다 열기가 죽는다. 고친 뒤에는 넷 다 끝까지 간다.
- 닿지 않는 것: flatpak 과 snap 은 제 Mesa 를 들고 온다. 그 안의 zink 프로그램은 그대로다.
- 둘째 원인은 Venus 가 없어도 난다: 서버에서 zink 을 lavapipe 에 바로 이어도 닫았다 다시 연 창이 죽는다. 지금 판의 데스크탑도 zink 를 쓰지만 폰에서 보지 않았다.
- 시험: `vm/venus/test-qemu.sh close`. 창 200개를 닫고, 그 절반은 앞 창과 같은 주소로 만든다. 고치지 않은 우분투의 드라이버가 끊기는 것까지 본다.

<a id="f-196"></a>
### F-196. 데스크탑이 켜진 직후 작업 표시줄의 소리 아이콘이 음소거로 보인다: KDE 가 아직 소리 서버의 답을 읽지 않았다
- 증상: 출력은 `pocketop`, 음소거 아님, 100% 인데 아이콘에는 빨간 줄이 있다. 손대지 않아도 몇 초 뒤 소리 남으로 바뀐다. 두 판이 같다.
- 원인: KDE 의 음량 위젯은 출력을 모르는 동안 음소거 그림을 보인다. 소리 서버에는 바로 붙지만, 그때 plasmashell 의 주 스레드는 창의 첫 장이 다 그려지기를 기다리며 서 있어(Qt Quick 의 렌더 스레드) 이미 온 답을 읽지 못한다. 그리는 것이 느린 기계일수록 길다.
- 수치 (12-31, 진짜 Plasma 6.6 을 소프트웨어로 그리는 컨테이너): 소리 서버는 0.3초 안에 답한다. 음소거로 보이는 것은 PipeWire 에서 3.0~4.3초(일곱 번에 두 번은 보이지 않음), 지금 판의 pulseaudio 에서 3.1초와 3.9초. QEMU 에서는 `up` 뒤 37초에도 음소거였고 49초에는 소리 남이었다. 폰에서는 재지 않았다.
- 대처: 없다. KDE 의 위젯을 고쳐 싣거나 데스크탑을 그만큼 늦게 보여 줄 일은 아니다. 오래 남아 있으면 이것이 아니다: `pactl get-default-sink`, `pactl get-sink-mute pocketop` 을 본다. 처음의 값과, 사람이 음소거한 것이 다시 켜도 남는지는 `vm/session/sound/test` 의 `mute` 가 본다.
- 아니었던 것: PipeWire 가 실시간 권한을 포털에 묻다 기다리는 것. 데스크탑이 켜지는 동안의 CPU 부족.

<a id="f-204"></a>
### F-204. 까는 가운데 전원이 끊기면 가끔 이어 깔지 못한다: dpkg 가 믿지 않는 꾸러미와, 짝의 하나만 새 판인 꾸러미
- 증상: 다시 켜도 `error=packages` 로 끝나고, 몇 번을 켜도 같은 꾸러미에서 멈춘다. 뼈대와 데스크탑이 같은 스크립트(`pocketop-install`)라 둘 다 그렇다.
- 하나: `dpkg: error processing package … (--configure): package is in a very bad inconsistent state`. dpkg 는 꾸러미를 푸는 동안 `reinstreq` 를 적어 두고 다 풀면 지운다. 다 풀었다고 적은 뒤 지우기 전에 끊기면(`dpkg -l` 의 `iUR`) `dpkg --configure -a` 는 거절하고 apt 도 다시 풀지 않는다. 푸는 가운데 끊긴 것(`iHR`)은 apt 가 다시 푼다. 그래서 짧은 순간에만 걸린다.
- 둘: `E: Unmet dependencies. Try 'apt --fix-broken install' with no packages`. 바탕의 꾸러미를 새 판으로 바꾸다가 `gcc-16-base` 만 새것이고 `libgcc-s1` 은 옛것일 때 끊긴 것이다. 깔기 시작하고 1초 안이다. 이때 apt 는 `--fix-broken` 에 이름을 함께 주면 풀지 않고, 이름 없이 부르면 푼다.
- 대처: `reinstreq` 인 것은 다시 받아 그 위에 푼다. 지웠다 까는 길은 쓰지 않는다: libc6 도 이렇게 끊길 수 있다. 그다음 `apt-get check` 가 안 되면 이름 없는 `--fix-broken` 을 먼저 한다. 사람이 깐 것을 지우지 않게 `--no-remove` 를 준다.
- 깔린 판만 저장소에 없으면(사람이 더 새 판을 깔던 순간에 끊긴 것) 저장소의 판을 그 위에 푼다. 그러지 않으면 켤 때마다 같은 자리에서 막힌다.
- 저장소에 없는 것은 지우되 `--force-depends` 를 주지 않는다. 억지로 지우면 apt 가 기대는 것(zlib1g)까지 빠져 되살릴 수 없다. 0 바이트로 남은 `Packages` 목록이 그렇게 만든다: `apt-get update` 는 온전하다고 여기고 `--print-uris` 는 받을 곳이 없다고 답한다. 그래서 끊긴 적이 있으면 목록(`/var/lib/apt/lists`)부터 지우고 다시 받는다.
- apt 는 받아 둔 `.deb` 를 크기로만 본다. 크기가 같고 속이 상한 것은 몇 번을 해도 다시 받지 않으므로, 깔기 전에 해시를 견주어 틀린 것만 지운다.
- 진짜 까닭은 dpkg 에서는 오류의 다음 줄에, apt 에서는 앞의 줄에 있다. 앱에 넘기는 `detail` 에 그 줄까지 담는다.
- 시험: `vm/system/test/cut.sh`. 앞의 자리들을 일부러 만들고, 아무 순간에나 끊어도 본다.

<a id="f-206"></a>
### F-206. 깔다 끊긴 뒤 "데스크탑 받는 중" 에서 몇 분이고 멎는다: 우분투의 밖이 막힌 채인데 길을 알려 줄 쪽이 없다
- 증상 (2027-01-01 S26): 설치 가이드를 지나지 않고 `pocketop ubuntu desktop install` 로 깔다가 앱을 강제로 끄고 다시 하면 `6/7 · Downloading the desktop` 에서 12분 넘게 나아가지 않았다. 6분 뒤에야 `no network` 가 한 번 나왔다. 폰의 네트워크는 멀쩡했다.
- 원인: `nftables` 가 풀린 뒤의 부팅부터는 앱이 길을 말할 때까지 밖이 막힌다(`pocketop.net=held`). 말하는 쪽은 `PocketopService` 가 띄웠는데, 설치 가이드의 권한 단계 전에는 그 서비스를 띄우지 않는다: targetSdk 28 에서는 첫 알림 채널을 만드는 순간 안드로이드가 알림을 묻는다. 가이드의 그 단계를 지나자마자 `우분투가 밖으로 거는 길: direct` 가 찍히고 풀렸다.
- 대처: 길을 알려 주는 쪽을 알림을 쓰지 않는 `net/WayService` 로 떼고, 가상 머신을 쥔 `:vm` 이 켜져 있는 동안 묶는다(`vm/WayHold`). 무엇이 켰든 있고, 메인 프로세스가 죽어도 안드로이드가 다시 띄운다. 끊긴 설치를 스스로 잇는 것도 서비스를 기다리지 않는다 (`PocketopService.resumeCut`).
- 그래도 막혀 있으면 `pocketop-install` 이 apt 를 부르지 않고 기다리며 까닭을 알린다. 표에 `comment "held"` 가 있으면 앱이 아직 말하지 않은 것(`held`), 없으면 안드로이드가 앱을 막은 것(`blocked`)이다. 네트워크가 느리거나 끊긴 것(`network`)과 가려진다.
- 폰에서는 아직 보지 못했다.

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

## 없앤 확장에서 배운 것

확장 엔진과 테마는 0.6.0 에서 없앴다 ([ADR-0069](adr/0069-app-features-and-ubuntu-features.md)). KWin 과 apt 에 그대로 남는 사실만 적는다. 그때의 대처와 시험은 [v0.6.0 의 이 문서](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/FINDINGS.md#확장)에 있다.

<a id="f-173"></a>
### F-173. 다시 띄운 KWin 스크립트가 떠 있다고 나오는데 아무 일도 하지 않는다
- 원인: `Scripting.loadScript` 는 번호를 지금 떠 있는 스크립트의 수로 정한다. 가운데 것을 내리고 새로 띄우면 이미 쓰는 번호를 받아 D-Bus 의 자리(`/Scripting/Script<번호>`)에 오르지 못하고, 그 번호로 부른 `run` 은 남의 스크립트로 간다. `isScriptLoaded` 는 그래도 true 다. 게스트에는 `pocketop-menu` 가 늘 떠 있다.
- 내리기만 해도 다음에 띄우는 스크립트가 겹친 번호를 받는다. 다음 로그인까지 그렇다.
- 대처: 번호로 `run` 하지 않고 `Scripting.start` 를 부른다 (아직 돌지 않는 것을 모두 돌린다). 내리기만 할 때는 할 일 없는 스크립트를 하나 띄워 수를 맞춘다. 빈 파일은 KWin 이 치우므로 주석 한 줄을 넣는다.

<a id="f-167"></a>
### F-167. 데스크탑 없는 우분투에서 dbus 를 쓰는 패키지가 설치되지 않고, 그 뒤의 apt 도 모두 실패한다
- 원인: 상류의 훅이 `systemd-sysusers` 의 실행을 이름으로 가로채 아무것도 하지 않고 0 으로 끝낸다 (`hook/exec.c`). dbus 는 설치하며 이것으로 만든 `messagebus` 를 바로 다음에 쓴다. 데스크탑 팩은 계정을 들고 와서 드러나지 않았다.
- 대처: 훅이 게스트의 `/usr/local/lib/pocketop/sysusers` 를 대신 띄운다 (`tools/hook-build/pocketop/sysusers.c`). 진짜 `systemd-sysusers` 는 SELinux 처럼 폰에서만 막히는 것을 지나므로 쓰지 않는다.
- `systemd-tmpfiles`·`start-stop-daemon`·`mandb` 같은 것은 지금도 아무것도 하지 않고 0 으로 끝난다. 패키지 설치가 "없는 파일" 로 실패하면 여기부터 본다.
- 데스크탑보다 먼저 생긴 계정은 팩의 계정과 같은 번호를 받을 수 있다. 팩을 합칠 때(`desktop_pack.py`) 새로 더하는 쪽이 빈 번호를 받는다. 이미 겹쳐 깔린 우분투는 고치지 않는다.
- 패키지를 저절로 지우는 것을 만들 때의 함정:
  - `systemd-sysv` 에는 Protected 표시가 있어 apt 가 `--allow-remove-essential` 없이는 purge 전체를 거절한다.
  - 데스크탑 설치는 kwin 과 Mesa 를 hold 로 묶는다. apt 3 은 hold 된 패키지가 기대는 것을 하나만 지울 이름에 넣어도 전체를 100 으로 끝낸다 ("Reached two conflicting assignments").
  - 팩은 이미 있던 패키지를 제 것으로 적지 않는다. 그래서 팩에 든 이름을 합칠 때 따로 적는다 (`/var/lib/pocketop/desktop-pack-names`). 그것을 적지 않던 앱이 깐 데스크탑을 위해 rc7 의 목록을 `/usr/local/share/pocketop/desktop-pack.list` 로 싣는다: 팩을 바꿔도 고치지 않는다.
- 폰 없이 재현된다: 공식 base 를 풀고 훅과 게스트 파일을 얹어, 앱이 띄우는 방식(ld.so, `LD_PRELOAD`, `DDNATV_ROOT`, root 가 아닌 uid)으로 컨테이너에서 돌린다.
