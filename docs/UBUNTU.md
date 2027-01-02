# 우분투에서 각자 하는 것

Pocketop 은 데스크탑, Wine, 알림, 폰 화면만 맡는다 ([ADR-0069](adr/0069-app-features-and-ubuntu-features.md)). 브라우저 같은 프로그램과 꾸미기는 쓰는 사람이 우분투에서 한다. 이 글은 그때 Pocketop 의 우분투라서 알아야 하는 것만 적는다. 앱은 여기 나오는 프로그램의 이름을 모르고, 이 파일들을 놓지도 지우지도 않는다.

## 우분투는 root 로 돈다

게스트의 사용자는 root 하나다. 그래서 Chromium 계열 브라우저(Chrome, Chromium, Brave, Edge 등)와 Electron 앱(VS Code 등)은 샌드박스 없이만 뜬다: 실행 줄에 `--no-sandbox` 가 있어야 하고, 없으면 "Running as root without --no-sandbox is not supported" 로 끝난다.

### Chrome 의 '지원되지 않는 명령줄 플래그 --no-sandbox' 경고 줄

Chromium 계열은 `--no-sandbox` 로 뜨면 창 위에 지원되지 않는 명령줄 플래그(`--no-sandbox`)라 안정성과 보안에 문제가 생긴다는 경고 줄을 띄운다. Electron 앱에는 이 줄이 없다. 끄는 길은 둘이다.

1. **실행 줄에 `--test-type` 을 더한다.** 그 실행 줄로 띄운 창에만 듣는다. 예: 홈의 실행 항목 `~/.local/share/applications/google-chrome.desktop` 의 `Exec=` 줄마다 `--no-sandbox --test-type`. 패키지의 항목(`/usr/share/applications/`)을 홈에 베껴 고치면 홈의 것이 이긴다.
2. **브라우저의 관리 정책으로 끈다.** 어느 길로 띄워도 듣는다. 정책 `CommandLineFlagSecurityWarningsEnabled` 를 `false` 로 둔다. 정책이 하나라도 있으면 브라우저 메뉴에 "조직에서 관리" 표시가 나온다.

   ```bash
   # Chrome (정책 폴더는 브라우저마다 다르다: Chromium 은 /etc/chromium/policies/managed, Brave 는 /etc/brave/policies/managed)
   mkdir -p /etc/opt/chrome/policies/managed
   printf '{"CommandLineFlagSecurityWarningsEnabled": false}\n' > /etc/opt/chrome/policies/managed/flag-warning.json
   # 되돌리기
   rm /etc/opt/chrome/policies/managed/flag-warning.json
   ```

   브라우저를 모두 닫았다가 다시 열어야 듣는다 (`chrome://policy` 에 보이면 된 것이다). Chrome 에서 이 길로 경고 줄이 사라지는 것을 실기에서 확인했다 (12-20).

## snap 은 돌지 않는다

게스트에는 systemd 가 없다. 우분투는 chroot 도 proot 도 없이 앱 안의 보통 프로세스로 돌고, 경로는 훅이 바꿔 준다 ([ADR-0003](adr/0003-proot-free-guest.md)). snap 은 snapd 데몬(systemd 로 뜬다)과 squashfs 묶음 붙이기가 있어야 해서 게스트에서 돌지 않는다. 그래서 데스크탑을 깔 때 snapd 를 빼고 다시 들어오지 않게 apt 에 막아 둔다 (결정 104, `removed_apps.py`).

- 우분투의 `firefox`·`chromium-browser` 같은 꾸러미는 snap 으로 옮겨 가는 빈 꾸러미라 깔리지 않는다. 만든 곳의 apt 저장소나 `.deb` 로 깐다 (예: Google 의 Chrome `.deb`, Mozilla 의 apt 저장소).
- Flatpak 은 따로 확인하지 않았다.

## AppImage 열기

내려받은 `.AppImage` 를 파일 관리자(Dolphin)에서 두 번 누르면 실행할지 묻고 연다. 실행 권한을 켜거나 FUSE 를 깔 필요가 없다 ([ADR-0077](adr/0077-appimage-unpacked-once.md)).

