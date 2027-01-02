# 제3자 코드와 자산

Pocketop 에 들어 있거나 설치할 때 폰이 받는 남의 것의 목록이다. 짧은 고지는 [NOTICE](../NOTICE), 라이선스 원문은 파일 옆이나 [licenses/](../licenses/) 에 있다.
조사한 날: 2026-12-12, main `e36baba`. 셰이더와 미리 빌드한 것의 출처는 2026-12-13. 남의 것을 새로 들이거나 판을 바꾸면 이 표와 NOTICE 를 같이 고친다.

판정은 셋이다.

- **그대로**: 출처와 라이선스를 확인했고, 조건(고지·원문 넣기)을 지키면 실어도 된다.
- **뺄 후보**: 조건이 맞지 않거나 바꾸기로 한 것. 빼는 것은 메인테이너가 정한다. 아직 아무것도 빼지 않았다.
- **확인 필요**: 확인하지 못한 것이 남아 있다. 무엇이 남았는지 같이 적는다.

"확인" 은 파일 속 글을 읽었거나 상류 저장소·공식 릴리스와 해시를 견준 것만 말한다.

## 정할 것

### 뺄 후보

지금은 없다.

### 확인 필요

| 무엇 | 확인하지 못한 것 | 할 수 있는 일 |
|---|---|---|
| `libffi.so` | 판. 3.4.7 로 보인다 (Termux 패키지 `3.4.7-1`): 3.5.0 에서 생긴 함수가 없고, 경로가 Termux 의 것이고, 컴파일러 clang 19 로 Termux 가 지은 것은 그 판뿐이다. 그때의 패키지를 구하지 못해 바이트로는 견주지 못했다. 라이선스(MIT)는 판과 상관없이 같다 | 공식 소스 3.4.7 을 OpenSSL 처럼 CI 에서 짓는다. `libwayland-server.so` 도 같은 길로 (폰 확인이 필요하다) |

### 앱이 쓰지 않는 화면 효과

셰이더 15개는 모두 컴포지터 안에 있지만 앱에는 켜는 자리가 없다 (`WaylandCompositor` 의 `nativeSetUpscaler`·`nativeSetCas`·`nativeSetHdr`·`nativeSetDeband`·`nativeSetScreenEffects` 를 부르는 코드가 없다). 출처를 모두 찾았으므로 라이선스 때문에 뺄 것은 아니다. 상류와 같게 두려고 남긴다.

## 앱(APK)에 들어가는 것

### 글꼴

`android/app/src/main/assets/fonts/`. 아홉 개 모두 공식 릴리스의 파일과 sha256 이 같다 (고치지 않았다). 라이선스 원문은 같은 폴더에 있다.

