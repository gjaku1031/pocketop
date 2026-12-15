#!/bin/bash
# 훅이 systemd-sysusers 대신 게스트의 /usr/local/lib/pocketop/sysusers 를 띄우는지 시험 (pocketop/sysusers.c, patches/pocketop-167-sysusers.patch, pocketop#167).
# 임시 rootfs(이 기계의 ld.so·libc 사본 + 훅 + 시험 프로그램)를 앱이 게스트를 띄우는 방식대로 돌린다 (readlink-test.sh 와 같다).
# 계정을 만드는 일 자체는 tools/rootfs/sysusers_test.py 가 본다.
# usage: tools/hook-build/test/sysusers-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
root=$t/root; lib=$root/usr/lib/aarch64-linux-gnu
mkdir -p "$lib" "$root/usr/bin" "$root/usr/local/lib/pocketop" "$root/tmp"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
gcc -O2 -o "$root/usr/bin/caller" "$here/sysusers-test.c"
printf 'must not run\n' > "$root/usr/bin/systemd-sysusers"; chmod 755 "$root/usr/bin/systemd-sysusers"

fail=0
# check <이름> <exec|spawn> <바라는 종료> <바라는 글>
check() {
  local out rc=0
  out=$(env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/caller" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 caller "$root/usr/bin/caller" "$2" 2>&1) || rc=$?
  if [ "$rc" = "$3" ] && [ "$out" = "$4" ]; then echo "ok   $1"; else echo "FAIL $1: 종료 $rc, 글 '$out'"; fail=1; fi
}
for how in exec spawn; do check "$how: 대신할 것이 없으면 아무것도 하지 않고 성공" "$how" 0 ""; done
cp "$root/usr/bin/caller" "$root/usr/local/lib/pocketop/sysusers"
for how in exec spawn; do check "$how: 파이썬이 아직 없으면 아무것도 하지 않고 성공" "$how" 0 ""; done
cp "$root/usr/bin/caller" "$root/usr/bin/python3"
for how in exec spawn; do check "$how: 인자와 끝 코드를 그대로 넘긴다" "$how" 7 "ran 2 dbus.conf"; done
if [ "$fail" != 0 ]; then echo "sysusers-test: 실패" >&2; exit 1; fi
echo "sysusers-test: 모두 통과"
