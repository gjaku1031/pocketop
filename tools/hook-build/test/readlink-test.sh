#!/bin/bash
# 훅의 readlink 답 끝에 NUL 이 붙는지 시험 (DroidDeck#3386: 처음에는 당겨 온 패치, 12-20 부터 고정 commit 에 들어 있음. #386).
# 임시 rootfs(이 기계의 ld.so·libc 사본 + 훅 + 시험 프로그램)를 만들어 앱이 게스트를 띄우는 방식(ld.so 로 직접, LD_PRELOAD 훅,
# DDNATV_ROOT·DDNATV_REAL_EXE)대로 돌린다. 보는 것:
#   - /proc/self/exe: 훅이 게스트 경로(/usr/bin/readlink-nul)로 바꿔 준 답 (setup.c copy_guest_exe)
#   - rootfs 안 절대 링크: 훅이 rootfs 접두어를 떼어 준 답 (fileops.c copy_readlink_result)
# usage: tools/hook-build/test/readlink-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
# shellcheck source=tools/hook-build/test/rootfs.sh
. "$(dirname "$0")/rootfs.sh"
make_root
mkdir -p "$root/etc"
gcc -O2 -o "$root/usr/bin/readlink-nul" "$here/readlink-nul.c"
# rootfs 안에서 rootfs 절대 경로를 가리키는 링크: 훅이 접두어를 떼어 짧아진 답을 준다
ln -s "$root/usr/bin/readlink-nul" "$root/etc/abs-link"

# check <이름> <링크> <바라는 답>
check() {
  local out rc=0
  out=$(in_guest /usr/bin/readlink-nul "$2" "$3" 2>&1) || rc=$?
  if [ "$rc" = 0 ]; then echo "ok   $1"; else echo "FAIL $1: 종료 $rc"; printf '%s\n' "$out" | sed 's/^/     | /'; fail=1; fi
}
check "/proc/self/exe 답이 NUL 로 끝남" /proc/self/exe /usr/bin/readlink-nul
check "rootfs 안 절대 링크 답이 NUL 로 끝남" /etc/abs-link /usr/bin/readlink-nul
finish