| 파일 | 출처 | 라이선스 | 판정 |
|---|---|---|---|
| `OpenMonoNerd-*.ttf` (4) | [anomalyco/openmono](https://github.com/anomalyco/openmono) `v1.001`, `OpenMonoNerd-1.001.zip` | OFL-1.1 (`OFL-OpenMono.txt`). 덧붙은 아이콘 16묶음은 묶음마다 다르다: MIT·OFL-1.1·Apache-2.0·CC-BY-4.0·Unlicense·Bitstream Vera (`LICENSE-OpenMonoNerd-icons.txt` 에 표와 원문) | 그대로 |
| `D2Coding-Regular.ttf` | [naver/d2codingfont](https://github.com/naver/d2codingfont) `VER1.4.0` | OFL-1.1 (`OFL-D2Coding.txt`) | 그대로 |
| `Pretendard-*.otf` (2) | [orioncactus/pretendard](https://github.com/orioncactus/pretendard) `v1.3.9` | OFL-1.1 (`OFL-Pretendard.txt`) | 그대로 |
| `NotoSansSymbols-Regular.ttf` | [notofonts/symbols](https://github.com/notofonts/symbols) `NotoSansSymbols-v2.003` | OFL-1.1 (`OFL-NotoSansSymbols.txt`) | 그대로 |
| `NotoSansSymbols2-Regular.ttf` | 같은 저장소 `NotoSansSymbols2-v2.008` | 위와 같음 | 그대로 |

D2Coding 과 Pretendard 는 글꼴 이름을 예약해 두었다(Reserved Font Name). 글꼴을 고치거나 글자를 덜어 내면 이름을 바꿔야 한다.

### 아이콘·그림·색·소리

| 경로 | 출처 | 라이선스 | 판정 |
|---|---|---|---|
| `android/app/src/main/res/drawable/ic_launcher_*.xml` | 이 앱을 위해 만든 벡터 그림 | GPL-3.0 (우리 것) | 그대로 |
| `docs/images/` | 시험 폰에서 직접 찍은 화면. `play-protect-*` 에는 안드로이드의 경고 창이 보인다 | 우리 화면은 GPL-3.0 | 줄이고 잘랐다. APK 에 들지 않는다 |
| 타일·머리줄 아이콘 | 위 OpenMono Nerd 의 글리프 | 위와 같음 | 그대로 |
| `.../ui/Palette.java`, `.../settings/TermTheme.java` 의 색 값 | Catppuccin, Dracula, Solarized, Gruvbox | 넷 다 상류 저장소가 MIT (Gruvbox 는 README 에 MIT/X11) | 그대로 |

앱 안에 소리 파일과 배경 사진은 없다.

### 코드와 미리 빌드한 라이브러리

| 경로 | 출처 | 라이선스 | 판정 |
|---|---|---|---|
| `android/app/src/main/cpp/waylandcomp/` | DroidDeck. 바탕은 `2ce1563b5` (2026-11-26) 즈음의 main 이다 (그때 적어 두지 않아, 고치지 않은 파일과 바이트가 같은 상류 commit 으로 거꾸로 찾았다). 그 뒤 상류 고침을 손으로 옮겼다: `0f28cf1ab` (#2422, 프로토콜 오류 로그), `40d0e756c` (#4291, 지우기 생략), `b596b83bd` (#3378, 큐 우선순위), `ff3b746e6` (#3810, 쉬는 레이어 버퍼 놓기), `b328b13ac` (#4811, 밀린 클립보드 읽기를 끝까지 비우기), `ac27b583b` (#4789, 거절된 dma-buf 의 fd 를 두 번 닫지 않기). `ef7b956a6` (#3808, KGSL 우선순위)도 옮겼다가 상류가 `ff9b5312e` (#4787)로 되돌려 우리도 뺐다. 116개 가운데 14개는 "Pocketop 이 고친 파일" 이고, `src/vk_loader.c` 는 상류 `ff9b5312e` 와 바이트가 같다. `src/gpuload_busy.h`·`gpuload_ring.h` 는 상류의 `tools/gpuload/src/` 것. 옮긴 고침의 시험은 상류 `tools/tests/` 에서 옮겨 `android/app/src/test/native/waylandcomp/` 에 두었다 | GPL-3.0. `protocols/` 와 `generated/` 는 파일 머리의 MIT 계열 | 그대로 |
| `android/app/src/hook/java/com/droiddeck/` | DroidDeck, 고침 | GPL-3.0 | 그대로 |
| `.../pocketop/childlimit/ChildProcessLimit.java` | DroidDeck `31c9fed1c` 의 `core/PhantomProcessLimit.kt` 에서 명령과 판정을 Java 로 옮김 | GPL-3.0 | 그대로 |
| `.../pocketop/guest/GuestNames.java`, `GuestNameServer.java`, `GuestNameProtocol.java` | DroidDeck `4e33cc20e` 의 `runtime/GuestNameService.kt` (이름 찾기 소켓과 nscd 답)를 Java 로 옮기고 고침 (물음마다 기한, 스스로 다시 열기). `GuestNameLookups.java` 는 Pocketop 의 것 | GPL-3.0 | 그대로 |
| `.../pocketop/panel/WakeKeys.java`, `PanelPowerMain.java` | [OpalDesk](https://github.com/lengsukq/OpalDesk) `c1c397f1` 의 `DoubleTapWakeDetector`·`VolumeKeyWakeDetector` (두드림의 잣대), `IsolatedDisplayControl` (따로 띄우는 꼴)을 옮기고 고침 | MIT (`licenses/opaldesk.txt`) | 그대로 |
| `.../pocketop/panel/PanelPowerMain.java` | [scrcpy](https://github.com/Genymobile/scrcpy) `3d624f8b` 의 `DisplayControl`·`SurfaceControl` (화면 토큰을 얻고 전원을 바꾸는 길)을 옮기고 고침 | Apache-2.0 (`licenses/Apache-2.0.txt`) | 그대로 |
| `android/app/src/main/cpp/shaders/` | DroidDeck 을 거쳐 온 셰이더 15개 (상류 `d40c962b3` 과 같음). 원본과 처음 지은이는 아래 [셰이더](#셰이더) | GPL-3.0. 안에 MIT (AMD, NVIDIA, Winlator, SweetFX)와 BSD-3-Clause (Qualcomm) | 그대로 |
| `android/app/src/main/cpp/shaders/THIRD_PARTY_NOTICES.txt` | DroidDeck `e3ba2bc68` 의 것 그대로. 이 판부터 AMD CAS 고지가 있다. 글에 나오는 `cas_ffx.frag`·`nis3.frag`·`nis_luma.frag` 는 우리에게 없다 | — | 그대로 |
| `android/app/src/main/cpp/adrenotools/` | libadrenotools 와 linkernsbypass, DroidDeck 을 거쳐 옴. 53개 가운데 52개는 DroidDeck `d3a5cbd97` (KGSL 우선순위 훅 #3808 의 바로 앞)과 바이트가 같다. 그 훅은 상류가 #4787 로 되돌려 우리도 뺐다. `lib/linkernsbypass/android_linker_ns.cpp` 는 그보다 앞의 판이다 (상류 `bef26eb39` 의 안드로이드 9 고침을 받지 않았다) | BSD-2-Clause. `src/hook/kgsl.h` 는 GPL-2.0 WITH Linux-syscall-note, `tools/qtimapper-shim/ext/` 는 BSD-3-Clause·Apache-2.0 (앱에 빌드하지 않음) | 그대로 |
| `android/app/src/hook/jniLibs/arm64-v8a/libwayland-server.so`, `.../waylandcomp/prebuilt/` | Wayland **1.26.0**. The412Banner/Bannerlator `eb452874` 가 Termux 의 clang 21 로 API 30 용으로 지은 파일과 바이트가 같다. DroidDeck 을 거쳐 옴 | MIT (`licenses/wayland.txt`) | 그대로 |
| `android/app/src/hook/jniLibs/arm64-v8a/libffi.so` | libffi, 3.4.7 로 보인다. Bannerlator `88e2626e` 가 넣은 파일과 바이트가 같다. DroidDeck 을 거쳐 옴 | MIT (`licenses/libffi.txt`) | **확인 필요** (판) |
| `android/app/src/hook/assets/graphics_driver/turnip25.1.0/` | Mesa Turnip, K11MCH1/AdrenoToolsDrivers 의 릴리스 `v25.0.0_r8` (zip 안의 파일과 sha256 이 같다). 릴리스 글에 바탕이 Mesa `365cd04375baeb8c607c1a49e85e9a364e193a08` 이고 더한 패치가 없다고 적혀 있다. 빌드 옵션은 적혀 있지 않다. 폴더 이름의 25.1.0 은 상류의 틀린 이름이다. DroidDeck 을 거쳐 옴 | MIT (`licenses/mesa-MIT.txt`) | 그대로 |
| `.../pocketop/evdev/EvdevKeys.java` | AOSP `frameworks/base` 의 `data/keyboards/Generic.kl` (`android-13.0.0_r1`)에서 키 번호와 키 이름의 짝 183개를 표로 옮김. 입력 상주가 읽은 키를 안드로이드와 같은 키코드로 푼다 ([ADR-0037](adr/0037-input-read-in-shell.md)) | Apache-2.0 (`licenses/Apache-2.0.txt`) | 그대로 |
| `android/app/src/main/cpp/pocketopvt.cpp` | 화면 스냅샷 형식과 키 매핑을 [expo-libghostty](https://github.com/arcboxlabs/expo-libghostty) 를 참고해 다시 씀 | MIT (`licenses/expo-libghostty.txt`) | 그대로 |
| `android/third_party/ghostty-vt/` | [Ghostty](https://github.com/ghostty-org/ghostty) `vt-1.1.0` 그대로 ([UPSTREAM.md](../android/third_party/ghostty-vt/UPSTREAM.md)) | MIT (`LICENSE`). 안에 uucode `1fb73433` (MIT, 유니코드 자료는 Unicode-3.0, `licenses/uucode.txt`), Wuffs `7411f488` (Apache-2.0 또는 MIT, `licenses/wuffs.txt`), translate-c `02ff0c52` (MIT, `licenses/translate-c.txt`). 빌드할 때만 쓰는 aro `d0c8c4d9` 는 들어가지 않는다 | 그대로 |
| `android/moonlight/` | Artemis `c5cf27f4`, moonlight-common-c `97dd7dd7` ([UPSTREAM.md](../android/moonlight/UPSTREAM.md)). 가져온 커밋과 파일마다 견줘 고친 것이 그 문서의 표와 같다 | GPL-3.0 | 그대로 |
| `android/moonlight/` 의 `KeyboardTranslator.java`·`MediaCodecDecoderRenderer.java`, `.../pocketop/moonlight/StreamKeys.java` 의 일부 | [moonlight-android](https://github.com/moonlight-stream/moonlight-android) `8974dcda`·`b9c5eddd` 와 열린 PR #1618·#1650·#1651 의 고침을 옮김. 숫자판 Enter·쉼표의 값은 [moonlight-qt](https://github.com/moonlight-stream/moonlight-qt) `c0f62ad6` 을, 디코더 복구 중에 멈추는 차례는 [Moonlight V+](https://github.com/qiin2333/moonlight-vplus) `476a6a37` (#1086)을 따라 다시 씀 ([UPSTREAM.md](../android/moonlight/UPSTREAM.md)) | GPL-3.0 | 그대로 |
| `.../pocketop/moonlight/DecoderStall.java` | [Nightjar](https://github.com/RamazanKara/nightjar) `6c48bc70` 의 디코더 멈춤 판정(조건·문턱·되살아난 뒤 정리)을 따라 다시 씀 ([UPSTREAM.md](../android/moonlight/UPSTREAM.md)) | GPL-3.0 | 그대로 |
| `.../pocketop/moonlight/AudioBacklog.java` | [Nightjar](https://github.com/RamazanKara/nightjar) `2e5434b1a` 의 밀린 소리 다듬기와 겹쳐 잇기를 따라 다시 씀 ([UPSTREAM.md](../android/moonlight/UPSTREAM.md)) | GPL-3.0 | 그대로 |
| `.../moonlight-common-c/src/RtpAudioQueue.c` 의 일부 | 갈래 [alantian/moonlight-common-c](https://github.com/alantian/moonlight-common-c) `5fd607d`·`a484026` 의 고침을 옮김 ([UPSTREAM.md](../android/moonlight/UPSTREAM.md)) | GPL-3.0 | 그대로 |
| `.../moonlight-common-c/enet/`, `nanors/` | cgutman/enet `dc2b340a`, sleepybishop/nanors `5438d0e7` (바이트 같음) | MIT, MIT | 그대로 |
| `.../moonlight-core/libopus/` | Opus 1.5.2, Artemis 를 거쳐 옴 | BSD-3-Clause (`COPYING`) | 그대로 |
| `.../pocketop/input/KeyboardGlyphs.java` | [xkeyboard-config](https://gitlab.freedesktop.org/xkeyboard-config/xkeyboard-config) 2.46 의 배열 34개에서 자리마다 찍히는 글자만 뽑은 표. `tools/dev/keyboard-glyphs.py` 가 우분투 패키지 `xkb-data` 2.46-2 를 libxkbcommon 으로 풀어 만든다 (도구와 라이브러리는 앱에 들어가지 않는다) | 파일마다 MIT·X11 계열의 허용 라이선스 (`licenses/xkeyboard-config.txt`: 상류 `xkeyboard-config-2.46` 태그의 `COPYING` 과 바이트가 같다) | 그대로 |
| OpenSSL 3.5.10 (`.../moonlight-core/openssl/build.sh`) | 저장소에는 없다. 빌드할 때 [공식 릴리스](https://github.com/openssl/openssl/releases/tag/openssl-3.5.10)의 소스를 받아 sha256 을 확인하고 libcrypto 만 짓는다. 서명도 확인했다 (2026-12-12) | Apache-2.0 (`LICENSE.txt`) | 그대로 |
| adb 37.0.1 (`tools/adb-build/build.sh`, avf 판만) | 저장소에는 없다. 지을 때 [nmeum/android-tools](https://github.com/nmeum/android-tools) `37.0.1` (AOSP `android-17.0.0_r2` 의 adb 와 BoringSSL `825a42ab`, {fmt} 12)와 Protocol Buffers 3.21.12, Brotli 1.2.0, LZ4 1.10.0, Zstandard 1.5.7 의 공식 소스를 받아 sha256 을 확인하고 한 파일로 짓는다. 우리 고침은 `patches/android-host.patch` 와 USB 를 뺀 `stubs.cpp` ([ADR-0086](adr/0086-adb-inside-the-app.md)) | Apache-2.0 (adb, BoringSSL. `licenses/Apache-2.0.txt`), BSD-3-Clause·BSD-2-Clause(AOSP 의 `libcutils/sockets.cpp` 와 xxHash 도)·MIT (`licenses/adb.txt`) | 고침 |
| 리눅스 커널 6.12.124 (`vm/kernel/`, avf 판만) | 저장소에는 패치와 설정만 있다. 지을 때 [kernel.org](https://cdn.kernel.org/pub/linux/kernel/v6.x/) 의 소스를 받아 sha256 과 서명을 확인한다. 고침은 `patches/` 의 셋: 우리 것 둘 (공유 창, 장치에 쓰는 0) 과 상류의 커밋 `e21d451a82f3` 을 그대로 옮긴 것 하나 (9P 의 버퍼). 커널과 앱은 따로 도는 프로그램이고 앱은 이 파일을 가상 머신에 넘길 뿐이다. 대응하는 소스는 소스 묶음에 있다 (아래 "대응 소스") | GPL-2.0-only WITH Linux-syscall-note (`licenses/GPL-2.0.txt`) | 고침 |
| 모듈 `pocketop_swap.ko` (`vm/module/swap.c`, avf 판만) | 우리 코드. 앱의 GPL-3.0 코드를 넣지 않는다. 앱과 함께 쓰는 머리 파일은 `GPL-2.0-only OR MIT`, 앱 쪽 `vm/swap/swap_host.c` 는 MIT 다 | GPL-2.0-only | 우리 것 |
| 모듈 `pocketop_gpu.ko` (`vm/module/`, avf 판만) | 우리 코드. ioctl 의 뜻은 리눅스의 `drivers/gpu/drm/virtio` 를 따랐다. 앱의 GPL-3.0 코드를 넣지 않는다 | GPL-2.0-only | 우리 것 |
| v4l2loopback 0.15.4 (`vm/module/SOURCE`, avf 판만) | 저장소에는 없다. 지을 때 [umlaeute/v4l2loopback](https://github.com/umlaeute/v4l2loopback) `v0.15.4` 의 소스를 받아 sha256 을 확인하고 `vm/module/patches/` 를 얹어 짓는다. 대응하는 소스는 소스 묶음에 있다 | GPL-2.0-or-later (`licenses/GPL-2.0.txt`) | 고침 |
| virglrenderer `605ec0aa`, venus-protocol `ca19b635` (`vm/venus/`, avf 판만) | 저장소에는 패치 아홉(`patches/virglrenderer-*.patch`)만 있다. 지을 때 [virgl/virglrenderer](https://gitlab.freedesktop.org/virgl/virglrenderer) 와 [virgl/venus-protocol](https://gitlab.freedesktop.org/virgl/venus-protocol) 의 그 커밋을 받아 `libpocketop_venus.so` 에 묶는다 | MIT, 안에 든 xxHash 는 BSD-2-Clause, C11 스레드 흉내는 BSL-1.0 (`licenses/virglrenderer.txt`) | 고침 |
| Mesa 26.2.8 의 Venus 드라이버 (`vm/venus/SOURCE`, avf 판만) | 저장소에는 `vm/venus/patches/mesa-*.patch` 만 있다. 지을 때 [archive.mesa3d.org](https://archive.mesa3d.org/) 의 소스를 받아 sha256 을 확인하고 그것을 얹어 짓는다. 게스트에서 돈다 | MIT (`licenses/mesa-MIT.txt`) | 고침 |
| RADV-Xclipse 2.0.0 `27c7d7cb` (`vm/radv/`, avf 판만) | 저장소에는 패치 둘만 있다. 지을 때 [JimVulkan/radv-xclipse](https://github.com/JimVulkan/radv-xclipse) (삼성 Xclipse 에서 돌게 고친 Mesa 27.0.0-devel 의 RADV) 의 그 커밋과 libdrm 2.4.133, zlib 1.3.1 을 받아 `libvulkan_radeon.so` 를 짓는다. 고르면 앱의 `:gpu` 프로세스가 폰의 Vulkan 드라이버 대신 연다. 대응하는 소스는 소스 묶음에 있다 | MIT, 안에 든 것은 BSD-2-Clause·BSD-3-Clause·BSL-1.0·Zlib 등 (`licenses/radv-xclipse.txt`) | 고침 |
| 영상 해독의 드라이버 `pocketop_drv_video.so` 와 데몬 `libpocketopvideo.so` (`vm/video/`, avf 판만) | 저장소에는 패치와 짓는 스크립트만 있다. 지을 때 지금 판의 부품(아래 `video-decode-3`)과 같은 커밋의 Mesa([mesa-for-android-container](https://github.com/n2ray/mesa-for-android-container)), [xdesk](https://github.com/n2ray/xdesk) 의 고침, [termux-va](https://github.com/n2ray/termux-va) 를 받아 `tools/video-decode-build/patches/` 와 `vm/video/patches/` 를 얹는다. 데몬은 앱의 `:video` 프로세스가 열고, 드라이버는 initrd 에 담겨 게스트에서 돈다. 대응하는 소스는 소스 묶음에 있다 | GPL-3.0-or-later (다리·데몬), GPL-3.0 (xdesk 의 고침), Mesa 는 MIT 등 (`licenses/mesa-MIT.txt`) | 고침 |
| initrd 의 우분투 프로그램: busybox 1.37.0, e2fsprogs 1.47.2, gpgv 2.4.8, glibc 2.43 (정적으로 묶인 busybox 안의 것은 2.42), libgcrypt 1.12.0, libgpg-error 1.58, zlib 1.3.1, bzip2 1.0.8, util-linux 2.41.3 의 libblkid·libuuid, ubuntu-keyring (`vm/system/build.sh`, avf 판만) | 저장소에는 없다. 지을 때 `vm/Dockerfile` 의 우분투 26.04 이미지(digest 와 snapshot 날짜로 고정)에서 꺼내 고치지 않고 담는다. 게스트에서 돈다. 우분투의 소스 꾸러미는 `vm/system/sources.txt` 에 있고 소스 묶음에 든다. 담는 것과 목록이 다르면 `build.sh` 가 멈춘다 | GPL-2.0, GPL-3.0-or-later, LGPL-2.1-or-later, BSD 등 (`licenses/initrd.txt`, `licenses/LGPL-2.1.txt`) | 그대로 |
| OkHttp 4.12.0, Okio 3.6.0, Kotlin 표준 라이브러리, AndroidX Annotation 1.9.1 | Maven | Apache-2.0 | 그대로 |
| AndroidHiddenApiBypass 6.1 (avf 판만) | Maven `org.lsposed.hiddenapibypass:hiddenapibypass`, [LSPosed/AndroidHiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass). 가상 머신의 숨은 API 를 부르게 한다 (`vm/AvfHypervisor.java`) | Apache-2.0 (`licenses/Apache-2.0.txt`) | 그대로 |
| Bouncy Castle 1.87 | Maven | MIT 계열 (`licenses/bouncycastle.txt`) | 그대로 |
| JCodec 0.2.5 | Maven | BSD-2-Clause (`licenses/jcodec.txt`) | 그대로 |
| `android/gradle/wrapper/`, `gradlew*` | Gradle. 빌드 도구라 앱에 들어가지 않는다 | Apache-2.0 | 그대로 |
| `tools/debug/sound-test.sh` 가 받는 scrcpy 서버와 R8 | [Genymobile/scrcpy](https://github.com/Genymobile/scrcpy) `v5.1` 의 `scrcpy-server-v5.1`, Google Maven 의 `com.android.tools:r8:8.13.25` (sha256 고정). 시험 도구라 앱과 저장소에 들어가지 않고, 쓰는 컴퓨터가 받는다 | Apache-2.0, BSD-3-Clause | 그대로 |

### 셰이더

`android/app/src/main/cpp/shaders/` 의 `*_frag.h`·`upscale_vert.h` 는 컴파일된 SPIR-V 이고, 같은 폴더의 `.frag`·`.vert` 가 그 원본이다 (고치지 않음).
원본을 glslang 16.2.0 으로 컴파일하면 열다섯 개 모두 헤더와 낱말까지 같다 (2026-12-13). 명령: `glslangValidator -V <이름>.frag --vn <이름>_code -o <이름>_frag.h` (`upscale.vert` 는 `upscale_vert_code`, `upscale_vert.h`).

| 셰이더 | 원본을 가져온 곳 | 처음 지은이와 라이선스 |
|---|---|---|
| `fsr_easu`, `fsr_rcas` | Bannerlator `5f5a4a0b` | AMD FidelityFX FSR 1.0, MIT |
| `cas` | Bannerlator `4fecbc6c` | AMD FidelityFX CAS, MIT |
| `nis` | Bannerlator `194b7b98` | NVIDIA Image Scaling, MIT |
| `sgsr`, `sgsr_quality` | DroidDeck `e0296a117` | Qualcomm Snapdragon GSR, BSD-3-Clause |
| `fxaa`, `crt`, `color` | DroidDeck `e0296a117` (`color` 는 Bannerlator `a05106c5`) | Winlator 의 `FXAAEffect`·`CRTEffect`·`ColorEffect.java` 에서 온 것. 식이 같은 줄이 있고 그 뒤 고쳐졌다. 가져온 갈래의 `LICENSE` 는 MIT, © 2023 BrunoSX (`licenses/winlator.txt`). 지금의 [brunodev85/winlator-app](https://github.com/brunodev85/winlator-app) 은 LGPL-2.1 이다 |
| `toon`, `ntsc` | DroidDeck `e0296a117`, Bannerlator `5dfcdbf4` | [coffincolors/winlator](https://github.com/coffincolors/winlator) `66b60013` (2024-10-17)이 더한 `ToonEffect`·`NTSCCombinedEffect.java`. Bannerlator 의 것과 빈칸만 다르다. 그 저장소의 `LICENSE` 는 위와 같은 MIT |
| `hdr` | DroidDeck `e0296a117` | SweetFX 의 `FakeHDR.fx`, Christian Cann Schuldt Jensen (CeeJay.dk), MIT (`licenses/sweetfx.txt`). 상수와 표본 자리가 같다. 상류의 주석에는 적혀 있지 않다 |
| `deband`, `upscale` | DroidDeck `e0296a117` | 가져온 저장소 (GPL-3.0) |
| `smaa` | DroidDeck `d40c962b3` | 가져온 저장소 (GPL-3.0) |

Bannerlator 는 [The412Banner/Bannerlator](https://github.com/The412Banner/Bannerlator) 다. 위 커밋들의 `LICENSE` 는 MIT 이고 `a05106c5` 만 GPL-3.0 이다.

### 앱이 우분투에 넣는 것

| 경로 | 출처 | 라이선스 | 판정 |
|---|---|---|---|
| 훅 `libddnatv-hook.so` (`tools/hook-build/`) | 빌드할 때 DroidDeck `3fcbe686` (12-24 의 main) 의 `tools/nativeguest` 와 `tools/linuxfs/preload/` 의 `guest_dns.h`·`named_semaphores.h` 를 받아 `patches/` 와 `pocketop/*.c` 를 얹는다. `guest_dns.h` 는 `patches/pocketop-names.patch` 가 고친다 (기다리는 기한). `pocketop/rawsys.c` 는 [Cortex](https://github.com/ssfuisu/cortex) 1.30.8 (`6e9d740a`) 의 `app/src/main/cpp/hook/bun_syscalls.c` 를 옮겨 고친 것이다 (다른 곳은 그 파일 머리에). `patches/pocketop-gosys-upstream.patch` 는 Cortex 1.30.12 (`bd7a9fcc`) 의 `hook/go_programs.c` 가 코드를 두는 자리(데이터 세그먼트 뒤)를 DroidDeck 의 같은 파일에 옮긴 것이고, 그 파일 머리에 "Pocketop 이 고친 파일" 을 단다. 시험 대역 `test/go-far/far.S`·`far.ld` 는 Cortex `tests/go/far` 의 것이다 (고침: 머리 주석, 빌드 정보의 섹션과 노트, 코드의 크기를 고르는 `PAD`). `pocketop/uevent.c`·`webrtc.c` 는 DroidDeck `tools/linuxfs/preload/` 의 `udevmon.c`·`netif.c` (둘 다 WinNative 에서 옮긴 것, GPL-3.0)의 방식만 따랐고 코드는 옮기지 않았다. DroidDeck 의 훅이 Cortex 의 훅에서 갈라져 나왔다 | `tools/nativeguest` 와 Cortex 는 Apache-2.0. `guest_dns.h`·`named_semaphores.h` 는 저장소 전체의 GPL-3.0 이라 지은 라이브러리는 통째로 GPL-3.0 으로 본다 | 그대로 |
| `guest/libpocketopgpu/drm.c` | DroidDeck `tools/linuxfs/preload/drm.c` (바이트 같음). `pocketopgpu.c` 는 우리 것 | GPL-3.0 | 그대로 |
| `guest/rootfs/etc/droiddeck/` | DroidDeck `tools/ubuntu/proc/` (8개 모두 같음) | GPL-3.0 | 그대로 |
| `guest/rootfs/usr/local/bin/sudo`, `pkexec` | DroidDeck `tools/ubuntu/overlay-runtime/`, 고침 | GPL-3.0 | 그대로 |
| `guest/assets/linux/pocketop-desktop.sh` | DroidDeck 의 데스크탑 스크립트를 바탕으로 씀 | GPL-3.0 | 그대로 |
| `guest/rootfs/usr/local/share/pocketop/desktop-overlay/` | DroidDeck 팩의 설정 두 개에서 모양을 Breeze Dark 로 바꿈 | GPL-3.0 | 그대로 |
| 위젯·KWin 스크립트·그 밖의 `guest/` | 우리 것 | `metadata.json` 에 GPL-2.0-or-later, 나머지는 GPL-3.0 | 그대로 |
| `pocketop-relay` (`vm/relay/`, AVF 판) | 우리 것. 실행 파일에 [Go](https://go.dev) 1.27.5 의 런타임과 표준 라이브러리가 들어간다 | GPL-3.0, Go 는 BSD-3-Clause (`licenses/go.txt`) | 그대로 |

## 폰이 설치할 때 받는 것

저장소와 APK 에는 없다. 폰이 만든 곳에서 바로 받으므로 우리가 나눠 주는 것은 아니지만, 사용자 화면에 나오는 것이라 같이 적는다. 주소와 해시는 `GuestManifest.java` 에 있다 (Mesa deb 하나하나의 해시는 `pocketop-desktop-install`). DroidDeck 은 12-28 에 GitHub 에서 [GitLab](https://gitlab.com/droiddeck) 으로 옮겼다. 옛 PR 번호는 GitLab 의 merge request 번호와 같다.

| 무엇 | 출처 | 라이선스 | 판정 |
|---|---|---|---|
| Ubuntu base 26.04.1 과 apt 로 받는 패키지 | Canonical | 패키지마다 (`/usr/share/doc/*/copyright`) | 그대로 |
| 데스크탑 팩 `ubuntu-r1-rc9` | [droiddeck/DroidDeck-Components](https://gitlab.com/droiddeck/DroidDeck-Components) | 묶음은 GPL-3.0, 안의 패키지는 저마다 (아래) | 아래 표 |
| 고친 KWin 과 Mesa (`+droiddeck1`) | 같은 릴리스. KWin 은 팩에, Mesa 의 deb 는 런타임 묶음 `ubuntu-r1-rc9.tar.zst` 의 앞부분에 들어 있다. 소스는 우분투 소스 패키지와 DroidDeck `tools/ubuntu/patches/` | GPL-2.0-or-later, MIT 등 | 그대로 |
| 우리가 고쳐 지은 `libkwin6` 6.6.7 (`+droiddeck1+pocketop1`) | 이 저장소의 Release `kwin-6.6.7-1`. 우분투 소스 패키지 + 위의 DroidDeck 패치 + KDE 의 커밋 5b20548dcb8e. 짓는 법은 `tools/kwin-build/build.sh`, 대응 소스(`.dsc`·`.orig.tar.xz`·`.debian.tar.xz`)는 같은 Release ([ADR-0084](adr/0084-fixed-kwin-package.md)) | GPL-2.0-or-later 등 (`/usr/share/doc/libkwin6/copyright`) | 고침 |
| 영상 해독 부품 `video-decode-3` (VA-API 드라이버와 데몬) | 이 저장소의 Release `video-decode-3`. 우리가 고쳐 지은 것이다: Mesa [mesa-for-android-container](https://github.com/n2ray/mesa-for-android-container) `b84f02a4` + [xdesk](https://github.com/n2ray/xdesk) `722218a1` 의 `linux/hwvideo/mesa-patches` 33개, [termux-va](https://github.com/n2ray/termux-va) `faf10039`(원본은 [lfdevs](https://github.com/lfdevs/termux-va)). 짓는 법과 우리 고침은 `tools/video-decode-build/`, 대응 소스(`video-decode-source.tar.xz`)는 같은 Release ([ADR-0085](adr/0085-guest-video-decode.md)). 켠 사람만 받는다 | GPL-3.0-or-later (다리·데몬), GPL-3.0 (xdesk 의 고침), Mesa 는 MIT 등. zip 안 `LICENSES/`, `NOTICE` | 고침 |
| DD-Turnip v1.9.0 (새로 까는 폰. v1.8.0 이 깔린 폰은 그대로) | [droiddeck/Drivers](https://gitlab.com/droiddeck/Drivers) | GPL-3.0 과 Mesa 의 MIT 등 (zip 안 `LICENSES/`, `NOTICE`) | 그대로 |
| Hangover 11.16 과 FEX 2612.1 (데스크탑과 함께 까는 Wine) | Hangover 는 [AndreRH/hangover](https://github.com/AndreRH/hangover) 의 Release, FEX 는 Hangover 에 든 것 대신 [FEX 공식 PPA](https://launchpad.net/~fex-emu/+archive/ubuntu/fex) 의 `fex-emu-wine` deb 하나. 둘 다 sha256 고정 (`guest/rootfs/usr/local/sbin/pocketop-wine-install`). Hangover 는 폰에서 디버그 정보와 개발 파일만 빼고 다시 묶어 깐다. FEX 는 그대로. PPA 는 새 판이 오면 옛 deb 를 치우고 30일 뒤 지운다. 이 저장소의 Release 에는 올리지 않으므로, 그 뒤 PPA 에서 받지 못하면 Hangover 에 든 FEX 를 쓴다 | Wine·Hangover LGPL-2.1-or-later, FEX·Box64 MIT | 그대로 (우리가 싣지도 다시 나누지도 않음) |

### 데스크탑 팩의 자산

팩을 받아 sha256 을 확인하고, 파일마다 주인 패키지를 찾아 그 패키지의 저작권 글을 읽었다. rc9 의 패키지 1,989개 가운데 DroidDeck 런타임에 없던 것은 1,457개다. rc7 과는 이름이 열셋만 다르고(`adb`·`scrcpy` 와 그 라이브러리, `libllvm21` → `libllvm22`) 아래 표의 자산은 그대로다. 저작권 글이 패키지 폴더에 없는 것은 열 개인데, 여덟은 다른 패키지의 글을 가리키는 링크이고 남은 둘은 `droiddeck-desktop`(글은 `/usr/share/licenses/droiddeck-desktop/NOTICE`)과 `firefox` 다.
라이선스가 여럿인 패키지는 저작권 글에 나온 것을 간추렸다.

| 종류 | 경로 | 패키지 | 라이선스 | 판정 |
|---|---|---|---|---|
| 글꼴 | `usr/share/fonts/` | `fonts-noto-ui-core`, `fonts-noto-cjk`, `fonts-liberation`, `fonts-katex`, `fonts-ibm-plex` | OFL-1.1 (일부 파일 Apache-2.0·MIT) | 그대로 |
| | | `fonts-hack` | MIT 와 Bitstream Vera | 그대로 |
| | | `fonts-urw-base35` | AGPL-3 (글꼴 예외) | 그대로 |
| | | `fonts-liberation-sans-narrow` | GPL-2 (글꼴 예외) | 그대로 |
| | | `fonts-droid-fallback` | Apache-2.0 | 그대로 |
| | | `fonts-ubuntu` | Ubuntu Font Licence 1.0. 고친 글꼴은 이름을 바꿔야 한다. 데비안은 자유 라이선스로 보지 않는다 | 그대로 (고치지 않고 씀) |
| | | `xfonts-encodings`, `xfonts-utils` | 퍼블릭 도메인, X.Org 계열(허용) | 그대로 |
| 아이콘 | `usr/share/icons/` | `kf6-breeze-icon-theme`, `kde-style-oxygen-qt6`, `breeze-cursor-theme` | LGPL·GPL·CC0 | 그대로 |
| | `usr/share/icons/hicolor/`, `pixmaps/` | KDE 프로그램들 | 그 프로그램과 같음 | 그대로 |
| | `steam.svg`, `steamdeck-gaming-return.svg`, `distributor-logo-steamdeck.svg` | `droiddeck-desktop` (Papirus, Valve) | GPL-3.0, GPL-2.0-or-later. 남의 상표 그림이다 | 이미 풀지 않음 |
| 테마 | `usr/share/plasma/`, `themes/`, `color-schemes/` | `plasma-desktoptheme`, `plasma-workspace-data`, `breeze-gtk-theme`, `plasma-theme-oxygen`, `gnome-themes-extra-data`, `kubuntu-settings-desktop` | LGPL·GPL·CC0 등 | 그대로 |
| | Vapor 색·테마·모양 묶음·Konsole 프로필 | `droiddeck-desktop` (Valve steamdeck-kde-presets) | GPL-2.0-or-later, GPL-3.0 | 이미 풀지 않음 |
| 배경 | `usr/share/wallpapers/` | `breeze-wallpaper` | LGPL-3+ | 그대로 |
| | | `kubuntu-wallpapers` | CC-BY-SA-4.0 등 | 그대로 |
| | `wallpapers/DroidDeck/` | `droiddeck-desktop` | GPL-3.0-or-later | 풀지 않음. DroidDeck 로고가 든 그림이라 "관계없음" 과 어긋나 보인다 |
| | `usr/share/droiddeck/fastfetch/logo.txt` | `droiddeck-desktop` | GPL-3.0 | 풀지 않음. 같은 로고의 글자 그림 |
| 소리 | `usr/share/sounds/` | `ocean-sound-theme` | CC-BY-SA-4.0 | 그대로 |
| | | `oxygen-sounds` | LGPL-3.0-or-later | 그대로 |
| | | `sound-theme-freedesktop` | CC-BY-3.0·CC-BY-SA-3.0·GPL-2 | 그대로 |
| | | `sound-icons`, `alsa-utils`, `timgm6mb-soundfont` | GPL-2 계열 | 그대로 |
| 프로그램 | `firefox` | Mozilla 가 만든 패키지 | MPL-2.0 | 들이지 않는다 (결정 112: 팩에서 풀린 파일을 걷는다) |

풀지 않는 파일의 목록은 `DesktopPack.java` 의 `EXCLUDED` 다. 팩의 판을 올리면 이 표를 다시 확인한다.

## 대응 소스 (GPL-3.0 6조)

Release 마다 APK 옆에 `pocketop-<번호>-source.tar.gz` 를 붙인다. 그 APK 를 만든 커밋의 저장소에, 저장소에는 미리 빌드한 것만 있거나 빌드할 때 받는 것의 소스를 더한 것이다: OpenSSL, Opus, Ghostty 와 그 Zig 의존성, 게스트 훅(DroidDeck), Wayland, libffi, Mesa(Turnip), Java 라이브러리. 셰이더의 원본은 저장소에 있다.
만드는 것은 `tools/ci/source-bundle.sh`, 목록은 `tools/ci/source-bundle.txt` 다. 앱에 묶는 것의 판을 바꾸면 목록도 고친다.

avf 판의 묶음 `pocketop-avf-<번호>-source.tar.gz` 는 다르다. 훅 쪽의 것(DroidDeck 의 훅, Wayland, libffi, Turnip)이 앱에 없으므로 빼고, 다음을 더한다.

- `tools/ci/source-bundle-avf.txt` 의 것: adb 와 거기 묶는 라이브러리, AndroidHiddenApiBypass
- 묶음 안의 `vm/dl/`: 리눅스 커널, v4l2loopback, virglrenderer, venus-protocol, Mesa, RADV-Xclipse 와 거기 묶는 libdrm·zlib, 영상 해독의 Mesa·xdesk·termux-va, initrd 에 담는 우분투 프로그램의 소스 꾸러미. 패치와 설정과 짓는 스크립트는 저장소의 `vm/` 에 있다

짓는 도구(컴파일러가 든 우분투 이미지, NDK, Go)는 넣지 않는다. 낼 때마다 `tools/ci/source-rebuild-check.sh` 가 이 묶음만으로 커널, 모듈, 렌더러, RADV, 영상 해독, initrd 를 다시 지어 APK 에 담은 것과 바이트가 같은지 본다. 다르면 내지 않는다.

libffi 는 판이 추정이다 (위 "확인 필요").

## 고친 상류 파일

고친 상류 파일은 첫머리에 "Pocketop 이 고친 파일" 이라고 적는다 (GPL-3.0 5조). 줄마다 무엇을 고쳤는지는 문라이트는 [UPSTREAM.md](../android/moonlight/UPSTREAM.md), 나머지는 파일 안 `Pocketop:` 주석에 있다.
