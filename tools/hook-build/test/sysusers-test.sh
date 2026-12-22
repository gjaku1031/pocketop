#!/bin/bash
# 훅이 systemd-sysusers 대신 게스트의 /usr/local/lib/pocketop/sysusers 를 띄우는지 시험 (pocketop/sysusers.c, patches/pocketop-167-sysusers.patch).
# 임시 rootfs(이 기계의 ld.so·libc 사본 + 훅 + 시험 프로그램)를 앱이 게스트를 띄우는 방식대로 돌린다 (rootfs.sh).
# 계정을 만드는 일 자체는 tools/rootfs/sysusers_test.py 가 본다.
# usage: tools/hook-build/test/sysusers-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
# shellcheck source=tools/hook-build/test/rootfs.sh
. "$(dirname "$0")/rootfs.sh"
make_root
mkdir -p "$root/usr/local/lib/pocketop"
gcc -O2 -o "$root/usr/bin/caller" "$here/sysusers-test.c"
printf 'must not run\n' > "$root/usr/bin/systemd-sysusers"; chmod 755 "$root/usr/bin/systemd-sysusers"

# check <이름> <exec|spawn> <바라는 종료> <바라는 글>
check() {
  local out rc=0
  out=$(in_guest /usr/bin/caller "$2" 2>&1) || rc=$?
  if [ "$rc" = "$3" ] && [ "$out" = "$4" ]; then echo "ok   $1"; else echo "FAIL $1: 종료 $rc, 글 '$out'"; fail=1; fi
}
for how in exec spawn; do check "$how: 대신할 것이 없으면 아무것도 하지 않고 성공" "$how" 0 ""; done
cp "$root/usr/bin/caller" "$root/usr/local/lib/pocketop/sysusers"
for how in exec spawn; do check "$how: 파이썬이 아직 없으면 아무것도 하지 않고 성공" "$how" 0 ""; done
cp "$root/usr/bin/caller" "$root/usr/bin/python3"
for how in exec spawn; do check "$how: 인자와 끝 코드를 그대로 넘긴다" "$how" 7 "ran 2 dbus.conf"; done
finish
