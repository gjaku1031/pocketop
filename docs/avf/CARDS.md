# AVF 판의 카드 표

[설계](DESIGN.md)를 워커 여럿이 나눠 만드는 표다. 2026-12-31.

## 규칙

- 브랜치 `avf` 에서 카드마다 가지를 따고 `avf` 로 모은다. 지금 판의 고침(`main`, 판 브랜치)은 판이 나올 때마다 `avf` 로 머지한다. PR 로 `main` 에 들이는 것은 매일 쓸 수 있게 된 뒤다.
- 표의 폴더는 그 카드만 고친다. 앱의 자바 파일 이름은 패키지부터 적었다(`src/avf` 면 그 아래 같은 패키지).
- 여럿이 만질 수밖에 없는 파일은 이렇게 피한다.
  - `EngineParts` 와 avf 의 빈 구현은 `avf-seam` 이 기능마다 파일 하나로 모두 만들어 둔다("아직 없음" 이라고 답한다). 뒤 카드는 자기 파일만 채운다. 명령도 카드마다 자기 파일에 선언한다.
  - `android/app/build.gradle` 은 `avf-seam` 만 고친다. 산출물 자리(`src/avf/assets/vm`, `src/avf/jniLibs`, `src/avf/cpp`)를 미리 이어 둔다.
  - `GuiService` 의 소리, 클립보드, 글자 코드는 `avf-screen` 이 빈 클래스 `DesktopSound`, `DesktopClip`, `DesktopText` 로 넘긴다. `DesktopText` 는 `avf-clip-ime` 이 `ImeLine`, `DesktopMarks`, `DesktopLayout` 으로 나눴다.
  - 화면 글은 `src/avf/res/values*/strings_<카드>.xml`. 게스트의 세션 쪽은 `vm/session/<기능>/` 폴더 하나씩이고, `avf-system` 이 있는 폴더를 모두 담는다.
  - 커널 설정은 `avf-kit` 이 뒤 카드의 것(9P, uinput, v4l2loopback, TUN, 컨테이너)까지 한 번에 켠다.
  - `docs/COMMANDS.md` 는 만드는 파일이라 머지할 때 다시 만든다. `docs/FEATURES.md`, `docs/third-party.md`, `NOTICE` 는 자기 줄만 더한다.
