#!/bin/bash
# DroidDeck 게스트 hook(libddnatv-hook.so)을 빌드. aarch64 리눅스의 gcc 로, 또는 CROSS_COMPILE=aarch64-linux-gnu- 면 교차 gcc 로.
# usage: build-hook.sh <DroidDeck 저장소> <출력 .so>
# - GCC 15 의 새 경고(-Werror)를 끈다
# - glibc 2.43 이 fcntl.h 에 openat2 를 선언해 hook 의 openat2 정의와 충돌 → hook 컴파일 때만 이름을 바꿔 미리 포함(pre.h)
# - patches/*.patch: 고정 commit 뒤의 상류 고침 가운데 그것만 당겨 온 것 (#330). 상류 저장소는 건드리지 않고 사본에 얹는다.
#   고정 commit 이 이미 담고 있으면 건너뛰고 지우라고 알린다. 얹지도 되돌리지도 못하면 멈춘다.
#   patches/pocketop-*.patch 는 상류에 없는 Pocketop 의 고침이다. 하나하나가 왜 있고 상류의 무엇이 바뀌면 지우는지는 docs/UPSTREAM.md.
#   pocketop/rawsys.c + patches/pocketop-rawsys.patch 는 프로그램이 직접 부르는 경로 시스템 콜(Bun·rustix·Zig)을 받는다: Cortex 의 방식(F-37). 시험은 test/rawsys-test.sh.
#   지금은 당겨 온 상류 고침이 없다 (12-20 에 고정 commit 을 상류 main 으로 올려 셋 다 들어갔다). test/readlink-test.sh 는 그 가운데
#   readlink 답 끝의 NUL(DroidDeck#3386, #386)을 계속 본다. test/qt-vfork-test.sh 도 그렇다: Qt 가 자식의 끝을 아는 것(F-111)은 DroidDeck#4760 이 한다.
#   pocketop-glibc-repatch-off.patch 는 상류의 libc 다시 패치(DroidDeck#4030)를 끈다: 우리는 ADR-0004 의 apt 훅이 한다.
#   훅의 net.c 가 tools/linuxfs/preload/guest_dns.h 를 부른다 (DroidDeck#4013, 이름 찾기를 앱의 소켓에 묻는다). 그래서 그 파일도 옮긴다.
#   posix_shm.c 가 부르는 named_semaphores.h 도 같은 폴더에 있다 (DroidDeck#3540 이 훅 안의 코드를 그리로 옮겼다).
#   앱 쪽 소켓은 android/app/.../pocketop/guest/GuestNames.java.
#   pocketop/names.c + patches/pocketop-names.patch 는 앱의 소켓이 없을 때 localhost 를 망 없이 답하고 (hosts 는 상류가 읽는다), 답을 기다리는 기한을 5초로 늘린다.
#   pocketop-net-fork.patch 는 다른 스레드가 이름을 찾는 중에 fork 한 자식의 getaddrinfo 가 멈추지 않게 한다. 둘의 시험은 test/names-test.sh.
#   pocketop/signal-locks.c + pocketop/real-names.c + patches/pocketop-signal-locks.patch 는 시그널 처리기에서 파일을 여닫는 프로그램이 훅의 자물쇠에 스스로 걸려 멎지 않게 한다. 시험은 test/signal-locks-test.sh.
#   pocketop/signal-room*.c + patches/pocketop-signal-room.patch 는 시그널 처리기에서 프로그램을 띄우는 프로그램이 훅 안의 malloc 에 걸려 멎거나 죽지 않게 한다 (U-29). 시험은 test/exec-signal-test.sh.
#   patches/pocketop-stale-links.patch 는 흉내 낸 하드 링크의 표가 틀려 상관없는 두 파일이 서로의 링크로 보이지 않게 한다 (U-28). 위의 패치가 고친 자리에 얹으므로 이름이 그 뒤다. 시험은 test/stale-links-test.sh.
#   pocketop/*.c 는 상류에 없는 Pocketop 의 새 파일: 사본의 hook/pocketop/ 에 넣고, pocketop-*.patch 가 부르는 줄만 단다 (#420 T3).
#   pocketop/camera.c + patches/pocketop-420-camera.patch 는 게스트 Chrome 의 웹캠이 되는 가짜 V4L2 장치 /dev/video0 (#420). 시험은 test/camera-test.sh.
#   pocketop/pidfd.c 는 옛 커널의 ghostty(#59). 시험은 test/pidfd-test.sh.
#   pocketop/qt-focus.c 는 숨었다 바로 다시 뜬 창의 포커스를 Qt 가 놓쳐 한글만 안 쳐지는 것. 시험은 test/qt-focus-test.sh.
#   pocketop/ghostty-pool.c 는 ghostty 1.3 이 머신에 처음 붙을 때 죽는 것. 시험은 test/ghostty-pool-test.sh.
#   pocketop/gettext.c 는 gettext 가 번역을 게스트에서 찾게 한다. 시험은 test/gettext-test.sh.
#   pocketop/long-sock.c 는 긴 유닉스 소켓 이름도 제 이름의 자리에 파일로 있게 한다. 시험은 test/long-sock-test.sh.
#   pocketop-166-sendto.patch 는 sendto·sendmsg 의 유닉스 소켓 경로, pocketop-166-gosys.patch 는 정적 Go 프로그램에 넣는 코드의 유닉스 소켓.
#   시험은 test/long-sock-test.sh, test/gosys-sock-test.sh.
#   pocketop-gosys-upstream.patch 는 정적 Go 프로그램의 빈칸이 모자랄 때 코드를 데이터 세그먼트 뒤에도 붙인다 (Cortex 1.30.12 의 자리).
#   시험은 test/gosys-far-test.sh (대역 test/go-far/ 는 Cortex 의 tests/go/far).
#   pocketop/getcwd.c 는 현재 폴더를 게스트 경로로 답한다. 시험은 test/getcwd-test.sh.
#   pocketop/sysusers.c 는 systemd-sysusers 대신 게스트의 계정 만들기를 띄운다. 시험은 test/sysusers-test.sh.
#   pocketop/openat2.c 는 안드로이드가 막는 openat2 의 RESOLVE_BENEATH 를 걸어서 지킨다: 우분투의 tar(guest-tar, F-11). 시험은 test/openat2-test.sh.
#   pocketop/ifaddrs.c + patches/pocketop-ifaddrs.patch 는 안드로이드가 막은 netlink 대신 망 장치 목록과 /proc/net/route 를 준다(F-174). 시험은 test/ifaddrs-test.sh.
#   pocketop/uevent.c + patches/pocketop-uevent.patch 는 안드로이드가 막은 uevent netlink 대신 조용한 감시를 준다: Chrome 의 Passkey 창(F-186). 시험은 test/uevent-test.sh.
#   pocketop/webrtc.c + patches/pocketop-webrtc.patch 는 안드로이드가 막은 netlink 의 묶기와 장치 목록을 대신한다: Chrome 의 WebRTC(F-187). 시험은 test/webrtc-test.sh, 진짜 Chrome 으로는 test/webrtc-chrome.sh.
set -euo pipefail
dd=${1:?DroidDeck repo}; out=${2:?output .so}
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
bin=$tmp/bin; src=$tmp/src; mkdir -p "$bin" "$src/tools"
# 상류 build.sh 가 부르는 aarch64-linux-gnu-* 이름을 우리가 쓸 도구로 잇는다 (교차 도구는 이름이 같으므로 절대 경로로)
tool() { command -v "${CROSS_COMPILE:-}$1" || { echo "${CROSS_COMPILE:-}$1 이 없음" >&2; exit 1; }; }
gcc=$(tool gcc)
for t in ld objcopy nm objdump strip; do path=$(tool "$t"); printf '#!/bin/sh\nexec %s "$@"\n' "$path" > "$bin/aarch64-linux-gnu-$t"; done
cat > "$bin/aarch64-linux-gnu-gcc" <<W
#!/bin/sh
case "\$*" in *ddnatv-hook.c*) exec $gcc -include $here/pre.h "\$@" -Wno-error ;; esac
exec $gcc "\$@" -Wno-error
W
chmod +x "$bin"/*
cp -a "$dd/tools/nativeguest" "$src/tools/"
mkdir -p "$src/tools/linuxfs/preload"
cp "$dd/tools/linuxfs/preload/guest_dns.h" "$dd/tools/linuxfs/preload/named_semaphores.h" "$src/tools/linuxfs/preload/"
mkdir -p "$src/tools/nativeguest/hook/pocketop"
cp "$here"/pocketop/*.c "$src/tools/nativeguest/hook/pocketop/"
for p in "$here"/patches/*.patch; do
  [ -e "$p" ] || continue
  if patch -d "$src" -p1 -s -f --dry-run < "$p" >/dev/null 2>&1; then
    patch -d "$src" -p1 -s -f --no-backup-if-mismatch < "$p"; echo "patch: $(basename "$p")"
  elif patch -d "$src" -p1 -s -f -R --dry-run < "$p" >/dev/null 2>&1; then
    echo "patch: $(basename "$p") 는 고정 commit 에 이미 들어 있다 — tools/hook-build/patches 에서 지운다" >&2
  else
    echo "patch: $(basename "$p") 를 얹지 못함 — 고정 commit 의 상류 코드가 바뀌었다" >&2; exit 1
  fi
done
PATH=$bin:$PATH bash "$src/tools/nativeguest/build.sh" "$out"
echo "built $out"