- **arm64(aarch64)용** 을 받는다. x86_64 용과 오래된 1형은 이유를 말하고 열지 않는다.
- '메뉴에 넣고 실행' 을 고르면 KDE 메뉴에 들어온다. 새 버전을 같은 이름으로 덮어 받았으면 그 파일을 열어 다시 '메뉴에 넣고 실행' 을 고르면 메뉴의 것이 새 버전으로 바뀐다. '실행' 만 고르면 메뉴의 것은 그대로다. 프로그램 안의 스스로 업데이트는 되지 않는다.
- 메뉴에서 빼기: 메뉴 항목의 오른쪽 단추 › '메뉴에서 제거', 또는 `pocketop appimage list` 로 id 를 보고 `pocketop appimage remove <id>`. AppImage 파일과 프로그램의 설정은 남는다. AppImage 파일을 이미 지웠으면 푼 것이 유일한 사본이다: 창이 그렇다고 말하고, 명령은 폰에서 허용을 받는다.
- 터미널에서 `./프로그램.AppImage` 로 바로 돌리는 것은 되지 않는다. `xdg-open 프로그램.AppImage` 나 `pocketop appimage open ~/Downloads/프로그램.AppImage` 로 연다.
- 뜨자마자 끝났다는 창이 나오면 창에 적힌 명령(`/usr/local/bin/pocketop-appimage run <id>`)을 터미널에서 돌려 이유를 본다. 게스트는 root 라 Chromium·Electron 계열은 `--no-sandbox` 가 있어야 한다: 메뉴 항목의 `Exec=` 줄에서 id 바로 뒤에 적으면 프로그램에 넘어간다.
- 푼 것은 `~/.local/share/pocketop/appimages` 에 있다.

## 영상 해독

우분투의 프로그램은 영상을 CPU 로 푼다. 설정 › 우분투 › '우분투 영상 하드웨어 해독' 을 켜면 폰의 해독 칩으로 풀 수 있다 ([ADR-0085](adr/0085-guest-video-decode.md)). 기본은 꺼져 있고, 확인한 폰(지금은 갤럭시 S24 Ultra SM-S928N)에서만 켜진다. avf 판은 하드웨어 해독기가 있는 폰이면 켤 수 있고, 아래의 색과 주의는 두 판이 같다 ([ADR-0087](adr/0087-vm-video-decode.md)). 데스크톱을 다시 열 때부터 듣는다. 명령으로는 `pocketop settings set videoDecode on`, 지금 상태는 `pocketop video-decode status`.

