# 상류 위에 얹은 고침·우회 목록

게스트 훅은 남의 것이다: 빌드할 때 DroidDeck 의 `tools/nativeguest` 를 고정한 commit 으로 받고, 그 훅의 뿌리는 Cortex 다 ([third-party](third-party.md)).
이 층은 우리가 새로 발명해 고칠 곳이 아니라 **상류를 따라갈 곳**이다. 그래도 상류에 아직 없어 우리가 얹어 둔 것이 있고, 이 글이 그 전부다:
하나에 한 줄, 왜 있는지와 **무엇이 바뀌면 지우는지**를 적는다. 상류가 같은 일을 하게 되면 우리 것을 지우고 상류 것을 쓴다.

## 쓰는 법 (판을 내기 전마다)

1. `tools/upstream/watch.py` 를 돌린다 (손으로, 망이 있어야 한다. CI 는 돌리지 않는다). 고정한 상류와 상류 최신 사이에 바뀐 파일·바뀐 점을 아래 표의 항목마다 보여 준다.
2. `볼 것` 이 붙은 항목은 상류의 그 바뀐 점을 읽고 "없앨 조건"이 채워졌는지 본다. `꾸러미` 가 붙은 항목은 우분투에서 그 꾸러미의 판을 본다.
3. 채워졌으면: 우리 파일·패치와 이 표의 줄을 지우고(상류 것을 쓰고), 그 줄의 "지울 때 돌릴 시험"과 `tools/guest-bin/test.sh` 를 돌린다. 폰에서 볼 것은 그 항목의 F-번호에 있다.
4. 다 봤으면 `tools/upstream/cortex-seen` 을 본 commit 으로 올린다. DroidDeck 쪽은 `tools/guest-bin/droiddeck-commit` 을 올릴 때 같이 본 것이 된다.
5. 고침을 새로 얹거나 지울 때는 이 표와 코드 머리의 `UPSTREAM.md U-번호` 를 같이 고친다. 어긋나면 `tools/ci/upstream-ledger-check.py` 가 CI 에서 막는다.

## 표 읽는 법

- **자리**: `pocketop/…`·`patches/…` 는 `tools/hook-build/` 아래, 그 밖은 저장소 뿌리부터. 한 파일에 항목이 여럿이면 `(안)` 을 붙인다.
- **상류 상태**: DroidDeck 은 고정한 commit (`tools/guest-bin/droiddeck-commit`), Cortex 는 마지막으로 본 commit (`tools/upstream/cortex-seen`, 1.30.12) 을 기준으로 적는다. "Cortex 에 있음"은 같은 문제를 다룬 코드가 있다는 데까지다: 지우기 전에 줄 단위로 견준다.
- **지켜볼 것**: 도구가 읽는다. `dd:` 는 DroidDeck 의 `tools/nativeguest/` 아래 파일, `cortex:` 는 Cortex 의 `app/src/main/cpp/` 아래 파일, `말:` 은 그 사이의 커밋 글과 Cortex 의 바뀐 점에서 찾을 낱말, `꾸러미:` 는 우분투에서 판을 볼 꾸러미.
- **시험**: `test/…` 는 `tools/hook-build/test/` 아래. 훅을 지어 모두 돌리는 것은 `tools/guest-bin/test.sh`.

## 게스트 훅에 얹은 것

