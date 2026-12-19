#!/bin/bash
# 훅의 readlink 답 끝에 NUL 이 붙는지 시험 (DroidDeck#3386: 처음에는 당겨 온 패치, 12-20 부터 고정 commit 에 들어 있음. #386).
# 임시 rootfs(이 기계의 ld.so·libc 사본 + 훅 + 시험 프로그램)를 만들어 앱이 게스트를 띄우는 방식(ld.so 로 직접, LD_PRELOAD 훅,
# DDNATV_ROOT·DDNATV_REAL_EXE)대로 돌린다. 보는 것:
#   - /proc/self/exe: 훅이 게스트 경로(/usr/bin/readlink-nul)로 바꿔 준 답 (setup.c copy_guest_exe)
#   - rootfs 안 절대 링크: 훅이 rootfs 접두어를 떼어 준 답 (fileops.c copy_readlink_result)
# usage: tools/hook-build/test/readlink-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
root=$t/root; lib=$root/usr/lib/aarch64-linux-gnu
mkdir -p "$lib" "$root/usr/bin" "$root/etc" "$root/tmp"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
gcc -O2 -o "$root/usr/bin/readlink-nul" "$here/readlink-nul.c"
# rootfs 안에서 rootfs 절대 경로를 가리키는 링크: 훅이 접두어를 떼어 짧아진 답을 준다
ln -s "$root/usr/bin/readlink-nul" "$root/etc/abs-link"

fail=0
# check <이름> <링크> <바라는 답>
check() {
  local out rc=0
  out=$(env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/readlink-nul" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 readlink-nul "$root/usr/bin/readlink-nul" "$2" "$3" 2>&1) || rc=$?
  if [ "$rc" = 0 ]; then echo "ok   $1"; else echo "FAIL $1: 종료 $rc"; printf '%s\n' "$out" | sed 's/^/     | /'; fail=1; fi
}
check "/proc/self/exe 답이 NUL 로 끝남" /proc/self/exe /usr/bin/readlink-nul
check "rootfs 안 절대 링크 답이 NUL 로 끝남" /etc/abs-link /usr/bin/readlink-nul
if [ "$fail" != 0 ]; then echo "readlink-test: 실패" >&2; exit 1; fi
echo "readlink-test: 모두 통과"
