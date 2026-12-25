#!/bin/bash
# Qt 프로그램이 자식의 끝을 아는지 (F-111). 상류가 푼 것(DroidDeck#4760, hook/borrowed.c)을 계속 본다: vfork 한 자식이 단
# SIGCHLD 처리기를 훅이 부모에게 넘긴다. 그전에는 훅이 Qt 에게 fork 를 쓰게 했다 (없앤 U-06).
# Qt 대신 같은 차례로 부르는 작은 프로그램을 쓴다 (qt-vfork-test.c). 임시 rootfs 는 rootfs.sh 가 만들고, 옛 커널 흉내는 pidfd-test.sh 와 같다.
# usage: tools/hook-build/test/qt-vfork-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc 와 정적 libc)
set -euo pipefail
# shellcheck source=tools/hook-build/test/rootfs.sh
. "$(dirname "$0")/rootfs.sh"
make_root
gcc -O2 -static -o "$t/old-kernel" "$here/old-kernel.c"
# Qt 처럼 라이브러리 안에서 이름을 찾는 것과 같게 PIE 로. 지금 묶기(BIND_NOW)와 늦게 묶기는 재배치의 차례가 달라 둘 다 본다
gcc -O2 -pie -fPIE -Wl,-z,now -o "$root/usr/bin/now" "$here/qt-vfork-test.c"
gcc -O2 -pie -fPIE -Wl,-z,lazy -o "$root/usr/bin/lazy" "$here/qt-vfork-test.c"

# check <이름> <기대> <게스트 프로그램> <훅 yes|no> [앞에 붙일 명령…]
check() {
  local name=$1 want=$2 prog=$3 preload=$preload out rc=0
  [ "$4" != no ] || preload=
  shift 4
  local wrap=("$@")
  out=$(in_guest "/usr/bin/$prog" 2>&1) || rc=$?
  if [ "$rc" = 0 ] && [ "$out" = "$want" ]; then echo "ok   $name"; else echo "FAIL $name: 종료 $rc"; printf '%s\n' "$out" | sed 's/^/     | /'; fail=1; fi
}
check "훅이 없으면 옛 커널에서 자식의 끝을 모른다 (고치려는 것)" "vfork 모른다" now no "$t/old-kernel" 22
for p in now lazy; do
  check "플래그를 모르는 커널 (EINVAL, 4.19): vfork 그대로 띄우고 끝을 안다 ($p)" "vfork 알았다" $p yes "$t/old-kernel" 22
  # 상류 훅(#3594)이 syscall() 의 waitid(P_PIDFD) 를 늘 EINVAL 로 답해 Qt 는 새 커널에서도 pidfd 를 못 쓴다
  check "새 커널: 훅이 pidfd 를 숨겨도 vfork 그대로 띄우고 끝을 안다 ($p)" "vfork 알았다" $p yes
done
finish
