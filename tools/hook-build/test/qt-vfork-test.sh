#!/bin/bash
# 옛 커널에서 Qt 프로그램이 자식의 끝을 알게 하는 훅의 고침 시험 (pocketop/qt-vfork.c, patches/pocketop-122-qt-vfork.patch, pocketop#122).
# Qt 대신 같은 차례로 부르는 작은 프로그램을 쓴다 (qt-vfork-test.c). 임시 rootfs 와 옛 커널 흉내는 pidfd-test.sh 와 같다.
# usage: tools/hook-build/test/qt-vfork-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc 와 정적 libc)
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
gcc -O2 -static -o "$t/old-kernel" "$here/old-kernel.c"
# Qt 처럼 라이브러리 안에서 이름을 찾는 것과 같게 PIE 로. 지금 묶기(BIND_NOW)와 늦게 묶기는 재배치의 차례가 달라 둘 다 본다
gcc -O2 -pie -fPIE -Wl,-z,now -o "$root/usr/bin/now" "$here/qt-vfork-test.c"
gcc -O2 -pie -fPIE -Wl,-z,lazy -o "$root/usr/bin/lazy" "$here/qt-vfork-test.c"

fail=0
# check <이름> <기대> <게스트 프로그램> <훅 yes|no> [앞에 붙일 명령…]
check() {
  local name=$1 want=$2 prog=$3 preload=() out rc=0
  [ "$4" = no ] || preload=(LD_PRELOAD="$root/usr/lib/libddnatv-hook.so")
  shift 4
  out=$(env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/$prog" \
    "${preload[@]}" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "$@" "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 "$prog" "$root/usr/bin/$prog" 2>&1) || rc=$?
  if [ "$rc" = 0 ] && [ "$out" = "$want" ]; then echo "ok   $name"; else echo "FAIL $name: 종료 $rc"; printf '%s\n' "$out" | sed 's/^/     | /'; fail=1; fi
}
check "훅이 없으면 옛 커널에서 자식의 끝을 모른다 (고치려는 것)" "vfork 모른다" now no "$t/old-kernel" 22
for p in now lazy; do
  check "플래그를 모르는 커널 (EINVAL, 노트20 의 4.19): fork 로 띄우고 끝을 안다 ($p)" "fork 알았다" $p yes "$t/old-kernel" 22
  # 상류 훅(#3594)이 syscall() 의 waitid(P_PIDFD) 를 늘 EINVAL 로 답해 Qt 는 새 커널에서도 pidfd 를 못 쓴다: 여기서도 fork 여야 한다
  check "새 커널: 훅이 pidfd 를 숨기므로 여기서도 fork 로 띄우고 끝을 안다 ($p)" "fork 알았다" $p yes
done
if [ "$fail" != 0 ]; then echo "qt-vfork-test: 실패" >&2; exit 1; fi
echo "qt-vfork-test: 모두 통과"
