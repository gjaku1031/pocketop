#!/bin/bash
# 숨었다 바로 다시 뜬 창의 포커스를 Qt 가 놓치지 않게 하는 훅의 고침 시험 (deck/qt-focus.c, patches/deck-147-qt-focus.patch, pocketop#147).
# Qt 대신 이름과 차례가 같은 작은 라이브러리 둘을 쓴다 (qt-focus-gui.c, qt-focus-wayland.c). 임시 rootfs 는 qt-vfork-test.sh 와 같다.
# 진짜 Qt 에 이 이름들이 있는지는 보지 못한다: 게스트의 Qt 가 오르면 tools/rootfs/libreoffice-ext-test.sh 로 본다
# usage: tools/hook-build/test/qt-focus-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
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
# 진짜 Qt 처럼 이름에 판을 붙인다: 훅의 이름에는 판이 없다
for v in 5 6; do
  gui=libQt${v}Gui.so.$v wl=libQt${v}WaylandClient.so.$v
  printf 'Qt_%s { global: *; };\n' $v > "$t/qt.map"
  gcc -O2 -shared -fPIC -Wl,-soname,$gui -Wl,--version-script="$t/qt.map" -o "$lib/$gui" "$here/qt-focus-gui.c"
  gcc -O2 -fno-optimize-sibling-calls -shared -fPIC -Wl,-soname,$wl -o "$lib/$wl" "$here/qt-focus-wayland.c" "$lib/$gui"
done
gcc -O2 -o "$root/usr/bin/qt-focus-test" "$here/qt-focus-test.c"

fail=0
# check <이름> <기대> <훅 yes|no> <global|local> <Qt 의 판>
check() {
  local preload=() out rc=0
  [ "$3" = no ] || preload=(LD_PRELOAD="$root/usr/lib/libddnatv-hook.so")
  out=$(env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/qt-focus-test" \
    "${preload[@]}" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 qt-focus-test "$root/usr/bin/qt-focus-test" "$4" "$5" 2>&1) || rc=$?
  if [ "$rc" = 0 ] && [ "$out" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: 종료 $rc, 바라는 것 '$2'"; printf '%s\n' "$out" | sed 's/^/     | /'; fail=1; fi
}
check "훅이 없으면 바로 다시 뜬 창이 포커스를 잃는다 (고치려는 것)" "없음 그대로 맞음 0" no local 6
check "훅이 있으면 포커스가 돌아오고 다른 자리의 답은 그대로다" "있음 그대로 맞음 0" yes local 6
check "Qt 가 모두에게 보이게 올라와도 같다" "있음 그대로 맞음 0" yes global 6
check "Qt 5 프로그램도 제 Qt 의 답을 받는다" "있음 그대로 맞음 0" yes local 5
if [ "$fail" != 0 ]; then echo "qt-focus-test: 실패" >&2; exit 1; fi
echo "qt-focus-test: 모두 통과"