- "폰에서 볼 것" 은 [기준 폰](DESIGN.md#기준-폰과-메모리)(pKVM, 지금은 갤럭시 Z 플립7)에서 본다. S26 에서는 2048MB 로 켜지고 KDE 가 도는지만 본다. S26 에서 2048MB 를 넘기는 시험은 하지 않는다.
- 크기는 새로 쓰거나 고치는 줄의 짐작이다: 작음 500 아래, 보통 1,500 아래, 큼 그 위.

## 0.7.2 에 넣을 것 (avf 와 따로)

| 카드 | 목표 | 고치는 곳 | 폰 없이 시험 | 크기 · effort |
|---|---|---|---|---|
| `backup-guest-json` | 백업에 우분투의 판과 직접 깐 패키지 목록을 더한다 | `backup/Backup.java`, `backup/BackupEntries.java` | 단위 시험: 새 백업을 옛 규칙으로 읽기 | 작음 · medium |

## 물결 1: 서로 기대지 않는다

| 카드 | 목표 | 고치는 곳 | 폰 없이 시험 | 폰에서 볼 것 | 크기 · effort |
|---|---|---|---|---|---|
| `avf-seam` | 한 저장소에서 두 판이 지어지고, 지금 판은 그대로 돈다 | `android/app/build.gradle`, `guest/` 와 그것을 부르는 곳, `gui/` 의 Binder 코드, `src/hook`·`src/avf` 새로, `src/main` 을 박은 검사 도구, `docs/layers.md`. `pacesetter/` 는 빼고 | 단위 시험, 지금 판의 CI 전부, avf 판이 지어지고 에뮬레이터에서 첫 화면이 뜸 | 없음 | 큼 · high |
| `avf-relay` | 게스트의 데몬과 규약 문서, 앱이 쓸 자바 쪽 규약 | 새 폴더 `vm/relay/`, `docs/avf/PROTOCOL.md`, 새 패키지 `src/avf` 의 `relay/` | 리눅스에서 TCP 로 띄워 pty 크기·신호·끊김·동시 연결 64개. 자바 쪽은 같은 바이트 본보기로 | 없음 (뒤 카드에서) | 큼 · high |
| `avf-kit` | 시제품의 커널, 모듈, Venus 를 이 저장소에서 다시 짓는다 | 새 폴더 `vm/kernel/`, `vm/module/`, `vm/venus/`, 짓는 워크플로 | `venus/test-qemu.sh`, HAFT 끔과 `wzr` 고침이 든 것을 산출물에서 검사 | 시제품과 같은 결과(실패 0, 빠르기) | 보통 · high |
| `avf-adb` | 우분투 없이 앱이 스스로 무선 디버깅에 짝짓고 셸을 부른다 | `pacesetter/` 전체, 새 폴더 `tools/adb-build/`, ADR 한 장 | 단위 시험, 에뮬레이터의 adbd 에 붙기 | 짝짓기, `pm grant` 셋, 폰을 다시 켠 뒤 다시 붙기 | 보통 · medium |

- `avf-adb` 를 먼저 머지한다. `GuestAdb.java` 를 `src/hook` 으로 옮기는 커밋 하나는 그 뒤에 `avf-seam` 이 한다. 두 카드가 만나는 곳은 이 파일뿐이다.
- 앱에 담을 adb 를 CI 에서 지어 avf 판의 APK 에 넣는 것도 `avf-seam` 이 한다(`build.yml` 의 `apk-avf` job, `tools/ci/avf-adb-check.py`). `avf-release` 는 서명과 내보내기만 그 위에 더한다.
- `backup-guest-json` 은 작으니 먼저 끝내 `avf` 로 머지한다. `avf-seam` 이 `backup/` 도 만지기 때문이다.
- `avf-kit` 은 시제품 저장소가 조용해진 커밋에서 뜬다. 그 전에는 짓는 틀부터 만든다.

## 물결 2: VM 이 켜지고 화면이 나온다

| 카드 | 목표 | 고치는 곳 | 기대는 카드 | 폰 없이 시험 | 폰에서 볼 것 | 크기 · effort |
|---|---|---|---|---|---|---|
| `avf-vm` | `VmService` 와 `pocketop vm start·stop·status·log` | 새 패키지 `src/avf` 의 `vm/`, `src/avf/AndroidManifest.xml` | seam, relay, kit | 숨은 API 를 가짜로 갈아 켜기·끄기·죽음의 차례, 시험대의 TCP 구현 | 켜기, 정상 끄기, 네트워크, 코어 수, 앱을 죽인 뒤 | 큼 · high |
| `avf-system` | 빈 디스크에서 데스크탑까지 스스로 깔리는 게스트 | 새 폴더 `vm/system/`(initrd, 설치, 유닛, 패키지 목록) | relay, kit | QEMU 에서 처음부터 끝까지, 가운데에 전원 끊기, 이어서 깔기 | 걸린 시간, 디스크 빠르기 | 큼 · high |
| `avf-screen` | 모니터에 KDE 가 나오고 마우스·키보드가 된다 | `src/avf` 의 `gui/`, `src/avf/cpp/` | seam, kit, vm | 입력 기록의 단위 시험, QEMU 의 화면 시험 | 1440p 60 과 120Hz, 놓친 박자, 커서의 늦음, 렌더러만 죽이기 | 큼 · xhigh |
| `avf-bench` | 폰 없는 시험대 | 새 폴더 `tools/avf-bench/`, 자기 워크플로 파일 하나 | seam, relay | 그 자체 | 없음 | 보통 · medium |

- `avf-screen` 은 `avf-vm` 을 기다리지 않고 시제품의 VM 코드로 시작하고, 끝에 `VmService` 로 바꾼다.
- `avf-vm`: 제어의 사건을 듣는 곳(`listener.event`)에서 `RelayControl.ask` 를 부르지 않는다. 답을 읽을 스레드가 그 스레드라 한도까지 멎는다. Javadoc 에도 적는다.
- `avf-system`: 부팅 스크립트가 `pocketop-relay event` 에 걸리지 않게 `vm/relay/local.go` 의 accept 를 되풀이하고 `event` 에 기다리는 한도를 둔다. 사건 이름 64개가 차면 새 이름이 막히는 것과, 스크립트가 `ports` 를 덮어쓸 수 있는 것도 막는다.
- `avf-system`: 데스크탑의 유닛 이름은 `pocketop-desktop.service` 다. 앱이 화면을 이을 때마다 root 로 `start`, 데스크탑을 끌 때 `stop` 을 부른다. 내려갈 때는 사용자의 systemd 아래에서 도는 KWin 과 Plasma 까지 끝내야 한다: 시제품의 유닛은 `stop` 뒤에도 둘이 남는다. 렌더러만 다시 이어질 때는 유닛을 건드리지 않아도 둘이 스스로 다시 뜬다.
- `avf-system`: `stop` 이 15초 안에 끝나야 한다. 넘기거나 실패해도 앱은 내린 것으로 치고 렌더러를 끊는다 (`gui/ScreenOwner`).
- `avf-system`: 막을 수 없이 전원이 끊기는 때가 있다(안드로이드의 강제 중지, 폰의 전원, 앱 밖의 설치, 메모리 부족). 다음에 켤 때 `system.img` 와 `home.img` 를 확인하고 고친 뒤 붙인다. 앱은 켠 뒤 5분 안에 답이 없으면 끊으므로, 32GB·64GB 의 확인이 그 안에 끝나는지 잰다.
- `avf-screen`: `pocketop_venus_stop` 이 거짓이면 아무것도 풀지 않고 `:gpu` 를 끝내 새로 띄운다. `stats.stuck_contexts` 가 0 이 아닌 채로 오래가면 묶인 메모리가 돌아오지 않는 것이라 알린다.
- GPU 통로에 남은 것 (12-31 의 리뷰, 급하지 않은 차례로 아래로):
  - 폰의 드라이버도 오지 않을 타임라인 세마포어를 기다리는 일에 `vkDeviceWaitIdle` 이 막히는지 본다. 그렇다면 없앨 때 그 컨텍스트의 세마포어를 호스트가 끝까지 올려 푸는 길이 있다.
  - 밀린 일감의 한도(`host/ctx.c` 의 `PV_CTX_QUEUE_MAX`)가 명령의 바이트만 센다. 크기 0 인 제출과 붙이기·떼기도 일감 하나의 크기로 센다.
  - `stream_copy`(패치 0001)가 자원 크기까지 늘고 줄지 않는다. 창을 쓰지 않는 `vkAllocateMemory` 에도 한도가 없다.
  - 화면 쪽 GPU 장치를 잃으면 멈춘 그림만 남고 앱은 모른다(`host/display.c`). `stopped` 로 알려 다시 띄운다.
  - 사진을 찍는 동안 명령 풀을 두 스레드가 함께 쓴다(`host/display.c` 의 `record_copy` 와 `pv_display_read`). 풀을 나눈다.
  - 게스트의 시각이 엉뚱하면 `vsync` 콜백이 돌아오지 않는다(`host/display.c` 의 박자를 하나씩 더하는 곳). 나눗셈으로 바꾸고 범위를 본다.
  - 앱이 끊을 그림(크기, 한 줄 길이, 자리)을 게스트의 `atomic_check` 가 먼저 거절한다. 그러면 커밋 하나만 실패한다.
  - 이음을 기다리다 시그널을 받으면 "3D 없음" 이 아니라 `-ERESTARTSYS` 로 답한다(`module/gpu.c` 의 `pv_getparam_ioctl`).
  - 깨우기를 보내다 `EAGAIN` 이 아닌 까닭으로 실패하면 그 깨우기를 잃는지, 다시 이을 때 잠금 둘을 쥐고 5초까지 받는 것이 화면 커밋과 서로 기다리는지 확인한다(둘 다 확신 없음).
  - 바로 그리는 길이 꺼져 있으면 그 추적(패치 0006)도 건너뛴다. 모듈 인자 `flip_on_latch`, `wait_spin_us` 는 폰에서 잰 뒤 하나로 정하고 지운다.
  - 패치 0002, 0003, 0007 은 상류에도 있는 결함이다. 상류에 올릴 만하다.
- `avf-bench` 는 보통 우분투 이미지에 relay 만 얹어 시작하고, `avf-system` 이 되면 그 이미지로 바꾼다.

## 물결 3: 써 보기 시작

모두 `avf-vm`, `avf-system` 에 기댄다. 서로는 기대지 않는다.

| 카드 | 목표 | 고치는 곳 | 폰 없이 시험 | 폰에서 볼 것 | 크기 · effort |
|---|---|---|---|---|---|
| `avf-setup` | 가이드가 권한부터 데스크탑까지 이끈다 | `setup/`, `src/avf` 의 `guest/`(`UbuntuSetup`), `screen/settings/UbuntuInfo.java`, 짝짓기 전에 우분투를 요구하는 두 곳(`setup/WirelessStep.java`, `screen/settings/SettingsPage.java`). adb 에도 기댄다 | 걸음의 차례를 단위 시험으로, 시험대에서 설치 | 새 폰에서 처음부터, 권한을 거둔 뒤 | 보통 · medium |
| `avf-terminal` | 터미널, 명령, 주소 열기, 즐겨찾기 | `terminal/`, `command/`, `web/`, `favourite/` | 시험대: `nvim`, `tmux`, 크기 바꾸기, `pocketop …` 을 게스트에서 | 글자를 칠 때 늦음 | 보통 · medium |
| `avf-clip-ime` | 폰과 우분투의 클립보드(글), 한글, 자판 배열 | `clip/`, `shellinput/`, `DesktopClip`, `ImeLine`, `DesktopMarks`, `DesktopLayout`, `vm/session/clip/`, `vm/session/ime/` | QEMU 의 KWin 에서 글자 넣기, 규약 시험 | Chrome 과 터미널에서 한글, 하드웨어 자판 | 보통 · high |
| `avf-files` | 폰의 파일이 `/mnt/phone` 에 보인다 | 새 패키지 `src/avf` 의 `ninep/`, `phonefiles/` | 리눅스 커널의 9P 로 붙여 복사, 이름 바꾸기, 큰 파일, 폴더 밖 나가기 막기 | 빠르기, 사진 폴더 | 보통 · high |
| `avf-net` | 포트 넘기기, 원격 접속 | `remote/`, 새 패키지 `src/avf` 의 `net/` | 시험대: 폰 쪽 `localhost` 와 밖에서 `ssh` | 와이파이·모바일 바꿀 때, 폰의 VPN 이 걸리는지 | 보통 · medium |

- `avf-setup`: 차례와 정한 것은 [DESIGN](DESIGN.md#처음-깔-때)에 있다. 폰에서 볼 것: `pm grant` 가 앱을 통째로 내리는지, 내린 뒤 스스로 이어지는지.
- `avf-net`: 포트와 `ssh` 는 [DESIGN](DESIGN.md#들어오는-것)에 있다. 원격 통로(`pocketop remote`)는 폰이 서버로 나가는 것이라 `avf-terminal` 의 프로그램 돌리기 위에서 맞춘다. 폰의 VPN 을 우분투에 거는 것은 둘째 PR 이다.
- `avf-net`: 폰의 앱이 늘 쓰는 번호를 그 앱이 꺼진 동안 우분투가 먼저 차지할 수 있다. 지금 판도 같다. 문제가 되면 열지 않을 번호를 설정으로 둔다.
- `avf-net`: 처음 까는 동안 `nftables` 가 깔리기 전에는 우분투의 주소로 들어오는 것을 막지 못한다. 그때는 바깥 문도 열리지 않는다. `avf-setup` 이 `nftables` 를 가장 먼저 깔면 짧아진다.
- `avf-terminal`: 프로그램 돌리기, 터미널, 부름, 파일을 `guest/RelayGuest` 가 채운다. 켤 때마다 놓는 스크립트는 `vm/session/terminal/`. 하지 않은 것: AppImage 열기, 원격 통로와 문제 보고가 우분투에서 읽는 것을 폰에서 보는 일.

## 물결 4: 옮겨 와서 하루를 난다

| 카드 | 목표 | 고치는 곳 | 기대는 카드 | 폰 없이 시험 | 폰에서 볼 것 | 크기 · effort |
|---|---|---|---|---|---|---|
| `avf-meet` | 화상회의: 카메라와 화면 공유 | `camera/`, `vm/session/camera/` | screen, sound | QEMU 에서 v4l2loopback 에 그림 넣기 | Chrome 회의 30분, 화면 공유, 열 | 보통 · medium |
| `avf-import` | 지금 판의 백업에서 옮겨 오고, 새 백업을 뜬다 | `backup/`, `src/avf` 의 `backup/` | setup, terminal, `backup-guest-json` | 지어낸 백업으로 시험대에서 | 진짜 백업 하나, 걸린 시간 | 보통 · high |
| `avf-keep` | 화면을 꺼도, 8시간, 갑자기 꺼진 뒤에도 | `session/`, `src/avf` 의 `vm/`(`avf-vm` 뒤에 넘겨받음) | vm, screen | 표시 파일, 재부팅 세기, 시계 맞추기의 단위 시험 | 화면 끄고 1시간, 하루, 강제로 끄기, 배터리 | 보통 · high |
| `avf-only` | 데스크탑 전용 모드 | 새 패키지 `src/avf` 의 `only/`, 셸 지킴이 | adb, vm | 에뮬레이터에서 끄고, 앱을 죽이고, 되돌아오는지 | 앱을 끄면 5120MB 보다 큰 VM 이 켜지는지, 다시 뜨는 앱, 되돌린 뒤 알림 | 보통 · high |
| `avf-release` | 서명한 APK, 소스 묶음, 갱신 | `.github/workflows/`, `update/`, `docs/third-party.md` 정리 | kit, seam | 소스 묶음으로 커널을 다시 짓기 | 덮어 깔아도 우분투와 권한이 남는지 | 보통 · medium |

- `avf-meet`: 카메라는 데몬 `pocketop-camera`([vm/session/camera](../../vm/session/camera/README.md))가 앱을 부르고 `camera/` 가 답한다. 화면 공유는 우분투의 것 그대로다. 앱의 카메라부터 Chrome 까지 한 번에 이은 것은 폰에서 처음 본다.
- `avf-import`: 가이드의 "백업에서 가져오기" 는 할 수 있게 되면 다시 보인다 (`GuideActivity.ubuntu` 가 가상 머신 판에서 숨긴다).
- `avf-import`: 홈 아래에는 root 로 `put` 하지 않는다. 링크를 따라가므로 우분투의 프로그램이 다른 파일을 바꾸게 할 수 있다. 규약에도 한 줄 적는다.
- `avf-setup`: 기준 폰이 Halla 면 리눅스 터미널 같은 다른 가상 머신을 같이 켜지 말라고 가이드에서 말한다. 자리를 함께 써서 앱이 한도를 지켜도 폰이 멎을 수 있다.
- `avf-release`: initrd 에 담는 우분투 프로그램(`docs/third-party.md` 의 줄)의 소스 꾸러미를 소스 묶음에 넣는다. 판은 `vm/Dockerfile` 의 이미지와 snapshot 날짜가 정하므로, 그 이미지에서 `apt-get source` 로 받는다.

게임 스트리밍은 우분투와 상관없는 앱 쪽 기능이라 카드가 없다. `avf-screen` 뒤에 기준 폰에서 한 번 본다.

**━━━ 여기까지면 매일 쓸 수 있다 ━━━**

끝의 기준: Chrome(탭 여럿, 영상, 화면 공유), 화상회의, 한글, 클립보드, 터미널·`nvim`·`ssh`, 폰 파일, 게임 스트리밍, 백업에서 옮겨 오기, 모니터와 마우스·키보드, 화면 끄기, 8시간, 갑자기 꺼진 뒤 다시 켜기, 명령줄을 기준 폰 실물로 하나씩 확인한다.

## 선 뒤

| 카드 | 목표 | 크기 |
|---|---|---|
| `avf-small` | 사용량, 보고, 머리줄처럼 게스트를 조금씩 읽는 남은 화면 | 보통 |
| `avf-cursor` | 커서를 따로 그려 마우스의 늦음을 줄인다. 1440p 120Hz 에서 커서가 무거우면 선 앞으로 당긴다 | 보통 |
| `avf-ram-swap` | 폰의 램을 우분투의 스왑으로 ([설계](DESIGN.md#폰의-램을-스왑으로)). 본체로 옮겼다. 남은 것: S26 에서 잰 값으로 `SwapPlan` 고치기 | 보통 |
| `avf-late-mem` | VM 을 켠 채 메모리를 늘린다 | 보통 |
| `avf-second-screen` | 폰 화면을 둘째 모니터로 | 보통 |
| `avf-video` | 영상 하드웨어 해독 | 큼 |
| USB, Wine | 따로 정한다 | |

- `avf-second-screen`: 지금은 데스크탑 서비스가 `PHONE_UNSUPPORTED` 라고 알려 켤 수 없게 막아 두었다 (`gui/VmDesktop.watch`). 만들면 그 줄을 지운다.

## 폰 없이 도는 시험대

**된다. 화면만 빼고.** 안드로이드 에뮬레이터의 앱과 QEMU 의 게스트를 잇는다.

- relay 는 시험용으로 TCP 에서도 듣는다(정식 initrd 에는 그 선택이 없다). QEMU 가 그 포트를 호스트에 열고, 앱은 에뮬레이터가 호스트를 뜻하는 주소로 건다. 앱에서 바뀌는 것은 `dial(포트)` 의 구현 하나다.
- 볼 수 있는 것: 설치, 터미널, 명령, 파일, 클립보드, 한글, 소리의 바이트, 포트 넘기기, 백업, 갑자기 끊김.
- 볼 수 없는 것:
  - **GPU 와 화면**: 앱과 VM 이 같은 메모리를 나눠야 하는데 에뮬레이터와 QEMU 는 서로 다른 기계다. 게스트 쪽은 시제품처럼 QEMU 와 리눅스용 렌더러로 따로 본다.
  - **AVF 호출**: 에뮬레이터에 우리가 쓸 비보호 VM 이 없다 [추론]. 가짜로 차례만 본다. Cuttlefish 는 비보호 VM 을 지원한다고 AOSP 문서에 있지만 AOSP 를 통째로 지어야 해서 하지 않는다.
  - 메모리, 열, 잠자기, 빠르기, 삼성만의 동작.
- 필요한 것: KVM 이 되는 x86 기계. 지금 쓰는 빌드 PC 에 KVM 과 vsock 장치가 있는 것을 확인했다. 에뮬레이터와 QEMU 는 깔아야 한다. 게스트는 x86 우분투로 돌려 빠르게 하고, arm64 는 `avf-kit` 의 QEMU 시험이 맡는다. 앱의 arm64 라이브러리는 에뮬레이터의 번역으로 돈다 [추론].

## 폰에서 볼 것

카드의 칸에 없는, 먼저 풀 것만 모았다. 위일수록 먼저다.

| # | 볼 것 | 어디서 | 안 되면 |
|---|---|---|---|
| 1 | VM 6144MB 와 8192MB 를 거의 다 채워도 버티는지. 5120MB 까지는 플립7 에서 됐다 | pKVM 폰. 켜기 전에 8GB, 10GB 가 남아 있어야 하므로 8192MB 는 16GB 폰 [셈] | 잰 데까지(5120MB)만 준다 |
| 2 | 12분 켜 둔 시험이 왜 84~87fps 였는지. 플립7 의 2560x1440@120 에서 12초씩 잰 것은 복사 길 110~117fps, 바로 그리는 길 71~91fps 였다(그래서 기본은 복사 길). 장면이 달라 바로 견줄 수는 없다 | 빌린 pKVM 폰, 시제품으로 | 60Hz 로 쓰면서 푼다 |
| 3 | 우리 앱의 VM 에 네트워크가 있는지, 폰의 VPN 이 걸리는지 | 빌린 폰 | 앱이 TCP·UDP 를 넘긴다. `avf-net` 이 커진다 |
| 4 | `targetSdk` 28 로 지은 시제품도 VM 을 띄우는지 | 빌린 폰, 5분 | 36 으로 올리고 `avf-target36` 카드를 물결 2 에 더한다 |
| 5 | 모니터 1440p 120Hz | **실물만** | 60Hz 로 쓰면서 푼다 |
| 6 | 화면을 끈 채 VM 이 가는지, 하루의 배터리 | **실물만** | `avf-keep` 에서 깨워 두는 조건을 넓힌다 |
| 7 | 메모리 한도가 켜진 채 팔리는지 | 실물 | 스왑을 그 안에서만 담는다(지금 그렇게 한다). 모자라면 켤 때마다 adb 로 푼다 |
| 8 | S26 에서 폰의 램을 스왑으로 쓴 채 하루: `pocketop vm status` 의 담은 양, "더 늘리지 않음" 이 얼마나 자주 뜨는지, 앱이 `/proc/vmstat` 을 읽는지 | S26 | `SwapPlan` 의 값을 고친다 |

## 사용자에게 물을 것

1. **전용 모드에서 메신저를 꺼도 되는지.** 끄면 그동안 알림이 오지 않고, 되돌린 뒤에도 앱을 한 번 열어야 올 수 있다. 답이 없으면 처음 켤 때 고르게 하고, 메신저는 남기는 쪽으로 둔다.
2. **기준 폰(pKVM) 실물과 모니터를 언제 쓸 수 있는지.** 위 5와 6은 빌린 폰으로 볼 수 없다. `avf-screen` 이 끝나기 전이면 된다. 우분투에 8GB 를 주려면 16GB 폰이어야 한다 [셈].
