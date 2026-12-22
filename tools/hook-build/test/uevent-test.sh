#!/bin/bash
# 안드로이드가 uevent netlink 소켓을 막아도 훅 아래의 udev 감시가 조용히 열리는지 시험 (pocketop/uevent.c, patches/pocketop-uevent.patch, F-186).
# 폰의 SELinux 는 seccomp 로 흉내 낸다 (uevent-test.c 머리). 막지 않은 이 기계에서는 진짜 소켓이 그대로 가는지도 본다.
# 임시 rootfs 는 rootfs.sh 가 만든다.
# usage: tools/hook-build/test/uevent-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
# shellcheck source=tools/hook-build/test/rootfs.sh
. "$(dirname "$0")/rootfs.sh"
make_root
gcc -O2 -o "$root/usr/bin/uevent-test" "$here/uevent-test.c" -pthread
cp "$root/usr/bin/uevent-test" "$root/usr/bin/wine-uevent-test"
gcc -O2 -static -DFILTER -o "$t/uevent-filter" "$here/uevent-test.c"

# check <이름> <막기> <할 일…>: 훅 아래에서 (preload 를 비우면 훅 없이, prog 로 다른 프로그램을)
prog=uevent-test
check() {
  local rc=0 got; wrap=("$t/uevent-filter" "$2")
  got=$(in_guest "/usr/bin/$prog" "${@:3}" 2>&1) || rc=$?
  if [ "$rc" = 0 ]; then echo "ok   $1"; else echo "FAIL $1 (끝 $rc)"; printf '%s\n' "$got" | head -20 | sed 's/^/     | /'; fail=1; fi
}

hooked=$preload
preload=; check "흉내가 폰과 같다: 훅 없이는 uevent 소켓이 EACCES" android refused; preload=$hooked

check "막히면 (EACCES): 감시가 열리고, 묶이지 않고, 조용하고, fd 를 하나만 쓴다" android monitor
check "막히면 (EPERM)" eperm monitor
check "netlink 의 bind 는 열려 있어도 정말 묶지 않는다 (망의 소식이 오지 않는다)" sock monitor
if [ -e /usr/lib/aarch64-linux-gnu/libudev.so.1 ]; then
  cp -L /usr/lib/aarch64-linux-gnu/libudev.so.1 "$lib/"
  check "막히면: 진짜 libudev 의 감시가 열린다 (Chrome·SDL·KDE 의 길)" android libudev
else
  echo "알림: 이 기계에는 libudev 가 없다. 진짜 libudev 로는 보지 못한다"
fi
check "소켓은 열리고 bind 만 막히면: 진짜 소켓인 채 조용하다" bind realbind

check "막지 않으면: 진짜 uevent 소켓이 그대로 묶인다" none real
check "다른 까닭(EPROTONOSUPPORT)의 실패는 그대로" noproto errno 93
check "대신 줄 netlink 도 막히면 EACCES 그대로" nonetlink refused
prog=wine-uevent-test check "Wine 은 막힌 채로 둔다" android refused

check "감시를 연 프로세스의 NETLINK_ROUTE 는 정말 묶인다" sock route ok
check "감시를 연 프로세스의 막힌 NETLINK_ROUTE 는 막힌 그대로" android route denied
check "닫은 번호를 다시 쓴 소켓과 dup 한 감시" sock reuse
check "감시를 연 적 없으면 bind 는 getsockopt 를 부르지 않는다 (Chrome 의 망 프로세스는 부르면 죽는다)" nosockopt plain
check "여러 스레드가 감시를 여닫는 중에 fork 1000번: 자식이 멈추지 않는다" android fork

finish
