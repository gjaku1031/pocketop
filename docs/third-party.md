# 제3자 코드와 자산

Pocketop 에 들어 있거나 설치할 때 폰이 받는 남의 것의 목록이다. 짧은 고지는 [NOTICE](../NOTICE), 라이선스 원문은 파일 옆이나 [licenses/](../licenses/) 에 있다.
조사한 날: 2026-12-12, 가상 머신에 드는 것은 그것을 들인 날. 남의 것을 새로 들이거나 판을 바꾸면 이 표와 NOTICE 를 같이 고친다.
옛 판(0.7.x 까지)의 APK 에만 들던 것(DroidDeck 의 컴포지터·셰이더·훅, libadrenotools, Wayland, libffi, Turnip)은 태그 `v0.7.1` 의 [이 글](https://github.com/gjaku1031/pocketop/blob/v0.7.1/docs/third-party.md)에 있다.

판정은 셋이다.

- **그대로**: 출처와 라이선스를 확인했고, 조건(고지·원문 넣기)을 지키면 실어도 된다.
- **뺄 후보**: 조건이 맞지 않거나 바꾸기로 한 것. 빼는 것은 메인테이너가 정한다. 아직 아무것도 빼지 않았다.
- **확인 필요**: 확인하지 못한 것이 남아 있다. 무엇이 남았는지 같이 적는다.

"확인" 은 파일 속 글을 읽었거나 상류 저장소·공식 릴리스와 해시를 견준 것만 말한다.

지금 "뺄 후보" 와 "확인 필요" 는 없다.

## 앱(APK)에 들어가는 것

### 글꼴

`android/app/src/main/assets/fonts/`. 여덟 개 모두 공식 릴리스의 파일과 sha256 이 같다 (고치지 않았다). 라이선스 원문은 같은 폴더에 있다.

| 파일 | 출처 | 라이선스 | 판정 |
|---|---|---|---|
| `OpenMonoNerd-*.ttf` (4) | [anomalyco/openmono](https://github.com/anomalyco/openmono) `v1.001`, `OpenMonoNerd-1.001.zip` | OFL-1.1 (`OFL-OpenMono.txt`). 덧붙은 아이콘 16묶음은 묶음마다 다르다: MIT·OFL-1.1·Apache-2.0·CC-BY-4.0·Unlicense·Bitstream Vera (`LICENSE-OpenMonoNerd-icons.txt` 에 표와 원문) | 그대로 |
| `Pretendard-*.otf` (2) | [orioncactus/pretendard](https://github.com/orioncactus/pretendard) `v1.3.9` | OFL-1.1 (`OFL-Pretendard.txt`) | 그대로 |
| `NotoSansSymbols-Regular.ttf` | [notofonts/symbols](https://github.com/notofonts/symbols) `NotoSansSymbols-v2.003` | OFL-1.1 (`OFL-NotoSansSymbols.txt`) | 그대로 |
| `NotoSansSymbols2-Regular.ttf` | 같은 저장소 `NotoSansSymbols2-v2.008` | 위와 같음 | 그대로 |

Pretendard 는 글꼴 이름을 예약해 두었다(Reserved Font Name). 글꼴을 고치거나 글자를 덜어 내면 이름을 바꿔야 한다.

### 아이콘·그림·색·소리

| 경로 | 출처 | 라이선스 | 판정 |
|---|---|---|---|
| `android/app/src/main/res/drawable/ic_launcher_*.xml` | 이 앱을 위해 만든 벡터 그림 | GPL-3.0 (우리 것) | 그대로 |
| `docs/images/` | 시험 폰에서 직접 찍은 화면. `play-protect-*` 에는 안드로이드의 경고 창이 보인다 | 우리 화면은 GPL-3.0 | 줄이고 잘랐다. APK 에 들지 않는다 |
| 타일·머리줄 아이콘 | 위 OpenMono Nerd 의 글리프 | 위와 같음 | 그대로 |
| `.../ui/Palette.java` 의 색 값 | Catppuccin | 상류 저장소가 MIT | 그대로 |

앱 안에 소리 파일과 배경 사진은 없다.

### 코드와 미리 빌드한 라이브러리

| 경로 | 출처 | 라이선스 | 판정 |
|---|---|---|---|
| `.../pocketop/childlimit/ChildProcessLimit.java` | DroidDeck `31c9fed1c` 의 `core/PhantomProcessLimit.kt` 에서 명령과 판정을 Java 로 옮김 | GPL-3.0 | 그대로 |
| `.../pocketop/panel/WakeKeys.java`, `PanelPowerMain.java` | [OpalDesk](https://github.com/lengsukq/OpalDesk) `c1c397f1` 의 `DoubleTapWakeDetector`·`VolumeKeyWakeDetector` (두드림의 잣대), `IsolatedDisplayControl` (따로 띄우는 꼴)을 옮기고 고침 | MIT (`licenses/opaldesk.txt`) | 그대로 |
| `.../pocketop/panel/PanelPowerMain.java` | [scrcpy](https://github.com/Genymobile/scrcpy) `3d624f8b` 의 `DisplayControl`·`SurfaceControl` (화면 토큰을 얻고 전원을 바꾸는 길)을 옮기고 고침 | Apache-2.0 (`licenses/Apache-2.0.txt`) | 그대로 |
| `.../pocketop/evdev/EvdevKeys.java` | AOSP `frameworks/base` 의 `data/keyboards/Generic.kl` (`android-13.0.0_r1`)에서 키 번호와 키 이름의 짝 183개를 표로 옮김. 입력 상주가 읽은 키를 안드로이드와 같은 키코드로 푼다 ([ADR-0037](adr/0037-input-read-in-shell.md)) | Apache-2.0 (`licenses/Apache-2.0.txt`) | 그대로 |
| `android/app/src/main/cpp/pocketopvt.cpp` | 화면 스냅샷 형식과 키 매핑을 [expo-libghostty](https://github.com/arcboxlabs/expo-libghostty) 를 참고해 다시 씀 | MIT (`licenses/expo-libghostty.txt`) | 그대로 |
| `android/third_party/ghostty-vt/` | [Ghostty](https://github.com/ghostty-org/ghostty) `vt-1.1.0` 그대로 ([UPSTREAM.md](../android/third_party/ghostty-vt/UPSTREAM.md)) | MIT (`LICENSE`). 안에 uucode `1fb73433` (MIT, 유니코드 자료는 Unicode-3.0, `licenses/uucode.txt`), Wuffs `7411f488` (Apache-2.0 또는 MIT, `licenses/wuffs.txt`), translate-c `02ff0c52` (MIT, `licenses/translate-c.txt`). 빌드할 때만 쓰는 aro `d0c8c4d9` 는 들어가지 않는다 | 그대로 |
| `android/moonlight/` | Artemis `c5cf27f4`, moonlight-common-c `97dd7dd7` ([UPSTREAM.md](../android/moonlight/UPSTREAM.md)). 가져온 커밋과 파일마다 견줘 고친 것이 그 문서의 표와 같다 | GPL-3.0 | 그대로 |
| `android/moonlight/` 의 `KeyboardTranslator.java`·`MediaCodecDecoderRenderer.java`·`NvHTTP.java`, `.../pocketop/moonlight/StreamKeys.java` 의 일부 | [moonlight-android](https://github.com/moonlight-stream/moonlight-android) `8974dcda`·`b9c5eddd`·`65abc3b8`·`2566159a`·`fc6140a9` 와 열린 PR #1618·#1650·#1651 의 고침을 옮김. 숫자판 Enter·쉼표의 값은 [moonlight-qt](https://github.com/moonlight-stream/moonlight-qt) `c0f62ad6` 을, 디코더 복구 중에 멈추는 차례는 [Moonlight V+](https://github.com/qiin2333/moonlight-vplus) `476a6a37` (#1086)을 따라 다시 씀 ([UPSTREAM.md](../android/moonlight/UPSTREAM.md)) | GPL-3.0 | 그대로 |
| `.../pocketop/moonlight/DecoderStall.java` | [Nightjar](https://github.com/RamazanKara/nightjar) `6c48bc70` 의 디코더 멈춤 판정(조건·문턱·되살아난 뒤 정리)을 따라 다시 씀 ([UPSTREAM.md](../android/moonlight/UPSTREAM.md)) | GPL-3.0 | 그대로 |
| `.../pocketop/moonlight/AudioBacklog.java` | [Nightjar](https://github.com/RamazanKara/nightjar) `2e5434b1a` 의 밀린 소리 다듬기와 겹쳐 잇기를 따라 다시 씀 ([UPSTREAM.md](../android/moonlight/UPSTREAM.md)) | GPL-3.0 | 그대로 |
| `.../moonlight-common-c/src/RtpAudioQueue.c` 의 일부 | 갈래 [alantian/moonlight-common-c](https://github.com/alantian/moonlight-common-c) `5fd607d`·`a484026` 의 고침을 옮김 ([UPSTREAM.md](../android/moonlight/UPSTREAM.md)) | GPL-3.0 | 그대로 |
| `.../moonlight-common-c/enet/`, `nanors/` | cgutman/enet `dc2b340a`, sleepybishop/nanors `5438d0e7` (바이트 같음) | MIT, MIT | 그대로 |
| `.../moonlight-core/libopus/` | Opus 1.5.2, Artemis 를 거쳐 옴 | BSD-3-Clause (`COPYING`) | 그대로 |
| `.../pocketop/input/KeyboardGlyphs.java` | [xkeyboard-config](https://gitlab.freedesktop.org/xkeyboard-config/xkeyboard-config) 2.46 의 배열 34개에서 자리마다 찍히는 글자만 뽑은 표. `tools/dev/keyboard-glyphs.py` 가 우분투 패키지 `xkb-data` 2.46-2 를 libxkbcommon 으로 풀어 만든다 (도구와 라이브러리는 앱에 들어가지 않는다) | 파일마다 MIT·X11 계열의 허용 라이선스 (`licenses/xkeyboard-config.txt`: 상류 `xkeyboard-config-2.46` 태그의 `COPYING` 과 바이트가 같다) | 그대로 |
| OpenSSL 3.5.10 (`.../moonlight-core/openssl/build.sh`) | 저장소에는 없다. 빌드할 때 [공식 릴리스](https://github.com/openssl/openssl/releases/tag/openssl-3.5.10)의 소스를 받아 sha256 을 확인하고 libcrypto 만 짓는다. 서명도 확인했다 (2026-12-12) | Apache-2.0 (`LICENSE.txt`) | 그대로 |
| adb 37.0.1 (`tools/adb-build/build.sh`) | 저장소에는 없다. 지을 때 [nmeum/android-tools](https://github.com/nmeum/android-tools) `37.0.1` (AOSP `android-17.0.0_r2` 의 adb 와 BoringSSL `825a42ab`, {fmt} 12)와 Protocol Buffers 3.21.12, Brotli 1.2.1, LZ4 1.10.0, Zstandard 1.5.7 의 공식 소스를 받아 sha256 을 확인하고 한 파일로 짓는다. 우리 고침은 `patches/android-host.patch` 와 USB 를 뺀 `stubs.cpp` ([ADR-0086](adr/0086-adb-inside-the-app.md)) | Apache-2.0 (adb, BoringSSL. `licenses/Apache-2.0.txt`), BSD-3-Clause·BSD-2-Clause(AOSP 의 `libcutils/sockets.cpp` 와 xxHash 도)·MIT (`licenses/adb.txt`) | 고침 |
| 리눅스 커널 6.12.124 (`vm/kernel/`) | 저장소에는 패치와 설정만 있다. 지을 때 [kernel.org](https://cdn.kernel.org/pub/linux/kernel/v6.x/) 의 소스를 받아 sha256 과 서명을 확인한다. 고침은 `patches/` 의 셋: 우리 것 둘 (공유 창, 장치에 쓰는 0) 과 상류의 커밋 `e21d451a82f3` 을 그대로 옮긴 것 하나 (9P 의 버퍼). 커널과 앱은 따로 도는 프로그램이고 앱은 이 파일을 가상 머신에 넘길 뿐이다. 대응하는 소스는 소스 묶음에 있다 (아래 "대응 소스") | GPL-2.0-only WITH Linux-syscall-note (`licenses/GPL-2.0.txt`) | 고침 |
| 모듈 `pocketop_swap.ko` (`vm/module/swap.c`) | 우리 코드. 앱의 GPL-3.0 코드를 넣지 않는다. 앱과 함께 쓰는 머리 파일은 `GPL-2.0-only OR MIT`, 앱 쪽 `vm/swap/swap_host.c` 는 MIT 다 | GPL-2.0-only | 우리 것 |
| 모듈 `pocketop_gpu.ko` (`vm/module/`) | 우리 코드. ioctl 의 뜻은 리눅스의 `drivers/gpu/drm/virtio` 를 따랐다. 앱의 GPL-3.0 코드를 넣지 않는다 | GPL-2.0-only | 우리 것 |
| v4l2loopback 0.15.4 (`vm/module/SOURCE`) | 저장소에는 없다. 지을 때 [umlaeute/v4l2loopback](https://github.com/umlaeute/v4l2loopback) `v0.15.4` 의 소스를 받아 sha256 을 확인하고 `vm/module/patches/` 를 얹어 짓는다. 대응하는 소스는 소스 묶음에 있다 | GPL-2.0-or-later (`licenses/GPL-2.0.txt`) | 고침 |
| virglrenderer `605ec0aa`, venus-protocol `ca19b635` (`vm/venus/`) | 저장소에는 패치 아홉(`patches/virglrenderer-*.patch`)만 있다. 지을 때 [virgl/virglrenderer](https://gitlab.freedesktop.org/virgl/virglrenderer) 와 [virgl/venus-protocol](https://gitlab.freedesktop.org/virgl/venus-protocol) 의 그 커밋을 받아 `libpocketop_venus.so` 에 묶는다 | MIT, 안에 든 xxHash 는 BSD-2-Clause, C11 스레드 흉내는 BSL-1.0 (`licenses/virglrenderer.txt`) | 고침 |
| Mesa 26.2.8 의 Venus 드라이버 (`vm/venus/SOURCE`) | 저장소에는 `vm/venus/patches/mesa-*.patch` 만 있다. 지을 때 [archive.mesa3d.org](https://archive.mesa3d.org/) 의 소스를 받아 sha256 을 확인하고 그것을 얹어 짓는다. 게스트에서 돈다 | MIT (`licenses/mesa-MIT.txt`) | 고침 |
| RADV-Xclipse 2.0.0 `27c7d7cb` (`vm/radv/`) | 저장소에는 패치 셋(`patches/`)만 있다. 지을 때 [JimVulkan/radv-xclipse](https://github.com/JimVulkan/radv-xclipse) (삼성 Xclipse 에서 돌게 고친 Mesa 27.0.0-devel 의 RADV) 의 그 커밋과 libdrm 2.4.133, zlib 1.3.1 을 받아 `libvulkan_radeon.so` 를 짓는다. 고르면 앱의 `:gpu` 프로세스가 폰의 Vulkan 드라이버 대신 연다. 대응하는 소스는 소스 묶음에 있다 | MIT, 안에 든 것은 BSD-2-Clause·BSD-3-Clause·BSL-1.0·Zlib 등 (`licenses/radv-xclipse.txt`) | 고침 |
| 영상 해독의 드라이버 `pocketop_drv_video.so` 와 데몬 `libpocketopvideo.so` (`vm/video/`) | 저장소에는 패치와 짓는 스크립트만 있다. 지을 때 Mesa [mesa-for-android-container](https://github.com/n2ray/mesa-for-android-container) `b84f02a4`, [xdesk](https://github.com/n2ray/xdesk) `722218a1` 의 `linux/hwvideo/mesa-patches` 33개, [termux-va](https://github.com/n2ray/termux-va) `faf10039`(원본은 [lfdevs](https://github.com/lfdevs/termux-va))를 받아 `tools/video-decode-build/patches/` 와 `vm/video/patches/` 를 얹는다. 데몬은 앱의 `:video` 프로세스가 열고, 드라이버는 initrd 에 담겨 게스트에서 돈다. 대응하는 소스는 소스 묶음에 있다 | GPL-3.0-or-later (다리·데몬), GPL-3.0 (xdesk 의 고침), Mesa 는 MIT 등 (`licenses/mesa-MIT.txt`) | 고침 |
| 커서 모션 블러의 KWin 효과 `pocketop_cursor_blur_<판>.so` (`vm/kwin/`) | 코드는 우리 것이다. KWin 의 코드를 옮기지 않았고, 우분투의 `kwin-dev` 머리 파일로 지어 게스트의 KWin 과 Qt 에 이어진다. initrd 에 담겨 게스트에서 돈다 | GPL-3.0 (KWin 은 GPL-2.0-or-later 등) | 없음 |
| initrd 의 우분투 프로그램: busybox 1.37.0, e2fsprogs 1.47.2, gpgv 2.4.8, glibc 2.43 (정적으로 묶인 busybox 안의 것은 2.42), libgcrypt 1.12.0, libgpg-error 1.58, zlib 1.3.1, bzip2 1.0.8, util-linux 2.41.3 의 libblkid·libuuid, ubuntu-keyring (`vm/system/build.sh`) | 저장소에는 없다. 지을 때 `vm/Dockerfile` 의 우분투 26.04 이미지(digest 와 snapshot 날짜로 고정)에서 꺼내 고치지 않고 담는다. 게스트에서 돈다. 우분투의 소스 꾸러미는 `vm/system/sources.txt` 에 있고 소스 묶음에 든다. 담는 것과 목록이 다르면 `build.sh` 가 멈춘다 | GPL-2.0, GPL-3.0-or-later, LGPL-2.1-or-later, BSD 등 (`licenses/initrd.txt`, `licenses/LGPL-2.1.txt`) | 그대로 |
| OkHttp 4.12.1, Okio 3.6.0, Kotlin 표준 라이브러리, AndroidX Annotation 1.9.1 | Maven | Apache-2.0 | 그대로 |
| AndroidHiddenApiBypass 6.1 | Maven `org.lsposed.hiddenapibypass:hiddenapibypass`, [LSPosed/AndroidHiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass). 가상 머신의 숨은 API 를 부르게 한다 (`vm/AvfHypervisor.java`) | Apache-2.0 (`licenses/Apache-2.0.txt`) | 그대로 |
| Bouncy Castle 1.87 | Maven | MIT 계열 (`licenses/bouncycastle.txt`) | 그대로 |
| JCodec 0.2.5 | Maven | BSD-2-Clause (`licenses/jcodec.txt`) | 그대로 |
| `android/gradle/wrapper/`, `gradlew*` | Gradle. 빌드 도구라 앱에 들어가지 않는다 | Apache-2.0 | 그대로 |
| `tools/debug/sound-test.sh` 가 받는 scrcpy 서버와 R8 | [Genymobile/scrcpy](https://github.com/Genymobile/scrcpy) `v5.1` 의 `scrcpy-server-v5.1`, Google Maven 의 `com.android.tools:r8:8.13.25` (sha256 고정). 시험 도구라 앱과 저장소에 들어가지 않고, 쓰는 컴퓨터가 받는다 | Apache-2.0, BSD-3-Clause | 그대로 |

### 앱이 우분투에 넣는 것

가상 머신이 켜질 때 initrd 에서 우분투로 가는 것이다. 모듈, Venus 드라이버, 영상 해독의 드라이버는 위 표에 있다.

| 경로 | 출처 | 라이선스 | 판정 |
|---|---|---|---|
| `pocketop-relay` (`vm/relay/`) | 우리 것. 실행 파일에 [Go](https://go.dev) 1.27.5 의 런타임과 표준 라이브러리가 들어간다 | GPL-3.0, Go 는 BSD-3-Clause (`licenses/go.txt`) | 그대로 |
| `guest/assets/linux/pocketop-ime` | 우리 것. 구조는 DroidDeck 의 `droiddeck-ime` 을 따랐다 | GPL-3.0 | 그대로 |
| KWin 스크립트 `pocketop-menu`, `guest/` 와 `vm/session/`·`vm/system/` 의 나머지 | 우리 것 | `metadata.json` 에 GPL-2.0-or-later, 나머지는 GPL-3.0 | 그대로 |

## 폰이 설치할 때 받는 것

저장소와 APK 에는 없다. 가상 머신의 우분투가 만든 곳에서 바로 받으므로 우리가 나눠 주는 것은 아니지만, 사용자 화면에 나오는 것이라 같이 적는다. 주소와 해시는 `vm/system/SOURCE`, 까는 꾸러미의 이름은 `vm/system/packages/` 와 `vm/session/*/packages/` 에 있다.

| 무엇 | 출처 | 라이선스 | 판정 |
|---|---|---|---|
| Ubuntu base 26.04.1 과 apt 로 받는 패키지 (KDE Plasma 포함) | Canonical | 패키지마다 (우분투의 `/usr/share/doc/*/copyright`) | 그대로 |

## 대응 소스 (GPL-3.0 6조)

Release 마다 APK 옆에 `pocketop-avf-<번호>-source.tar.gz` 를 붙인다. 그 APK 를 만든 커밋의 저장소에, 저장소에는 미리 빌드한 것만 있거나 빌드할 때 받는 것의 소스를 더한 것이다.

- `tools/ci/source-bundle.txt` 의 것: Opus, Ghostty 와 그 Zig 의존성, Java 라이브러리. OpenSSL 은 빌드 스크립트의 값 그대로 받는다
- `tools/ci/source-bundle-avf.txt` 의 것: adb 와 거기 묶는 라이브러리, AndroidHiddenApiBypass
- 묶음 안의 `vm/dl/`: 리눅스 커널, v4l2loopback, virglrenderer, venus-protocol, Mesa, RADV-Xclipse 와 거기 묶는 libdrm·zlib, 영상 해독의 Mesa·xdesk·termux-va, initrd 에 담는 우분투 프로그램의 소스 꾸러미. 패치와 설정과 짓는 스크립트는 저장소의 `vm/` 에 있다

만드는 것은 `tools/ci/source-bundle.sh` 다. 앱에 묶는 것의 판을 바꾸면 목록도 고친다.

짓는 도구(컴파일러가 든 우분투 이미지, NDK, Go)는 넣지 않는다. 낼 때마다 `tools/ci/source-rebuild-check.sh` 가 이 묶음만으로 커널, 모듈, 렌더러, RADV, 영상 해독, initrd 를 다시 지어 APK 에 담은 것과 바이트가 같은지 본다. 다르면 내지 않는다.

## 고친 상류 파일

고친 상류 파일은 첫머리에 "Pocketop 이 고친 파일" 이라고 적는다 (GPL-3.0 5조). 줄마다 무엇을 고쳤는지는 문라이트는 [UPSTREAM.md](../android/moonlight/UPSTREAM.md), 나머지는 파일 안 `Pocketop:` 주석에 있다.
