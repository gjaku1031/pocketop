# 상류에서 가져온 것 (문라이트)

Pocketop 의 문라이트 수신부는 Artemis 코드를 복사해 쓴다 ([ADR-0016](../../docs/adr/0016-moonlight-embedded-artemis-apollo.md)).
이 폴더(`android/moonlight/`)는 Gradle 모듈 `:moonlight` 이고, `build.gradle`·`src/main/AndroidManifest.xml`·`src/main/jni/moonlight-core/CMakeLists.txt` 는 Pocketop 이 쓴 것이다.
Pocketop 쪽 코드(`io.github.gjaku1031.pocketop.moonlight`)는 `android/app/` 에 있다.

## 어디서 왔나

| 상류 저장소 | 브랜치 | 커밋 | 커밋 날짜 |
|---|---|---|---|
| [ClassicOldSong/moonlight-android](https://github.com/ClassicOldSong/moonlight-android) (Artemis) | `moonlight-noir` | `c5cf27f4dc822db0e863c4691e7a70c74bea977a` | 2026-09-09 |
| [moonlight-stream/moonlight-android](https://github.com/moonlight-stream/moonlight-android) (본가. 파일은 옮기지 않고 고침만 골라 옮긴다) | `master` | `ac389578b6f2bfca107f21e6756355f48f56d81b` (여기까지 살폈다. 옮긴 것과 옮기지 않은 것은 아래 "본가에서 골라 옮긴 것") | 2026-12-26 |
| [moonlight-stream/moonlight-common-c](https://github.com/moonlight-stream/moonlight-common-c) (본가) + 아래 갈래의 변경 | `master` | `97dd7dd7e84e733e4e8e618ccaef98a501f8e96c` | 2026-12-17 |
| [ClassicOldSong/moonlight-common-c](https://github.com/ClassicOldSong/moonlight-common-c) (Artemis 의 서브모듈, 본가의 갈래) | `master` | `c999436858471dfefa7617af3b7dc03ec1644ce4` (본가에 없는 것만) | 2025-09-01 |
| [cgutman/enet](https://github.com/cgutman/enet) (moonlight-common-c 의 서브모듈) | `moonlight` | `dc2b340ad5014bdda041b331a118410569475e04` | 2026-11-29 |
| [sleepybishop/nanors](https://github.com/sleepybishop/nanors) (moonlight-common-c 의 서브모듈, Reed-Solomon FEC) | — | `5438d0e7a3740edd3986b3d844a0988113bfa228` | 2026-11-25 |

가져온 날: moonlight-android 2026-11-27, enet·nanors 2026-12-05, moonlight-common-c 2026-12-20. 서브모듈은 쓰지 않고 파일을 복사했다 (CI 의 checkout·캐시가 단순해진다).

**moonlight-common-c 는 본가 master 를 바탕으로 Artemis 갈래의 변경 둘을 손으로 합친 것이다.** 갈래가 2025-09 에 멈춰 본가보다 100 커밋 넘게 뒤였다.
- 합친 것: `84af637` (서버 명령 `LiSendExecServerCmd`, 제어 채널 `CTRL_CHANNEL_SERVERCTL`, Apollo 제어 메시지 번호)와 `c999436` (`LiSendEmptyPayload`). 갈래에만 있는 나머지 넷은 본가를 합친 merge 다.
- 부딪친 곳: 본가가 없앤 `CTRL_CHANNEL_UTF8` 은 빼고 `CTRL_CHANNEL_SERVERCTL` 은 남겼다. 본가가 세대별 패킷 번호 표(`packetTypes[IDX_…]`)를 지워(`cd0f2f6`) 갈래의 번호는 `PTYPE_EXEC_SERVER_CMD`(0x3000)·`PTYPE_SET_CLIPBOARD`(0x3001)·`PTYPE_FILE_TRANSFER_NONCE_REQUEST`(0x3002) 상수로 옮겼다. 갈래가 부르던 `sendMessageAndForget` 은 `sendMessageEnet` 으로 바꿨다 (TCP 제어 스트림을 쓰던 옛 서버가 빠져 둘이 같은 일이다).
- 본가 `97dd7dd7` 부터 7.1.431 보다 옛 서버(GFE 의 옛 세대)는 받지 않는다.
- 로그 콜백은 `LiSetLoggingCallback` 이다 (본가 `ec96ea0`). `callbacks.c` 를 본가 moonlight-android `d335c81e` 와 같게 고쳤고 `MoonBridge.init` 에서 건다.
- 시각은 µs 이고(`receiveTimeUs`·`enqueueTimeUs`·`presentationTimeUs`) 시계는 라이브러리가 처음 잰 때부터의 `CLOCK_MONOTONIC_RAW` 다. JNI 다리와 Java 쪽을 본가 moonlight-android `0dc4c4fe` 를 따라 맞췄고, 시계를 옮기는 곳만 다르다 (아래 표의 `callbacks.c`).
- `Pairing.c`(페어링을 common-c 에서 하는 API, libexpat 이 든다)는 가져오지 않았다. 페어링은 Java `PairingManager` 가 한다. 본가 moonlight-android 처럼 옮길 때 함께 가져온다.

moonlight-android 의 다른 갈래에서 판정만 들여 다시 쓴 것 (파일을 옮기지 않았다. 그 갈래는 디코더를 여러 파일로 나눠 놓아 그대로 옮길 수 없다):

| 갈래 | 커밋 | 들인 것 | 여기 |
|---|---|---|---|
| [RamazanKara/nightjar](https://github.com/RamazanKara/nightjar) (GPL-3.0) | [`6c48bc70`](https://github.com/RamazanKara/nightjar/commit/6c48bc70d6ec171ce7efb4f24e4c725a67bc5044) (Nightjar #291, 2026-12-17) | 디코더가 입력만 받고 출력을 멈추면 키프레임을 일찍 요청하고, 되살아나면 나오지 않은 앞 프레임을 디코더 안의 수에서 뺀다. 문턱(마지막 출력 뒤 12장 넘게·0.25초 넘게, 입력 사이 0.1초 넘으면 다시 잼), 렌더 스레드가 빈 디코더를 보았어야 한다는 조건, 같은 출력 수에서 한 번만, 되살아난 출력이 넣은 프레임인지 확인하는 것은 그대로다 | 판정은 `android/app/.../moonlight/DecoderStall.java`, 디코더 쪽은 아래 "디코더에서 고친 것" 의 `PocketopStallWatch` |
| 같음 | [`2e5434b1a`](https://github.com/RamazanKara/nightjar/commit/2e5434b1a) (2026-11-01) | 밀린 소리가 여유를 넘은 채 남아 있으면 한 묶음을 빼고, 뺀 묶음에서 다음 묶음으로 겹쳐 잇는다 (`AudioBufferPolicy.DriftTrim`, `crossfade`) | `android/app/.../moonlight/AudioBacklog.java`. 상류 `AndroidAudioRenderer` 는 고치지 않고, 넘기기 앞에서 `StreamAudio` 가 부른다 |

Nightjar 와 다르게 한 것: 그 커밋이 바탕으로 둔 1초 감시(2초에 요청, 4초에 flush, 그 뒤 reset)는 우리 디코더에 없어 들이지 않았다 (요청한 키프레임까지 삼키면 전처럼 굳은 채다). 되살아난 뒤 정리는 Nightjar 에서는 스케줄러가 쓰는 디코더 깊이(`decoderDepthBase`)와 지연 기록을 고치지만, 우리에게는 그 둘이 없어 감시의 "디코더 안 장 수" 와 로그에 한다. 같은 커밋의 가상 디스플레이 커서 고침은 들이지 않았다.

소리(`2e5434b1a`)에서 다르게 한 것: Nightjar 는 2초 내내 남으면 빼지만 우리는 1분을 본다. 2초로는 가끔 늦는 망에서 출력이 비는 일이 크게 는다 (`AudioBacklogTest`). 여유는 AAudio 의 버퍼가 아니라 밀린 소리 가운데 남겨 둘 양이고, 출력이 비면 늘린다. 문턱을 넘겨 버린 자리도 겹쳐 잇는다. AAudio 출력과 그 다시 열기는 들이지 않았다.

본가에서 골라 옮긴 것 (`d335c81e` 뒤, 위 표의 커밋까지). 우리 쪽에서 다르게 한 것은 [docs/UPSTREAM.md](../../docs/UPSTREAM.md) 의 U-57 이기도 하다:

| 본가 커밋 | 들인 것 | 여기 |
|---|---|---|
| [`65abc3b8`](https://github.com/moonlight-stream/moonlight-android/commit/65abc3b8b0e9c13d1f4111a4664b3ebbf799d501) (2026-12-26) | HTTP 넘겨주기를 따라가지 않는다. Sunshine 과 Apollo 는 게임 포트(`src/nvhttp.cpp`)에서 넘겨주지 않는다: 넘겨주는 것은 웹 설정 화면(`src/confighttp.cpp`)뿐이고 앱은 거기 붙지 않는다 | `NvHTTP.java` |
| [`2566159a`](https://github.com/moonlight-stream/moonlight-android/commit/2566159a2eed8fbcb3ddeaf4c1be7d56a1efbef7) (2026-12-23) | 답을 16 MiB 까지만 읽는다. 본가의 `/pair` POST 길은 우리에게 없어, 읽는 곳 둘(`openHttpConnectionToString`, `getAppList`)에만 옮겼다. 넘으면 본가의 `IOException` 대신 그 아래의 `ReplyTooLargeException` 을 던진다: 클립보드가 커서 받지 않은 것을 로그가 말하게 | `NvHTTP.java` |
| [`fc6140a9`](https://github.com/moonlight-stream/moonlight-android/commit/fc6140a99b33fbffe3943731857356c35f15a26c) (2026-12-23) | `serverinfo` 의 답은 256 KiB 까지만 | `NvHTTP.java` |
| [`6f5349ae`](https://github.com/moonlight-stream/moonlight-android/commit/6f5349aeec7d46676852eeb7c7432eb40d21189d) (2026-12-23), [`4a0a76b0`](https://github.com/moonlight-stream/moonlight-android/commit/4a0a76b0674b391303ade5042ce786084df0d951) (2026-12-23), [`b24ed168`](https://github.com/moonlight-stream/moonlight-android/commit/b24ed16841d8ef2f1ab623711004bec6074ebd56) (2026-12-23) | 깨진 XML, 64겹 넘게 겹친 것, 뿌리가 `root` 가 아닌 것, 수가 아닌 포트·게임 번호·페어링 상태를 `XmlPullParserException` 으로 거절한다 (전에는 `NumberFormatException` 같은 것이 그대로 나왔다). 다르게 한 것: 이름이 없는 앱은 목록을 막지 않고 그대로 둔다. Artemis 의 칸(`UUID`, `IDX`)과 `getXmlArray` 에도 같은 검사를 한다 | `NvHTTP.java` |
| [`fe34100a`](https://github.com/moonlight-stream/moonlight-android/commit/fe34100a46dafa73376e1e0fb8e894e6e9e0855a) (2026-12-26) | PC 가 알려 준 `LocalIP`·`ExternalIP` 는 IP 글자일 때만 쓴다 (이름이면 DNS 를 묻게 된다). 버린 주소를 로그에 적지 않는 것만 다르다 | `NvHTTP.java`, `ComputerDetails.java` |
| [`0b098b30`](https://github.com/moonlight-stream/moonlight-android/commit/0b098b30dcbdbc5bf4d6069ee3dcd10d325222c0) (2026-12-26) | HTTP 요청 전체의 시간을 막는다 (붙기 3초나 5초 + 읽기 7초). 사람을 기다리는 pair·launch·resume·cancel 은 막지 않는다 | `NvHTTP.java` |
| [`bc862139`](https://github.com/moonlight-stream/moonlight-android/commit/bc862139dbba5b4dd3fe09f774d106a61d7b631b) (2026-12-26) | 머리 정보(VPS·SPS·PPS)가 디코더의 입력 버퍼에 들어가는지 보고 넣는다. H.264 를 baseline 으로 속이는 옛 디코더의 길(`replaySps`)은 우리 꼴이 달라 그대로다 | `MediaCodecDecoderRenderer.java` |
| [`3323ab8f`](https://github.com/moonlight-stream/moonlight-android/commit/3323ab8fa92ef7f10aff45f06ed67f1d2e930f37) (2026-12-26) | HDR 정보를 잠그고 읽고 쓴다 | `MediaCodecDecoderRenderer.java` |
| [`af56f637`](https://github.com/moonlight-stream/moonlight-android/commit/af56f6372d52969c55266c1bcb87ba93b89191d6) (2026-12-23), [`850b46c7`](https://github.com/moonlight-stream/moonlight-android/commit/850b46c76651fb27579c1b27e403ae8a03dc5960) (2026-12-23), [`0d255a94`](https://github.com/moonlight-stream/moonlight-android/commit/0d255a94328f4eca7b91b72f50479620be83b487) (2026-12-23), [`3946df1b`](https://github.com/moonlight-stream/moonlight-android/commit/3946df1bebf591626354e963325fa21fed473ffd) (2026-12-23) | JNI 다리: 뗀 스레드의 `JNIEnv` 를 다시 쓰지 않고, 예외를 든 채 자바를 부르지 않고, 버퍼를 못 만들면 그만두고, 새던 지역 참조를 지운다 | `callbacks.c` |

`ac389578` 까지의 나머지는 읽고 옮기지 않았다:

| 본가 커밋 | 까닭 |
|---|---|
| `957a3805`, `8bc365ae`, `36fbd430`, `3b21c0a2`, `004c3abf`, `4391c9ab`, `dfb6a1ca`, `4a73faff` (서버 신원) | PC 를 알아보는 길을 통째로 바꾸고 common-c 의 새 API(`Pairing.c`)가 있어야 한다. 페어링을 옮길 때 함께 본다. 우리는 페어링한 인증서와 꼭 같을 때만 HTTPS 를 잇는다 |
| `176b9604`, `32664c90`, `c3194e6e`, `c1836b55`, `f7175201` (키와 PIN 만들기를 common-c 로, 새 키는 RSA 4096) | 위와 같다. 키의 길이를 바꾸면 `pocketopDropPairing` 의 답 길이도 바꾼다 |
| `a4295e96` (SPS 고치기를 JCodec 에서 mini-sps-patcher 로) | 라이브러리를 바꾸는 일이라 따로 정한다 |
| `2edb79ef` (요청의 칸을 `HttpUrl.Builder` 로) | 우리가 넣는 값은 수와 16진수이고, PC 에서 온 앱의 UUID 는 그 PC 로만 돌아간다 |
| `10ce79fc` (okhttp 5) | 우리는 4.12.1 이다. 판을 올리는 일은 따로 본다 |
| 그 밖 (mDNS, `ComputerManagerService`, `ControllerHandler`, `PosterContentProvider`, 백업, CI, common-c 의 판) | 가져오지 않은 파일이거나 다른 줄에서 본다 |

위 표의 커밋 뒤로 옮겨 둔 파일이 바뀌었는지는 `tools/upstream/watch.py` 가 본다 (이 표에서 커밋을 읽는다). 따라잡는 차례는 아래 "상류를 따라잡을 때".

## 파일 대응

상류 경로는 moonlight-android 저장소 기준, 여기 경로는 `android/moonlight/` 기준. **고침**인 파일과 Artemis 갈래의 변경을 합친 common-c 파일 넷, `RtpAudioQueue.c` 는 첫 두 줄에 "Pocketop 이 고친 파일" 이라는 머리 주석이 있다 (GPL-3.0 5조). "상태"의 **그대로**는 상류와 바이트가 같다는 뜻이다 (줄 끝 CRLF 도 상류 그대로 — 고칠 때 줄 끝을 바꾸지 않는다).
고치기 전 원본은 가져온 커밋(`git log --diff-filter=A -- android/moonlight/LICENSE.txt`)에 있어, `git diff <그 커밋> -- android/moonlight/src` 로 Pocketop 이 고친 것만 볼 수 있다. common-c 는 그 뒤 본가로 바꿔 상류 변경도 섞인다: Pocketop 이 고친 곳은 `Pocketop:` 주석으로 찾는다.

### Java (`app/src/main/java/com/limelight/` → `src/main/java/com/limelight/`)

패키지 이름은 그대로 둔다: JNI 함수 이름(`Java_com_limelight_nvstream_jni_MoonBridge_*`)과 `callbacks.c` 의 `FindClass` 가 묶여 있다.

| 파일 (상류·여기 같은 상대 경로) | 상태 |
|---|---|
| `LimeLog.java` | 그대로 |
| `nvstream/NvConnection.java` | **고침**: `stop()` 이 연결 시작과 겹쳐도 맞게 끝나게 (`pocketopStopRequested`·`pocketopHoldsPermit`), 연결 스레드의 잡히지 않는 예외를 연결 실패로 (`pocketopRun`), `stop()` 이 진행 중인 launch·resume 요청을 끊게 (`pocketopHttp`), `startApp` 이 실행 중인 PC 세션이 없어 launch 하기로 한 것을 알리게 (`pocketopSetOnNoSession`, #142: Pocketop 이 PC 커서 기억을 지운다), 정한 망에 HTTP 와 네이티브 소켓을 묶게 (`pocketopSetNetwork`, #64) |
| `nvstream/StreamConfiguration.java`, `ConnectionContext.java`, `NvConnectionListener.java` | 그대로 |
| `nvstream/http/NvHTTP.java` | **고침**: `verbose` 끔(rikey 가 logcat 에 남지 않게), `DeviceUtils.getModel()` 을 그 자리에 풀어 씀, 진행 중인 요청 끊기 (`pocketopCancelAll`: pair·launch·resume·cancel 은 읽기 시간 제한이 없다), 소켓을 만드는 공장 바꾸기 (`pocketopSetSocketFactory`, #64), `unpair()` 가 예외를 던지지 않고 `/unpair` 가 없는 서버(Sunshine·Apollo)에서는 맺다 만 페어링을 `pocketopDropPairing()` 으로 버리게 함 (상류는 그 404 가 `PIN_WRONG` 을 가렸다), 넘겨주기를 따라가지 않고 답의 크기와 시간을 막고 깨진 답을 거절함 (위 "본가에서 골라 옮긴 것") |
| `nvstream/http/PairingManager.java` | **고침**: 페어링을 시작하기 전에 앞의 것을 버리게 한다 (`pocketopDropPairing`). 서버가 uniqueid 로 기억해, 남아 있으면 PIN 이 맞아도 거절한다 (Apollo [#1649](https://github.com/ClassicOldSong/Apollo/issues/1649), Sunshine 은 `c33f3b46` 에서 일부 고침) |
| `nvstream/http/ComputerDetails.java` | **고침**: 65535 를 넘는 포트를 거절한다 (위 "본가에서 골라 옮긴 것") |
| `nvstream/http/NvApp.java`, `HostHttpResponseException.java`, `LimelightCryptoProvider.java` | 그대로 |
| `nvstream/jni/MoonBridge.java`, `nvstream/av/video/VideoDecoderRenderer.java` | **고침** (#363): `submitDecodeUnit` 의 시각 인자를 `receiveTimeUs`·`enqueueTimeUs` 로 (본가 moonlight-android `0dc4c4fe` 와 같은 줄). `MoonBridge` 에 `pocketopSetNetwork` 를 더함 (#64), 통계를 읽는 `pocketopVideoCounters`·`pocketopAudioCounters` 를 더함 |
| `nvstream/av/audio/AudioRenderer.java` | 그대로 |
| `nvstream/input/ControllerPacket.java`, `KeyboardPacket.java`, `MouseButtonPacket.java` | 그대로 |
| `binding/input/KeyboardTranslator.java` | **고침** (안드로이드 키 → Windows 가상 키): 본가 moonlight-android 의 고침을 옮겼다. PrtSc 를 0x2C 로 (열린 PR [#1618](https://github.com/moonlight-stream/moonlight-android/pull/1618), 상류의 154 는 Java AWT 의 값), F13~F24·PRINT·SCREENSHOT (`8974dcda`), 제조사 키보드가 큰 키 번호를 알릴 때의 배열 넘침 (열린 PR [#1651](https://github.com/moonlight-stream/moonlight-android/pull/1651). 표 만들기와 찾기를 `pocketopQwertyTable`·`pocketopQwertyKeyCode` 로 떼어 시험한다). 숫자판 Enter(VK_RETURN)와 쉼표(VK_SEPARATOR)도 더했다 (본가 moonlight-android 에는 아직 없고 moonlight-qt·ios 와 같은 값). 한/영·한자 키, + 키의 Shift(본가 `b9c5eddd`, 본가는 `Game.java`), 숫자판 Enter 의 확장 키 표시(moonlight-qt [`c0f62ad6`](https://github.com/moonlight-stream/moonlight-qt/commit/c0f62ad6))는 Pocketop 쪽 `StreamKeys` 가 더한다 |
| `utils/KeyMapper.java` | 그대로 (#85: KeyboardTranslator 가 모르는 키를 리눅스 스캔코드로 찾는 표) |
| `binding/video/MediaCodecDecoderRenderer.java` | **고침** (아래 "디코더에서 고친 것") |
| `binding/video/MediaCodecHelper.java`, `VideoStats.java`, `CrashListener.java` | 그대로 |
| `binding/video/PerfOverlayListener.java` | **고침**: 1초 통계를 글(String) 대신 수(`PocketopPerf`)로 준다 (아래 "디코더에서 고친 것" 의 1초 통계 줄) |
| `binding/video/PocketopPerf.java` (상류에 없음) | Pocketop 이 씀: 1초 통계의 수를 담는 값 |
| `binding/crypto/AndroidCryptoProvider.java` | **고침**: 인증서·키를 `files/moonlight/` 에 |
| `binding/audio/AndroidAudioRenderer.java` | **고침** (#86): `track` 을 volatile 로, 만든 트랙을 내주는 `pocketopTrack()` — Pocketop 쪽 `StreamAudio` 가 메인 스레드에서 출력 장치(`setPreferredDevice`, 소리 페이지의 선택)를 바꾸고 underrun 을 읽는다. 상류는 장치를 고르지 않는다 (시스템 기본) |
| `utils/TrafficStatsHelper.java` | 그대로 |
| `preferences/PreferenceConfiguration.java` | **줄여 다시 씀**: 디코더와 KeyboardTranslator 가 읽는 필드(`forceQwerty` 는 상류 기본값대로 켬)·상수와 `getDefaultBitrate` 계산만 (상류는 1,000줄의 설정 UI·프로필) |

가져오지 않은 것 가운데 위 파일이 쓰던 것: `BuildConfig`, `R`(문자열 리소스), `utils/Stereo3DRenderer`, `utils/DeviceUtils`. 쓰던 자리는 `Pocketop:` 주석으로 표시했다.
상류에 알려 둘 만한 것(고치지 않고 피해 간다): `NvConnection.startApp` 은 이름만 든 `NvApp` 을 목록에서 찾아 놓고도 `launchNotRunningApp` 에서 처음의 빈 `NvApp`(ID 0, UUID 빈 값)으로 launch 한다. 상류 화면은 늘 ID 를 가진 `NvApp` 을 넘겨 드러나지 않는다. Pocketop 도 앱 목록에서 고른 `NvApp` 을 넘긴다 (`AndroidStreamEngine.pickApp`).
입력에서 가져오지 않고 Pocketop 이 쓴 것: 상류 `Game.java` 의 키·마우스 처리(잡기, 수식키, 단축키)와 `binding/input/capture/*`·`touch/*`·`evdev/*` — Pocketop 은 폰 Activity 의 포인터 캡처와 `KeyRoute` 를 쓴다 (`io.github.gjaku1031.pocketop.moonlight.StreamInput`).
소리에서 가져오지 않은 것: 상류 화면의 소리 설정(서라운드 5.1·7.1, 오디오 효과 `enableAudioFx`). Pocketop 은 스테레오만 요청하고 효과는 끈다 (`AndroidStreamEngine`·`StreamAudio`).
아직 가져오지 않은 것: `binding/input/ControllerHandler`(게임패드), mDNS·`ComputerManagerService`.

#### 디코더에서 고친 것 (`MediaCodecDecoderRenderer.java`)

| 고친 것 | 왜 |
|---|---|
| `pocketopSetRenderTarget(Surface, hz)` 와 `pocketopSurfaceLock`, `setup`·`start`·`stop`·`cleanup` 의 빈 디코더 처리 | 모니터 Surface 가 사라지거나 바뀌어도 연결은 둔 채 디코더만 내리고 다시 만든다. 상류는 연결째 끊는다 |
| `submitDecodeUnit` 을 감싸고 본문은 `pocketopSubmitDecodeUnit` 으로, 렌더 스레드 본문은 `pocketopRun` 으로 | 새 디코더는 IDR 부터 받게 하고, 디코더 예외가 프로세스를 죽이지 않게 한다 (상류는 충돌 보고를 위해 일부러 죽인다. Pocketop 에서는 세션이 같이 끊긴다) |
| 생성자가 `Activity` 대신 `Context` | 스트림은 Activity 보다 오래 사는 세션이 가진다 |
| 렌더 스레드의 화면 주사율을 `pocketopDisplayHz` 에서 | 그리는 곳은 기본 화면(폰, 48Hz)이 아니라 모니터 |
| 최저 지연 경로에서 `totalFramesRendered++` | 상류는 이 경로에서 그린 프레임을 세지 않는다 |
| `pocketopDecoderFailed` 가 복구 유형을 지우고 깨움, `pocketopSetRenderTarget` 이 잠그기 전에 `prepareForStop()` | 코덱 복구가 실패하면 잠금을 쥔 입력 스레드가 복구를 영영 기다려 Surface 교체(메인 스레드)가 멈췄다 |
| `handleDecoderException` 을 `codecRecoveryMonitor` 로 감싸고 본문은 `pocketopHandleDecoderException` 으로, `setHdrMode` 도 그 잠금 안에서 멈추지 않았을 때만 복구를 걺, `doCodecRecoveryIfRequired` 가 잠근 뒤와 기다리는 동안 `stopping` 을 봄, `prepareForStop` 이 모인 표시도 지움 | 상류는 `stopping` 을 본 뒤 잠그지 않고 복구를 건다. 그 사이에 멈추면 다른 스레드는 이미 나갔는데 복구가 걸려, 기다리는 스레드와 그것을 기다리는 메인 스레드가 영영 섰다. 고장과 고치는 방향은 Moonlight V+ [#1086](https://github.com/qiin2333/moonlight-vplus/pull/1086)(`476a6a37`)을 따랐다. 다르게 한 것: V+ 는 옛 디코더의 스레드를 기다리지 않고 새 디코더를 만들 수 있어 디코더마다 세대를 두지만, 우리는 옛 스레드가 모두 끝난 뒤에만 새로 만들어(`pocketopReleaseDecoder`) 세대를 두지 않았다. 시험은 앱의 `DecoderStopTest` |
| `stop()` 의 스레드 기다리기를 `pocketopStopThreads()` 로 떼고 Surface 잠금 안에서 `prepareForStop()` 을 한 번 더 부름, `pocketopStopped` | 연결이 맺어지다 실패해 `stop()` 이 온 순간에 Surface 가 새로 오면, 메인 스레드가 `stopping` 을 다시 내리고 새 스레드를 띄운다. `stop()` 은 끝나라는 말을 듣지 못한 그 스레드를 잠금을 쥔 채 기다려, 다음 Surface 소식에 메인 스레드도 섰다. `stop()` 이 온 뒤에는 새 Surface 에 디코더를 만들지 않는다 |
| `start()` 는 렌더 스레드가 이미 있으면 돌아감, `setup()`·`cleanup()` 의 예외를 밖으로 내보내지 않음 | setup 과 start 사이의 Surface 교체로 렌더 스레드가 둘 뜨던 것, JNI 다리가 예외를 든 채 이어 가던 것 |
| `hdrMetadataLock`, `putIntoNextInputBuffer()`·`putCsdIntoNextInputBuffer()` | 본가의 고침 둘 (위 "본가에서 골라 옮긴 것") |
| `pocketopSetOnFirstFrame()` | 디코더를 설정한 뒤 첫 장을 그린 시각을 로그로 남긴다 (연결·Surface 교체 지연 확인) |
| `doFrame` 을 감싸고 본문은 `pocketopDoFrame` 으로, `pocketopQueuedPts` | 균형 페이싱(#135, 지금은 견줘 볼 스위치)에서 코덱 복구 실패가 Choreographer 스레드의 잡히지 않은 예외로 프로세스를 죽이지 않게 하고, 줄에서 꺼내 보낸 프레임을 프레임 흐름 기록·첫 장 알림에 알린다 |
| `PocketopPacer`·`pocketopSetPacer()`, `pocketopPacedRelease()`, `PocketopVsync`, `pocketopBeatPeriodNs()`(박자 길이 읽기, 앱의 도는 주사율 재기도 쓴다 #275), 렌더 루프의 `pocketopRenderPacer` 갈래 둘, `startChoreographerThread()` 의 앞머리 | 자체 페이서 (Pocketop 의 기본, #151): 디코더가 내놓은 프레임을 상류의 페이싱 갈래(가장 새 것만 바로 / 줄에서 박자마다) 대신 Pocketop 이 정한 표시 시각표로 바로 보내고, 폰 박자(프레임 타임라인의 deadline·표시 시각)를 Pocketop 쪽 `FramePacer` 에 넘긴다. 박자 소식은 상류 doFrame 처럼 박자마다 코덱 복구에 참여하고(`doCodecRecoveryIfRequired(CR_FLAG_CHOREOGRAPHER)` — 이 스레드가 있으면 복구가 이 스레드를 기다린다), 복구 실패 예외는 `pocketopDecoderFailed` 로 받으며, `prepareForStop` 이 `removeVsyncCallback` 으로 뗀다. 페이서를 붙이지 않으면 상류 동작 그대로다 |
| 렌더 스레드 끝의 `WATCHDOG_C2_SLEEP` 블록을 지움 (#65) | 상류(갈래)는 "1.2초 동안 나온 것이 없으면 flush" 를 넣었는데, 루프 밖이라 스레드가 끝날 때만 돈다. 한 일이 없고 로그만 헷갈리게 했다 |
| `setup()` 이 1000 넘는 주사율을 fps 로 반올림 | 소수 주사율(59.951Hz)은 상류가 1000배 한 정수로 넘기는데, 상류 디코더는 그 수를 그대로 fps 로 쓴다 (Surface 에 59951Hz 를 바란다고 알림). 소수 주사율은 Apollo 에 적용은 되나 폰 박자 기준으로는 효과가 보이지 않아 모니터 시계 단계까지 둔다 (`TODO(#173)`). 효과가 없으면 이 고침도 뺀다 |
| `PocketopFrameTrace`·`pocketopSetFrameTrace()`, `pocketopFrameRendered(ptsUs)`, `pocketopPcFrameTimeMs()` | 프레임마다 디코더에 넣은 시각·화면으로 보낸 시각, 스트림 PC 가 찍은 시각과 보내기까지 쓴 시간을 Pocketop 쪽 프레임 흐름 기록에 넘긴다 (#135: 끊김이 PC·망·디코더 가운데 어디서 생기는지). 디코딩·표시 동작은 바꾸지 않는다 |
| 1초 통계에서 오버레이 글과 망 바이트를 빼고 수만 `PocketopPerf` 로 넘김 (`lastNetDataNum`·`minDecodeTimeFullLog`·`getMinDecoderLatencyFullLog()` 도 지움) | 이 자리는 디코더의 입력 스레드이고 Surface 잠금 안이다. 상류처럼 여기서 글을 만들고 `TrafficStats` 를 물으면 그동안 받은 프레임이 디코더에 늦게 들어간다 (F-33). 글과 망 바이트는 통계 스레드에서 `StreamPerf` 가 만든다 |
| `pocketopTotals()`, `pocketopLowLatencySummary()` | 저지연 키 적용 여부와 누적 손실을 로그로 봐야 한다 |
| `PocketopStallWatch`·`pocketopSetStallWatch()`, `pocketopFrameOut()`, `submitDecodeUnit` 의 멈춤 확인과 `pocketopStallGap`, `queueNextInputBuffer` 의 알림, 렌더 루프의 출력·빈 디코더 알림, `configureAndStartDecoder`·flush 뒤의 `reset()` | 디코더 멈춤 감시 (Nightjar `6c48bc70`, 위 "다른 갈래에서 들인 것"): 입력만 받고 출력이 멈추면 다음 P 프레임 대신 `DR_NEED_IDR` 로 키프레임을 요청하고, 그 IDR 까지 버려진 프레임은 망 손실로 세지 않는다 (새 디코더의 IDR 기다림과 같다). 감시를 붙이지 않으면 상류 동작 그대로다 |
| `pocketopFrameOut()` 의 앞부분과 `CR_STABLE_FRAMES_TO_RESET`·`pocketopFramesSinceRecovery`, `handleDecoderException` 이 `initialException` 을 한 번만 읽음 | 복구한 뒤 60장이 잘 나오면 복구 횟수를 처음부터 센다 (본가의 열린 PR [#1650](https://github.com/moonlight-stream/moonlight-android/pull/1650)): 상류는 연결 내내 쌓아 드문드문 난 오류도 열 번이면 영상을 포기한다. 본가 PR 과 다른 것: 최저 지연의 꺼내는 길에서도 센다 |
| `submitDecodeUnit` 의 시각 인자를 µs 로 (`receiveTimeUs`·`enqueueTimeUs`), 디코더 타임스탬프는 `enqueueTimeUs` 그대로 | common-c 가 µs 로 준다 (#363). 본가 moonlight-android 는 여기서 uptime 과의 차를 한 번 잡아 더하지만, Pocketop 은 `callbacks.c` 가 이미 System.nanoTime 의 시계로 옮겨 넘긴다 (자체 페이서·`frameAgeNs`·프레임 흐름 기록이 그 시계로 견준다) |

### 네이티브 (`app/src/main/jni/moonlight-core/` → `src/main/jni/moonlight-core/`)

| 상류 경로 | 여기 경로 | 상태 |
|---|---|---|
| (없음) | `pocketop_network.c` | Pocketop 이 씀 (#64): 스트림 소켓을 한 망에 묶는다. common-c·enet 의 `socket()` 을 링커의 `--wrap=socket` 으로 여기로 돌린다. 상류 파일은 고치지 않는다. 시험은 `src/test/native/pocketop_network_test.c` |
| `simplejni.c`, `minisdl.c`, `minisdl.h`, `controller_type.h`, `controller_list.h`, `usb_ids.h`, `Build.txt` | 같음 | 그대로 |
| `callbacks.c` | 같음 | **고침**: 본가의 JNI 굳히기 넷 (위 "본가에서 골라 옮긴 것"). 스트림 PC 가 프레임에 찍은 시각(`decodeUnit->presentationTimeUs` 를 ms 로)을 `PocketopPcFrameTimeMs` 에 두고 `MediaCodecDecoderRenderer.pocketopPcFrameTimeMs()` 로 읽게 한다 (프레임 흐름 기록. 상류는 이 값을 Java 로 넘기지 않는다). common-c 의 `receiveTimeUs`·`enqueueTimeUs` 를 `CLOCK_MONOTONIC`(System.nanoTime 의 시계) µs 로 옮겨 넘긴다 (`PocketopMonotonicUs`: 자체 페이서·프레임 흐름 기록이 System.nanoTime 과 견준다. 본가 moonlight-android 는 Java 에서 uptime 과의 차를 한 번만 잡는다). 로그 콜백을 `LiSetLoggingCallback` 으로 (본가 common-c `ec96ea0` 을 따라, 본가 moonlight-android `d335c81e` 와 같은 줄) |
| (없음) | `pocketop_stats.c` | Pocketop 이 씀 (#65): 키프레임 요청 수와 되살린 영상 패킷 수, 되살린 소리 패킷 수와 되살리지 못한 소리 블록 수를 Java 로 넘긴다 |
| `moonlight-common-c/src/*.c`, `*.h` (`RecorderCallbacks.c` 제외: `LC_DEBUG_RECORD_MODE` 전용, 상류 빌드 목록에도 없음. `Pairing.c` 제외: 위 "어디서 왔나") | 같음 | 본가 그대로. `ControlStream.c`·`Input.h`·`Limelight-internal.h`·`Limelight.h` 는 본가 + Artemis 갈래 변경. `ControlStream.c` 에는 Pocketop 이 키프레임 요청을 세는 `PocketopIdrFrameRequests` 세 줄을 더했다 (#65) (위 "어디서 왔나"). `RtpAudioQueue.c` 는 **고침**: 순서가 바뀌어 온 소리 패킷을 잃은 것으로 치지 않게 갈래 [alantian/moonlight-common-c](https://github.com/alantian/moonlight-common-c) (GPL-3.0) 의 [`5fd607d`](https://github.com/alantian/moonlight-common-c/commit/5fd607d)·[`a484026`](https://github.com/alantian/moonlight-common-c/commit/a484026) (2026-12-18)을 옮겼다. 본가는 기다리는 시간의 ms 를 µs 에 그대로 더해 30ms 를 10ms 로 줄여 썼다. 같은 갈래의 `aa3d0aa` (기다림 10 → 20ms)는 소리가 더 늦어져 뺐다. 본가가 같은 것을 고치면 본가 것으로 되돌린다. 시험은 `src/test/native/rtp_audio_queue_test.c` |
| `moonlight-common-c/nanors/rs.c`, `rs.h`, `LICENSE`, `nanors/deps/obl/oblas_common.*`, `oblas_lite.*`, `gf2_8_tables.h`, `gf2_8_affine_mat.h` | 같음 (본가 common-c 의 `nanors` 서브모듈 기준) | 그대로 (빌드하는 것만: 시험·벤치·16비트 변형은 뺐다). 본가가 지운 `reedsolomon/` 자리 |
| `moonlight-common-c/enet/*.c`, `enet/include/enet/*.h`, `enet/LICENSE` | 같음 | 그대로 |
| `moonlight-common-c/LICENSE.txt` | 같음 | 그대로 (본가) |
| `openssl/include/openssl/*.h`, `openssl/<ABI>/libssl.a`, `libcrypto.a` | `openssl/build.sh` | 가져오지 않음 (#9). 상류는 지원이 끝난 1.1.1q 를 미리 빌드해 두었다. Pocketop 은 3.5.10(LTS, 2030-04-08 까지)의 공식 소스를 받아 libcrypto 만 짓는다. common-c 는 AES-GCM·AES-CBC·난수만 쓰고 libssl 은 쓰지 않는다 |
| `libopus/include/*.h`, `libopus/arm64-v8a/libopus.a` | 같음 | 그대로 (미리 빌드된 opus 1.5.2, arm64-v8a 만) |
| `Android.mk`, `Application.mk`, `openssl/Android.mk`, `libopus/Android.mk` | `CMakeLists.txt` | Pocketop 이 CMake 로 다시 씀 (소스 목록·플래그는 상류 `Android.mk` 와 같게, OpenSSL 만 다르다. common-c 의 nanors 는 본가 moonlight-android 의 `Android.mk`(`0dc4c4fe`) 대로, `VideoFormats.c` 는 그 Android.mk(common-c `874ac95` 기준)에 없어 common-c `b4ee1ce` 에서 생긴 것을 Pocketop 이 더함) |

상류의 미리 빌드된 정적 라이브러리(여기서는 opus 만 쓴다)는 [cgutman/moonlight-mobile-deps](https://github.com/cgutman/moonlight-mobile-deps) 에서 만든 것이다 (`Build.txt`).

### 라이선스 파일

| 파일 | 출처 |
|---|---|
| `LICENSE.txt` | moonlight-android 의 `LICENSE.txt` (GPL-3.0) |
| `src/main/jni/moonlight-core/moonlight-common-c/LICENSE.txt` | moonlight-common-c (GPL-3.0) |
| `src/main/jni/moonlight-core/moonlight-common-c/enet/LICENSE` | enet (MIT) |
| `src/main/jni/moonlight-core/moonlight-common-c/nanors/LICENSE` | nanors (MIT) |
| `src/main/jni/moonlight-core/openssl/LICENSE.txt` | [openssl/openssl `openssl-3.5.10` 의 `LICENSE.txt`](https://github.com/openssl/openssl/blob/openssl-3.5.10/LICENSE.txt) (Apache-2.0) |
| `src/main/jni/moonlight-core/libopus/COPYING` | [xiph/opus `v1.5.2` 의 `COPYING`](https://github.com/xiph/opus/blob/v1.5.2/COPYING) (BSD 3-조항). 상류 저장소에는 없어 따로 받았다 |

앱 전체의 라이선스는 GPL-3.0 (저장소 맨 위 `LICENSE`·`NOTICE`). 남은 문제(문라이트 로고)는 [docs/third-party.md](../../docs/third-party.md) 에 있다.

## 상류를 따라잡을 때

1. 상류를 스크래치 폴더에 받는다: `git clone --recurse-submodules -b moonlight-noir https://github.com/ClassicOldSong/moonlight-android`.
   common-c 는 본가를 받고(`git clone --recurse-submodules https://github.com/moonlight-stream/moonlight-common-c`), Artemis 갈래를 remote 로 더해 그 master 를 합친 결과를 쓴다 (갈래에만 있는 변경이 살아 있게).
2. 위 표의 커밋과 새 커밋 사이를 본다: `git diff <표의 커밋>..HEAD -- <상류 경로>` (enet·nanors 는 common-c 의 서브모듈 안에서).
3. **그대로**인 파일은 덮어쓴다. **고침**인 파일은 상류 diff 를 손으로 옮긴다 — 고친 곳은 `Pocketop:` 주석으로 찾는다 (`grep -rn "Pocketop:" android/moonlight/src`).
4. 이 문서의 커밋·날짜·상태를 고친다.