Chrome 계열 브라우저는 따로 할 일이 없다. 실행 옵션 없이 해독 칩을 쓰고, 색은 드라이버가 맞춘다 ([F-183](FINDINGS.md#f-183)).

- 색이 틀릴 수 있는 것: H.264 와 HEVC 는 드라이버가 영상의 색 표시를 볼 수 없어 세로 720줄 이상이면 BT.709 제한 범위로 본다. 그래서 720줄 이상인데 BT.601 이거나 전범위(full range)인 영상, 720줄이 안 되는데 BT.709 인 영상은 색이 조금 틀리다. VP9 와 AV1 은 영상에 적힌 대로 맞춘다.
- 그런 영상 가운데 전범위인 것과 720줄이 안 되는 BT.709 는 아래 옵션 둘을 넣으면 맞는 쪽에 가까워진다. 대신 BT.601 영상은 모두 틀리게 나온다. 전에 넣어 둔 옵션은 그대로 두어도 된다.

  ```
  --hardware-video-device-path=/dev/dri/renderD128 --disable-features=AcceleratedVideoDecodeLinuxZeroCopyGL
  ```

  적는 자리는 위의 `--test-type` 과 같다: 홈에 베낀 실행 항목의 `Exec=` 줄마다. 이미 `--disable-features=` 가 있으면 쉼표로 이어 하나로 적는다 (둘이면 뒤의 것만 듣는다). 앞으로의 Chrome 에서는 둘째 옵션이 없어진다.
- 브라우저를 Vulkan 으로 그리게 하는 옵션(`--use-angle=vulkan` 등)을 직접 넣었으면 BT.709 영상(보통의 HD 영상)의 색이 틀리게 나올 수 있다. 그 옵션을 빼거나 아래처럼 해독 칩을 끈다.
- 해독 칩을 쓰지 않으려면 스위치를 끄거나, 브라우저의 실행 줄에 `--disable-accelerated-video-decode` 를 넣는다.
- 확인: 영상을 틀고 개발자 도구의 Media 칸에 `VaapiVideoDecoder` 가 보이면 하드웨어, `FFmpegVideoDecoder`·`VpxVideoDecoder`·`Dav1dVideoDecoder` 면 CPU 다.
- H.264·HEVC·VP9·AV1 의 4K(4096x2304)까지. CPU 는 VP9·AV1 에서 줄고, H.264 는 센 방법에 따라 거의 같거나 준다. 잰 값은 [ADR-0085](adr/0085-guest-video-decode.md#배경). 배터리와 발열은 재지 않았다.
- 하드웨어가 안 되면 CPU 로 이어진다. 재생 중에 그렇게 되면 1~5초 멈췄다 이어지고, H.264 는 그 영상이 끝날 때까지 일부 장면이 되풀이될 수 있다. 해독 데몬이 죽어 있는 동안은 그림이 멈춘 채 재생 시간만 가고, 30초 안에 돌아오지 않으면 영상이 오류로 끝난다: 새로고침하면 CPU 로 나온다.
- 다른 프로그램(mpv 등)도 VA-API 를 켜면 이 드라이버를 쓴다. Chrome 과 ffmpeg 밖에는 확인하지 않았다.

## 영상 인코딩

avf 판만, 시험 중이라 기본은 꺼져 있다. 화상회의와 화면 공유로 내보내는 영상(H.264)을 CPU 대신 폰의 인코더로 만든다 ([ADR-0087](adr/0087-vm-video-decode.md) 결정 8).

1. '우분투 영상 하드웨어 해독' 을 켠 채로 `pocketop settings set videoEncode on` 을 하고 데스크톱을 다시 연다.
2. Chrome 계열 브라우저는 실행 줄에 `--enable-features=AcceleratedVideoEncoder` 를 넣는다. 이미 `--enable-features=` 가 있으면 쉼표로 이어 하나로 적는다. 브라우저를 모두 닫았다 연다.

- ffmpeg 은 `h264_vaapi` 로 쓴다: `-vaapi_device /dev/dri/renderD128 -vf format=nv12,hwupload -c:v h264_vaapi -b:v 4M`.
- 확인: 회의 중에 `chrome://webrtc-internals` 의 `outbound-rtp` 에서 `encoderImplementation` 이 `VaapiVideoEncodeAccelerator` 면 하드웨어, `OpenH264`·`libvpx` 면 CPU 다. `pocketop video-decode status` 에도 보인다.
- 코덱은 회의 사이트가 고른다. VP8·VP9·AV1 을 고르는 사이트와 높이 360 아래의 영상은 CPU 로 만든다.
- 하드웨어가 안 되면 브라우저가 CPU 로 이어 만든다.

## Wine 으로 Windows 프로그램 깔기

Wine 은 데스크탑을 깔 때 함께 깔린다 (결정 129). 윈도우 폴더는 `~/.wine` 하나이고, 모든 프로그램이 거기에 깔린다 ([ADR-0071](adr/0071-wine-one-prefix-and-wrapper.md)). x86 프로그램은 번역(FEX·box64)을 거쳐 돌아서 PC 보다 느리다.

1. 준비됐는지 본다: 우분투 터미널에서 `pocketop wine status` (답은 영어다). 준비 중이면 폰 알림 'Windows 프로그램 준비 중' 이 떠 있다.
2. 설치 파일(`.exe`·`.msi`)을 데스크탑의 브라우저로 받는다.
3. 파일 관리자(Dolphin)에서 두 번 누르거나 터미널에서 띄운다: `wine ~/Downloads/setup.exe`, `.msi` 는 `wine msiexec /i ~/Downloads/setup.msi`. 처음 한 번은 윈도우 폴더를 맞추느라 1분쯤 걸린다. 창이 늦게 뜨면 폰에 '여는 중' 알림이 뜬다.
4. 설치 프로그램이 만든 바로가기는 KDE 메뉴에 들어온다. 다음부터는 메뉴에서 연다. 파일 연결(`.txt` 를 메모장으로 여는 것 등)은 만들지 않는다.
5. 지우기: `wine uninstaller` 에서 고른다. 윈도우 폴더를 통째로 새로 하려면 `rm -rf ~/.wine` 뒤 다시 띄운다 (깐 프로그램이 모두 지워진다).

- Wine 의 설정은 `winecfg`. 창이 그려지지 않거나 깨지면 `POCKETOP_WINE_GPU=0 wine …` 으로 CPU 그리기를 해 본다 (기본은 GPU). D3D11 로 그리는 Qt 6 프로그램은 CPU 로는 아예 뜨지 않을 수 있다 (`Failed to initialize graphics backend for D3D11`): 그때는 기본대로 둔다.
- Wine 은 `QT_*`·`VK_*` 처럼 일부 환경 변수를 Windows 프로그램에 넘기지 않는다. 넘기려면 이름 앞에 `WINE` 을 붙인다 (예: `WINEQT_QUICK_BACKEND=software wine …`, Wine 이 `WINE` 을 떼고 넘긴다). 늘 걸려면 `wine reg add 'HKCU\Environment' /v 이름 /t REG_SZ /d 값 /f`.
- 안 되는 프로그램도 있다. 알려진 것은 [FINDINGS 의 Wine 절](FINDINGS.md#wine)에 있다. 0.6.0 전에 확장으로 깐 Windows 프로그램은 프로그램마다의 옛 폴더를 옮기지 않으므로 `~/.wine` 에 다시 깐다.
