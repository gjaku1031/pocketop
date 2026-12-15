#!/bin/bash
# 옛 커널에서 ghostty 의 pidfd 호출을 훅이 대신 답하는지 시험 (pocketop/pidfd.c, patches/pocketop-59-pidfd.patch, #59).
# 임시 rootfs(이 기계의 ld.so·libc 사본 + 훅 + 시험 프로그램)를 앱이 게스트를 띄우는 방식대로 돌린다. 옛 커널은 seccomp 로 흉내 낸다 (old-kernel.c).
# usage: tools/hook-build/test/pidfd-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc 와 정적 libc)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
root=$t/root; lib=$root/usr/lib/aarch64-linux-gnu
mkdir -p "$lib" "$root/usr/bin" "$root/tmp"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
# 1.4 라고 적는다: 쓰기 칸 모음이 없는 프로그램이라, 아니면 pocketop/ghostty-pool.c 가 한 줄 알린다 (pocketop#150)
gcc -O2 -pie -fPIE -Wl,--package-metadata='{"version":"1.4.0"}' -o "$root/usr/bin/ghostty" "$here/pidfd-test.c"
cp "$root/usr/bin/ghostty" "$root/usr/bin/other"
gcc -O2 -static -o "$t/old-kernel" "$here/old-kernel.c"

fail=0
# check <이름> <게스트 프로그램> <answered|refused> [앞에 붙일 명령…]
check() {
  local name=$1 prog=$2 want=$3 out rc=0; shift 3
  out=$(env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/$prog" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "$@" "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 "$prog" "$root/usr/bin/$prog" "$want" 2>&1) || rc=$?
  if [ "$rc" = 0 ] && [ "$out" = ok ]; then echo "ok   $name"; else echo "FAIL $name: 종료 $rc"; printf '%s\n' "$out" | sed 's/^/     | /'; fail=1; fi
}
check "플래그를 모르는 커널 (EINVAL, 노트20 의 4.19)" ghostty answered "$t/old-kernel" 22
check "pidfd_open 이 없거나 막힌 커널 (ENOSYS)" ghostty answered "$t/old-kernel" 38
check "다른 프로그램은 건드리지 않음" other refused "$t/old-kernel" 22
check "새 커널에서는 커널이 답함" ghostty answered
if [ "$fail" != 0 ]; then echo "pidfd-test: 실패" >&2; exit 1; fi
echo "pidfd-test: 모두 통과"
