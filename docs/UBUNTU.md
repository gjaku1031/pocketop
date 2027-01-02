# 우분투에서 각자 하는 것

Pocketop 은 데스크탑, 알림, 폰 화면만 맡는다 ([ADR-0069](adr/0069-app-features-and-ubuntu-features.md)). 브라우저 같은 프로그램과 꾸미기는 쓰는 사람이 우분투에서 한다. 이 글은 그때 Pocketop 의 우분투라서 알아야 하는 것만 적는다. 앱은 여기 나오는 프로그램의 이름을 모르고, 이 파일들을 놓지도 지우지도 않는다.

## 여느 우분투와 같은 것

우분투 26.04 가 가상 머신에서 제 커널과 systemd 로 돈다. 사용자는 `ubuntu` 이고 `sudo` 를 쓸 수 있다.

- 프로그램은 `sudo apt install <이름>` 으로 깐다. arm64 용이어야 한다.
- 브라우저는 깔려 있지 않다. 만든 곳의 apt 저장소나 `.deb` 로 깐다 (예: Google 의 Chrome `.deb`, Mozilla 의 apt 저장소).
- snap 은 깔려 있지 않다. 커널에는 snap 과 컨테이너에 드는 것(squashfs, loop, overlay)을 켜 두었으나 snap, Flatpak, AppImage 를 폰에서 해 보지는 않았다.
- Windows 프로그램(Wine)과 AppImage 를 두 번 눌러 여는 것은 앱이 돕지 않는다.

## 옛 판에서 옮겨 온 홈

옛 판(0.7.x 까지)의 우분투는 root 로 돌아 Chromium 계열 브라우저와 Electron 앱의 실행 항목에 `--no-sandbox` 를 적어야 했다. 가져오기는 그 항목을 그대로 옮기고 사람에게 말한다 ([설계](avf/DESIGN.md#옛-판의-백업에서-옮겨-오기)).

- 지금은 `ubuntu` 계정이라 필요 없다. `~/.local/share/applications/` 의 그 항목에서 `--no-sandbox`(와 경고 줄을 끄려고 넣은 `--test-type`)를 뺀다. 두면 프로그램의 샌드박스가 꺼진 채 돈다.
- `~/.wine` 과 AppImage 로 깐 것도 그대로 옮겨지지만 가상 머신에는 Wine 이 없다.

## 영상 해독

우분투의 프로그램은 영상을 CPU 로 푼다. 설정 › 우분투 › '우분투 영상 하드웨어 해독' 을 켜면 폰의 해독 칩으로 풀 수 있다 ([ADR-0087](adr/0087-vm-video-decode.md)). 기본은 꺼져 있고, 하드웨어 해독기가 있는 폰이면 켤 수 있다. 데스크톱을 다시 열 때부터 듣는다. 명령으로는 `pocketop settings set videoDecode on`, 지금 상태는 `pocketop video-decode status`.

Chrome 계열 브라우저는 따로 할 일이 없다. 실행 옵션 없이 해독 칩을 쓰고, 색은 드라이버가 맞춘다 ([F-183](FINDINGS.md#f-183)).

- 색이 틀릴 수 있는 것: H.264 와 HEVC 는 드라이버가 영상의 색 표시를 볼 수 없어 세로 720줄 이상이면 BT.709 제한 범위로 본다. 그래서 720줄 이상인데 BT.601 이거나 전범위(full range)인 영상, 720줄이 안 되는데 BT.709 인 영상은 색이 조금 틀리다. VP9 와 AV1 은 영상에 적힌 대로 맞춘다.
- 그런 영상 가운데 전범위인 것과 720줄이 안 되는 BT.709 는 아래 옵션 둘을 넣으면 맞는 쪽에 가까워진다. 대신 BT.601 영상은 모두 틀리게 나온다. 전에 넣어 둔 옵션은 그대로 두어도 된다.

  ```
  --hardware-video-device-path=/dev/dri/renderD128 --disable-features=AcceleratedVideoDecodeLinuxZeroCopyGL
  ```

  적는 자리는 실행 항목의 `Exec=` 줄마다다. 패키지의 항목(`/usr/share/applications/`)을 `~/.local/share/applications/` 에 베껴 고치면 홈의 것이 이긴다. 이미 `--disable-features=` 가 있으면 쉼표로 이어 하나로 적는다 (둘이면 뒤의 것만 듣는다). 앞으로의 Chrome 에서는 둘째 옵션이 없어진다.
- 브라우저를 Vulkan 으로 그리게 하는 옵션(`--use-angle=vulkan` 등)을 직접 넣었으면 BT.709 영상(보통의 HD 영상)의 색이 틀리게 나올 수 있다. 그 옵션을 빼거나 아래처럼 해독 칩을 끈다.
- 해독 칩을 쓰지 않으려면 스위치를 끄거나, 브라우저의 실행 줄에 `--disable-accelerated-video-decode` 를 넣는다.
- 확인: 영상을 틀고 개발자 도구의 Media 칸에 `VaapiVideoDecoder` 가 보이면 하드웨어, `FFmpegVideoDecoder`·`VpxVideoDecoder`·`Dav1dVideoDecoder` 면 CPU 다.
- H.264·HEVC·VP9·AV1 의 4K(4096x2304)까지 푼다. 잰 값은 [ADR-0087](adr/0087-vm-video-decode.md).
- 하드웨어가 안 되면 CPU 로 이어진다. 재생 중에 그렇게 되면 1~5초 멈췄다 이어지고, H.264 는 그 영상이 끝날 때까지 일부 장면이 되풀이될 수 있다. 해독 데몬이 죽어 있는 동안은 그림이 멈춘 채 재생 시간만 가고, 30초 안에 돌아오지 않으면 영상이 오류로 끝난다: 새로고침하면 CPU 로 나온다.
- 다른 프로그램(mpv 등)도 VA-API 를 켜면 이 드라이버를 쓴다. Chrome 과 ffmpeg 밖에는 확인하지 않았다.