| id | 자리 | 무엇을 | 왜 | 상류 상태 | 없앨 조건 | 지울 때 돌릴 시험 | 지켜볼 것 |
|---|---|---|---|---|---|---|---|
| U-01 | `pocketop/rawsys.c`, `patches/pocketop-rawsys.patch` | 프로그램이 libc 를 거치지 않고 직접 부르는 경로 시스템 콜을 메모리에서 고쳐 훅의 래퍼로 넘긴다 | [F-37](FINDINGS.md#f-37): Bun 실행 파일·Rust·Zig 프로그램이 게스트 경로의 파일을 못 찾음 | DroidDeck 없음. Cortex 1.30.6~1.30.8 의 `hook/bun_syscalls.c` 를 옮긴 것 (다른 곳은 파일 머리에) | DroidDeck 이 같은 것을 들이면 우리 파일을 지우고 상류 것을 쓴다. 그 전에는 Cortex 의 그 파일이 바뀔 때마다 옮기고, 우리가 달리 한 곳을 Cortex 가 메우면 그곳을 지운다 | `test/rawsys-test.sh`, `tools/hook-build/count-svc.py` | `cortex:hook/bun_syscalls.c` `말:bun_syscalls` `말:direct syscall` `말:svc` |
| U-02 | `pocketop/rawsys.c` (안) | 나중에 실린 Go 라이브러리의 직접 호출도 받는다 (작은 스택이라 큰 스택으로 옮겨 처리) | [F-37](FINDINGS.md#f-37): Go 런타임이 든 Electron 프로그램이 임시 파일을 못 만들어 첫 동기화에서 멈춤 (S24U 에서 확인) | 둘 다 없음 (Cortex 는 Go 노트가 있는 라이브러리를 건너뛴다) | 상류의 직접 호출 받기가 Go 라이브러리를 다루면 | `test/rawsys-test.sh` | `cortex:hook/bun_syscalls.c` `cortex:hook/go_programs.c` `말:c-shared` `말:goroutine` |
| U-03 | `pocketop/rawsys.c` (안) | 보호된 영상을 푸는 모듈은 고치지 않는다 (지금은 파일 이름으로 가른다) | [F-37](FINDINGS.md#f-37): 읽힌 한 자리를 고치면 영상이 00:00 에서 멈춤 (S24U 에서 끄고 켜며 견줌). 까닭은 모듈 안이라 모름 | 둘 다 없음 | 상류가 이런 모듈을 가르거나 코드를 바꾸지 않고 받는 길을 넣으면 그것을 쓴다 | `test/rawsys-test.sh`, 폰에서 보호된 영상 | `cortex:hook/bun_syscalls.c` `말:widevine` `말:DRM` `말:seccomp` |
| U-04 | `pocketop/getcwd.c`, `patches/pocketop-168-getcwd.patch` | 현재 폴더를 폰의 긴 경로가 아니라 게스트 경로로 답한다 (Bun 실행 파일에는 긴 경로 그대로) | [F-168](FINDINGS.md#f-168): 터미널의 프롬프트가 긴 경로 | DroidDeck 없음. 다른 이름 공간에서 연 폴더(#4756)도 rootfs 안이면 긴 경로로 답해, 우리가 그 답을 게스트 경로로 바꾼다. Cortex 에 있음 (바뀐 점: `getcwd()` 가 우분투 경로, Bun 에는 진짜 경로) | DroidDeck 의 `getcwd` 가 게스트 경로를 답하면 | `test/getcwd-test.sh` | `dd:hook/paths.c` `dd:hook/fileops.c` `말:getcwd` |
| U-05 | `pocketop/gettext.c`, `patches/pocketop-121-gettext.patch` | gettext 가 번역을 게스트에서 찾게 한다. 우리 잠금은 fork 한 자식에서 새로 만든다 | [F-115](FINDINGS.md#f-115): 한국어로 깐 데스크탑의 글이 영어 (glibc 안쪽의 open 은 훅을 지나지 않는다) | 둘 다 없음 | glibc 가 번역 폴더의 앞자리를 바꾸는 변수를 갖거나, 상류가 같은 일을 하면 | `test/gettext-test.sh` | `말:gettext` `말:bindtextdomain` `말:locale` `꾸러미:libc6` |
| U-07 | `pocketop/qt-focus.c`, `patches/pocketop-147-qt-focus.patch` | Qt 의 포커스 견주기 한 곳의 답을 바꾼다 | [F-159](FINDINGS.md#f-159): 창을 숨겼다 띄우는 Qt 프로그램에서 한글만 안 쳐짐 (Qt 6.10.2 부터) | 훅의 상류와 상관없음 (Qt 의 버그) | Qt 가 줄에 넣은 것과 견주게 되면 | `test/qt-focus-test.sh` | `꾸러미:libqt6waylandclient6` |
| U-08 | `pocketop/long-sock.c`, `patches/pocketop-165-long-sock.patch`, `patches/pocketop-166-sendto.patch` | 긴 유닉스 소켓 이름도 제 이름의 자리에 파일로 있게 하고, sendto·sendmsg 의 받는 쪽 경로도 게스트 경로로 본다 | [F-165](FINDINGS.md#f-165): 강제로 죽은 뒤 남은 소켓을 프로그램이 못 지워 말없이 안 열림 | DroidDeck 은 해시한 이름으로만 묶는다 (#4288 도 그대로다: rootfs 의 경로가 77자 이상일 때 해시한 이름을 짧게 부르는 길이고, 폰의 것은 55자다. 그렇게 긴 rootfs 에서는 우리 고침이 물러나고, 소켓을 지워도 해시한 파일이 남는다). Cortex 바뀐 점에 긴 소켓 경로 고침이 있다 (어디까지인지 안 견줌) | 상류가 긴 이름의 소켓을 제 이름의 자리에 두면 | `test/long-sock-test.sh` | `dd:hook/sockets.c` `cortex:hook/sockets.c` `말:sun_path` `말:socket path` |
| U-09 | `patches/pocketop-166-gosys.patch` | 정적 Go 프로그램에 넣는 코드의 유닉스 소켓: 남은 소켓을 치우고 묶기, sendto 의 경로 | [F-165](FINDINGS.md#f-165) 와 같은 일을 Go 프로그램에서 | 둘 다 없음. #4288 이 넣은 긴 rootfs 의 길은 상류의 것을 쓴다. 코드의 크기를 상류(11.8 KB)보다 작게(9.9 KB) 짓는다: 커질수록 빈칸이 모자란 프로그램이 는다 | U-08 과 같이 | `test/gosys-sock-test.sh` | `dd:gosys/gosys.c` `cortex:gosys/gosys.c` |
| U-10 | `pocketop/sysusers.c`, `patches/pocketop-167-sysusers.patch` | `systemd-sysusers` 를 부르면 게스트의 대신할 것을 띄운다 | 상류는 아무것도 하지 않고 성공으로 끝내, 꾸러미가 청한 시스템 계정이 없어 설치가 반쯤 깔린 채 남음 | DroidDeck 은 그대로. Cortex 는 가로채기를 그만두고 셸로 쓴 것을 넣었다 | DroidDeck 이 계정을 실제로 만들면 | `test/sysusers-test.sh` | `dd:hook/exec.c` `말:sysusers` |
| U-11 | `pocketop/camera.c`, `patches/pocketop-420-camera.patch` | 폰 카메라를 웹캠으로 보이는 가짜 V4L2 장치. 카메라를 열지 않은 프로그램에서는 잠금을 잡지 않는다 (fork 한 자식이 멈추지 않게) | 우리 기능이다 (우회가 아님). 상류 훅 안에 얹혀 있어 여기 적는다 | 없음 (상류 `vdec.c` 와 같은 방식) | 없음. 상류의 `files.c`·`fileops.c` 가 바뀌면 부르는 줄이 얹히는지만 본다 | `test/camera-test.sh` | `dd:hook/files.c` `dd:hook/fileops.c` |
| U-12 | `pocketop/pidfd.c`, `patches/pocketop-59-pidfd.patch` | 옛 커널에서 터미널이 직접 부르는 pidfd 호출에 답한다 | [F-51](FINDINGS.md#f-51): 커널 4.19 에서 셸이 살아 있는데 실패 띠 | 둘 다 없음 | **지울 후보**: 커널 5.10 보다 옛 기기를 받지 않기로 하면 지운다 (새 커널에서는 스스로 꺼져 있다). 또는 그 터미널이 옛 커널에서도 되게 부르면 | `test/pidfd-test.sh` | `꾸러미:ghostty` |
| U-13 | `pocketop/ghostty-pool.c`, `patches/pocketop-60-ghostty-pool.patch` | 터미널의 칸 모음 늘리기 네 자리를 고친다 | [F-155](FINDINGS.md#f-155): ghostty 1.3 이 색을 한꺼번에 많이 묻는 프로그램을 처음 띄울 때 드물게 죽음 | 훅의 상류와 상관없음 (그 터미널의 버그) | 우분투의 ghostty 가 1.4 로 오르면 | `test/ghostty-pool-test.sh` | `꾸러미:ghostty` |
| U-14 | `pocketop/ifaddrs.c`, `patches/pocketop-ifaddrs.patch` | 안드로이드가 망 장치 목록을 막아도 `getifaddrs`·`if_nameindex` 가 답한다 | [F-174](FINDINGS.md#f-174): Wine 프로그램이 망이 없다며 기다림 | DroidDeck 없음. Cortex 에 있음 (`hook/ifaddrs.c`) | DroidDeck 이 같은 것을 들이면 | `test/ifaddrs-test.sh` | `cortex:hook/ifaddrs.c` `dd:hook/net.c` `말:getifaddrs` `말:if_nameindex` |
| U-15 | `pocketop/names.c`, `patches/pocketop-names.patch` | 앱의 이름 찾기 소켓이 없거나 답하지 않을 때 `/etc/hosts` 에 없는 localhost·`*.localhost` 는 망 없이 답하고, 기다리는 기한을 5초로 | 소켓이 다시 열리는 짧은 틈에 localhost 로 붙는 프로그램이 멈춤 | DroidDeck#4013 의 이름 찾기 위에 얹음. `/etc/hosts` 는 #4466 부터 상류가 먼저 읽어 우리 것을 지웠다 (12-22). localhost 와 기한(2초)은 상류에 없음. 상류의 `run/nscd/dns-port`(#4744)는 DroidDeck 앱의 이름 서버를 가리키고, 우리 앱에는 그것이 없어 `/etc/resolv.conf` 의 서버를 그대로 쓴다. #4466 부터 상류는 `/etc/nsswitch.conf` 의 `hosts:` 를 따른다: 그 줄에 `dns` 가 없으면 바깥 이름이 안 풀린다 (`EAI_NONAME`, glibc 와 같다. 우분투의 기본값에는 있다) | 상류의 이름 찾기가 hosts 에 없는 localhost 도 소켓 없이 답하고 기한이 5초가 되면 | `test/names-test.sh` | `dd:hook/net.c` `말:guest_dns` `말:localhost` `말:EAI_AGAIN` |
| U-16 | `pocketop/openat2.c`, `patches/pocketop-openat2.patch` | 안드로이드가 막는 `openat2` 의 `RESOLVE_BENEATH` 를 훅이 걸어서 지킨다 | [F-11](FINDINGS.md#f-11): 폴더가 든 압축을 tar 가 못 풂 | DroidDeck 없음. Cortex 에 있음 (`hook/openat2_walk.c`, 커널 것과 견준 시험이 있다) | DroidDeck 이 같은 것을 들이면 | `test/openat2-test.sh` | `cortex:hook/openat2_walk.c` `dd:hook/files.c` `말:openat2` `말:RESOLVE_BENEATH` |
| U-17 | `patches/pocketop-glibc-repatch-off.patch` | 상류가 exec 마다 하는 libc 다시 패치를 끈다 | [ADR-0004](adr/0004-glibc-patch-on-apt.md): 우리는 apt 훅이 하고, 패치 뒤 남은 위험 자리를 본다 | 상류의 기능 (DroidDeck#4030) 을 끈 것 | 상류 것이 패치 뒤 확인을 하게 되면 우리 apt 훅을 버리고 이 패치를 지운다 | `tools/guest-bin/test.sh`, 폰에서 `apt upgrade` 뒤 프로그램이 뜨는지 | `dd:hook/loader_patch.c` `말:loader_patch` `말:repatch` |
| U-19 | `patches/pocketop-gosys-upstream.patch` | 정적 Go 프로그램의 빈칸이 모자랄 때 코드를 데이터 세그먼트 뒤에도 붙인다. 붙인 것의 이름표를 옛 훅이 모르는 것(`CXGOEND2`)으로 한다 | Go 의 링커가 만든 프로그램에는 세그먼트 사이에 빈 주소가 없어, 빈칸까지 모자란 것은 게스트 경로를 못 찾음 (12-24, 크기가 다른 진짜 Go 프로그램 120개 가운데 상류만으로 114개, 이 고침까지 120개) | 자리는 Cortex 1.30.12 의 것. DroidDeck#4706 은 세그먼트 사이만 본다. 빌드 정보로 Go 알아보기와 끝에 붙이기는 #4706 이 해서 우리 것을 지웠고, 코드가 128 MB 를 넘는 프로그램의 먼 연결은 필요한 진짜 프로그램이 없어 지웠다 (12-24) | DroidDeck 이 데이터 세그먼트 뒤에도 붙이면. 이름표는 0.7.0 이하에서 바로 올리는 폰이 없어질 때까지 남긴다 (옛 훅이 끝에 붙인 것을 잘못 고쳐 프로그램이 망가진다) | `test/gosys-far-test.sh` | `dd:hook/go_programs.c` `dd:hook/static_programs.c` `cortex:hook/go_programs.c` `말:go_append_segment` `말:buildinf` |
| U-22 | `patches/pocketop-net-fork.patch` | 훅이 이름을 찾을 때 hosts 의 차례(`get_hosts_nss`)를 잠그지 않고 읽는다 | 한 스레드가 그 잠금을 쥔 순간 다른 스레드가 fork 하면 자식의 `getaddrinfo` 가 영영 멈춤. 드물다: 고치기 전 훅에서 9000번에 8번 (12-22, 서버에서 잼) | DroidDeck#4466 이 들인 잠금 (`g_hosts_nss_mutex`) 에 fork 처리가 없다. #4803 은 다른 잠금(소켓을 기억하는 표)만 고쳤고, 이 패치 없이는 `names-test` 의 두 줄이 늘 진다 (12-24) | 상류가 그 잠금을 없애거나 fork 에서 풀면 (`pthread_atfork` 등): 이 패치 없이 지은 훅으로 `test/names-test.sh` 의 fork 두 줄이 통과하면 지운다 | `test/names-test.sh` | `dd:hook/net.c` `말:g_hosts_nss` `말:nsswitch` `말:atfork` |
| U-24 | `pocketop/uevent.c`, `patches/pocketop-uevent.patch` | 안드로이드가 uevent netlink 소켓을 막으면 조용한 감시를 대신 준다 (묶지 않은 `NETLINK_ROUTE` 소켓) | [F-186](FINDINGS.md#f-186): Chrome 의 Passkey 창이 뜨지 않음 | DroidDeck 의 게스트 훅에는 없음. Steam 세션의 `tools/linuxfs/preload/udevmon.c` 가 같은 일을 한다: 유닉스 소켓 한 쌍에 지어낸 게임패드의 소식을 넣으려고 표와 잠금을 두고 함수 다섯을 거친다. 우리는 넣을 소식이 없어 이미 거치던 `socket`·`bind` 만 쓴다. Cortex 없음 | DroidDeck 의 `tools/nativeguest` 가 막힌 uevent 소켓을 다루거나, Chrome 이 감시 없이도 HID 의 첫 열거를 끝내면 (`hid_service_linux.cc` 의 `if (!watcher_)`) | `test/uevent-test.sh` | `dd:hook/sockets.c` `말:udevmon` `말:uevent` `말:udev monitor` |
| U-25 | `pocketop/webrtc.c`, `patches/pocketop-webrtc.patch` | 안드로이드가 netlink 의 묶기와 `RTM_GETLINK` 를 막으면, 주소의 소식은 `setsockopt` 로 청하고 장치 목록은 훅이 만들어 그 소켓의 받는 줄에 넣는다 | [F-187](FINDINGS.md#f-187): Chrome 의 망 장치 목록이 비어 WebRTC 가 연결되지 않음 | DroidDeck 의 게스트 훅에는 없음. Steam 세션의 `tools/linuxfs/preload/netif.c` 가 같은 일을 한다: netlink 소켓을 모두 유닉스 소켓 한 쌍으로 바꾸고 표와 잠금으로 지키며, 장치는 앱이 적어 준 파일의 하나뿐이고 바뀐 소식은 주지 않는다. 보낼 때 답을 만들어 줄에 넣는 것만 따랐다. Cortex 는 `getifaddrs`·`if_nameindex` 만 (U-14) | DroidDeck 의 `tools/nativeguest` 가 막힌 `RTM_GETLINK` 에 답하거나, Chrome 의 리눅스 판이 netlink 가 막혔을 때 `getifaddrs` 로 물러나면 (`network_interfaces_linux.cc` 의 `GetNetworkList`) | `test/webrtc-test.sh`, `test/webrtc-chrome.sh` | `dd:hook/sockets.c` `cortex:hook/ifaddrs.c` `cortex:hook/sockets.c` `말:netlink` `말:RTM_GETLINK` `말:webrtc` |

## 훅 밖의 우회

| id | 자리 | 무엇을 | 왜 | 상류 상태 | 없앨 조건 | 지울 때 돌릴 시험 | 지켜볼 것 |
|---|---|---|---|---|---|---|---|
| U-20 | `guest/rootfs/usr/local/lib/pocketop/wine/wine` (안) | 모든 Wine 프로그램에 `WINEQT_D3D_NO_VBLANK_THREAD=1` | [F-177](FINDINGS.md#f-177): Qt 6.9 뒤로 만든 Windows 프로그램이 첫 화면 뒤 다시 그리지 않음 | Wine 에 고침이 제안돼 있고 아직 합쳐지지 않았다 (MR 10246, 12-26 에 열려 있음. 12.0-rc3 의 `WaitForVBlank` 도 `E_NOTIMPL`) | 깔리는 Wine 에 그 고침이 들어와 `WINEDEBUG=+dxgi` 에 `WaitForVBlank … stub` 이 없으면 | 폰에서 그 프로그램의 화면이 다시 그려지는지 | `꾸러미:hangover-wine` |
| U-21 | `tools/kwin-build/build.sh`, `android/app/src/main/java/io/github/gjaku1031/pocketop/guest/KwinUpdate.java`, `guest/rootfs/usr/local/sbin/pocketop-kwin-install` | 팩의 `libkwin6` 를 상류 고침(5b20548dcb8e) 하나를 얹어 우리가 지은 것으로 바꾼다 | [F-181](FINDINGS.md#f-181): 전체 화면 프로그램이 버퍼를 돌려받지 못해 멈춤 | KDE 에 고침이 올라가 있다 (KWin 6.7.0). 우분투 26.04 의 6.6.7 과 DroidDeck 의 팩에는 없음 | 팩의 KWin 이 6.7 이상이 되거나 팩이 그 고침을 담으면. 그런 판이 깔린 폰에서는 앱이 저절로 손대지 않으므로 급하지 않다 | `tools/kwin-build/leak-test.sh` (새 팩의 `libkwin6` 로) | `꾸러미:libkwin6` |
| U-23 | `tools/video-decode-build/build.sh`, `tools/video-decode-build/patches/mesa.patch`, `tools/video-decode-build/patches/termux-va.patch` | 영상 해독 드라이버와 데몬에 되돌아가기, 대신 보이기, 기한, 입력 검사, 소켓 권한, HEVC 참조 목록을 짐작하지 않고 슬라이스에 적기, 601 로 읽는 Chrome 에 709 장면을 601 로 고쳐 쓰기를 얹어 우리가 짓는다 | [ADR-0085](adr/0085-guest-video-decode.md), [F-184](FINDINGS.md#f-184), [F-185](FINDINGS.md#f-185): 데몬이 죽거나 장면이 버려지면 영상이 멎거나 오류로 끝남. [F-183](FINDINGS.md#f-183): 옵션 없는 Chrome 의 색이 틀림. [F-189](FINDINGS.md#f-189): 한 장씩 기다리는 프로그램에서 HEVC 가 풀리지 않음 | termux-va·xdesk 모두 없음 (12-22). HEVC 는 xdesk 와 lfdevs 의 Mesa 가 지금도 첫 장들을 쥔다 (12-25). 색은 Chrome 의 main 도 그대로 (12-23) | 상류가 세션이 끊긴 뒤 이어 가기와 기다림의 한도를 들이거나 HEVC 의 첫 장을 쥐지 않게 되면 우리 고침에서 그만큼 뺀다. Chrome 이 제한 범위 709 에 601 을 주지 않게 되면 색 고쳐 쓰기를 뺀다 (안 빼면 거꾸로 틀린다). 고정한 커밋을 올릴 때 본다 | 폰에서 네 코덱 재생 중 데몬 죽이기·하드웨어 막기, 옵션 없는 Chrome 의 색 | `말:termux-va` `말:vaapi` |
| U-26 | `guest/assets/linux/pocketop-desktop.sh` (안), `guest/rootfs/usr/local/lib/pocketop/wine/wine` (안) | 데스크탑과 Wine 의 프로그램에 `ZINK_DEBUG=norp` (zink 의 렌더 패스 추적 끄기) | [F-191](FINDINGS.md#f-191): 추적이 한 칸 밀려 Chrome 의 작은 아이콘이 흰 네모로 나옴 | Mesa 에 고침이 올라가 있다: 26.2.0 의 첫 고침(2c5a2d8b398f)은 경계 하나를 남겼고, 그것을 메우는 고침은 26.2.7 과 26.3.0 에 들어 있다 (소스로만 봄). 우분투 26.04 와 DroidDeck 의 팩은 26.2.4 (12-31) | 팩의 Mesa 가 26.2.7 이상이고, 전에 깐 폰의 Mesa 도 그 판으로 올린 뒤. 지금은 깔 때의 판(26.0.8 등)이 그대로 남으므로 팩만 올랐다고 지우면 안 된다 | `tools/debug/zink-desync.sh` (팩과 같은 Mesa 판으로. 끝 코드 0 이면 지워도 된다) | `꾸러미:mesa-libgallium` |

## 넣지 않기로 한 것 (2026-12-21)

상류에 없다고 우리가 만들지 않는다. 상류가 넣으면 받는다.

- **정적 glibc·musl·Rust 프로그램의 경로**: Cortex 는 실행기가 메모리에 올리며 고친다 (1.30.7). DroidDeck 은 아직이다. 그때까지 이런 프로그램은 게스트 경로를 못 찾을 수 있다.
- **고쳐 쓰지 못한 라이브러리를 seccomp 덫으로 받기**: 서버에서 지어 시험까지 했지만 넣지 않았다. 상류가 같은 방향으로 가면 그것을 받는다.

## 컴포지터와 데스크탑 쪽 코드를 가져올 때

DroidDeck 과 일부러 다르게 둔 것: 데스크탑의 한글은 앱에서 조합해 `pocketop-ime` 로 넣는다 ([ADR-0008](adr/0008-desktop-hangul-ime.md)). 박자는 폰이 아니라 모니터의 것이고 표시 예정 시각은 달지 않는다 ([ADR-0009](adr/0009-frames-to-monitor.md)). 프레임 제한은 끈다 (`nativeSetFpsLimit(-1)`): 켜면 중첩 KWin 의 버퍼 반납이 쌓인다.

- 게스트의 `XDG_RUNTIME_DIR` 를 치우는 코드는 `droiddeck-display-buffers` 소켓을 남겨야 한다. 지우면 zero-copy 가 조용히 꺼진다.
- KWin 이 제한된 프로토콜을 허락하는지는 `/proc/<pid>/exe` 로 정해진다. 훅을 바꾸면 이 값이 진짜 프로그램을 가리키는지 본다.
- 번들 PipeWire 의 환경 변수를 Plasma 세션에 내보내면 plasmashell 이 죽는다.
