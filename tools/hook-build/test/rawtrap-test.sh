#!/bin/bash
# 훅의 "직접 부른 경로 시스템 콜 덫"(patches/pocketop-308-bun-rawtrap.patch, #308) 시험.
# 임시 폴더에 작은 rootfs(이 기계의 ld.so·libc 사본 + 훅 + 시험 프로그램)를 만들고, 앱이 게스트를 띄우는 방식
# (ld.so 로 직접 실행, LD_PRELOAD 훅, DDNATV_ROOT)대로 돌린다. 폰도 진짜 Bun 도 없이 보는 것:
#   - Bun 노트가 있는 PIE 아닌 실행 파일이 직접 부른 openat·newfstatat·faccessat 이 rootfs 경로로 바뀐다 (스레드 포함)
#   - 노트가 없거나 DDNATV_NO_RAWTRAP=1 이면 걸지 않는다
#   - 덫을 물려받은 자손: 훅이 실린 동적 프로그램은 그대로 처리되고, 코드가 덫 범위와 겹치는 정적 프로그램은 띄우지 않는다
#   - 부모가 SIGSYS 를 막은 채 exec 해도(마스크는 exec 를 넘어 물려온다) 덫이 걸린 프로세스가 SIGSYS 를 풀어 죽지 않는다
# usage: tools/hook-build/test/rawtrap-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc 와 정적 libc)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }
[ ! -e /rawtrap-only ] || { echo "이 기계에 /rawtrap-only 가 있어 시험할 수 없다" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
root=$t/root; lib=$root/usr/lib/aarch64-linux-gnu
mkdir -p "$lib" "$root/usr/bin" "$root/rawtrap-only" "$root/tmp"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
printf 'in-root\n' > "$root/rawtrap-only/marker"
umask 022

gcc -O2 -no-pie -o "$root/usr/bin/bunlike" "$here/rawtrap-test.c" -lpthread
gcc -O2 -no-pie -DNO_NOTE -o "$root/usr/bin/plain" "$here/rawtrap-test.c" -lpthread
# 정적 프로그램 둘: bunlike 의 코드가 놓인 주소에 겹치게 링크한 것과 먼 주소에 링크한 것
code=$(readelf -lW "$root/usr/bin/bunlike" | awk '$1 == "LOAD" && /R E/ { print $3; exit }')
[ -n "$code" ] || { echo "bunlike 의 실행 세그먼트 주소를 못 읽음" >&2; exit 1; }
gcc -O2 -static -no-pie -Wl,-Ttext-segment="$(printf '0x%x' $((code & ~0xffff)))" -o "$root/usr/bin/static-overlap" "$here/rawtrap-static.c"
gcc -O2 -static -no-pie -Wl,-Ttext-segment=0x40000000 -o "$root/usr/bin/static-far" "$here/rawtrap-static.c"
# SIGSYS 를 막고 exec 하는 정적 런처: 덫 범위 밖 주소라 덫을 물려받은 프로세스에서도 띄울 수 있다
gcc -O2 -static -no-pie -Wl,-Ttext-segment=0x40000000 -o "$root/usr/bin/sigsys-blocked" "$here/sigsys-blocked.c"

gcc -O2 -static -o "$t/android-filter" "$here/android-filter.c"

# 게스트 프로그램 띄우기: guest [K=V…] <게스트 경로> [인자…]. wrap 이 있으면 그 프로그램 아래에서 (안드로이드 필터 흉내)
wrap=()
guest() {
  local extra=() re='^[A-Za-z_][A-Za-z0-9_]*='
  while [[ ${1:-} =~ $re ]]; do extra+=("$1"); shift; done
  local prog=$1; shift
  env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root$prog" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 "${extra[@]}" \
    "${wrap[@]}" "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 "${prog##*/}" "$root$prog" "$@"
}

fail=0
# expect <이름> <바라는 종료 코드> <출력에 있어야 할 글> -- <guest 인자…>
expect() {
  local name=$1 want_rc=$2 want_text=$3; shift 4
  local out rc=0
  out=$(guest "$@" 2>&1) || rc=$?
  if [ "$rc" = "$want_rc" ] && [[ $out == *"$want_text"* ]]; then
    echo "ok   $name"
  else
    echo "FAIL $name: 종료 $rc (바라는 값 $want_rc), 출력에 '$want_text' 가 있어야 함"; printf '%s\n' "$out" | sed 's/^/     | /'
    fail=1
  fi
}

suite() {
  rm -f "$root"/rawtrap-only/made-* "$root/tmp/rawtrap.log"
  expect "Bun 노트: 직접 부른 경로 호출이 rootfs 로" 0 "ok" -- /usr/bin/bunlike paths
  local who
  for who in main thread; do
    [ "$(cat "$root/rawtrap-only/made-$who" 2>/dev/null)" = made ] || { echo "FAIL 만든 파일이 rootfs 에 없음: made-$who"; fail=1; }
  done
  expect "노트 없음: 걸지 않음" 0 "ok" -- /usr/bin/plain untrapped
  expect "DDNATV_NO_RAWTRAP=1: 걸지 않음" 0 "ok" -- DDNATV_NO_RAWTRAP=1 /usr/bin/bunlike untrapped
  local log=$root/tmp/rawtrap.log
  expect "DDNATV_RAWTRAP_LOG" 0 "ok" -- DDNATV_RAWTRAP_LOG=/tmp/rawtrap.log /usr/bin/bunlike paths
  if ! { grep -qs ' install .* rc=0$' "$log" && grep -qs ' trap nr=56 ret=[0-9]* /rawtrap-only/marker$' "$log"; }; then
    echo "FAIL 로그에 설치·덫 줄이 없음: $(head -c 300 "$log" 2>/dev/null || true)"; fail=1
  fi
  expect "자손(훅 실린 동적): 물려받은 덫을 처리" 0 "ok" -- /usr/bin/bunlike exec /usr/bin/plain paths
  expect "자손(정적, 먼 주소): 덫을 물려받고도 돈다" 0 "static ok filters=" -- /usr/bin/bunlike exec /usr/bin/static-far
  # 런처는 훅이 없어 게스트 경로를 모른다: 앱처럼 ld.so 로 직접 띄운다 (환경은 훅이 넘긴 그대로)
  expect "손자(훅 실린 동적): SIGSYS 가 막힌 채 떠도 물려받은 덫을 처리" 0 "ok" -- /usr/bin/bunlike exec /usr/bin/sigsys-blocked \
    "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 plain "$root/usr/bin/plain" paths
  expect "자손(정적, 겹침): 띄우지 않음" 126 "띄우지 않음" -- /usr/bin/bunlike exec /usr/bin/static-overlap
  expect "손자(정적, 겹침): 환경을 비워도 범위가 따라감" 126 "띄우지 않음" -- /usr/bin/bunlike exec-noenv /usr/bin/plain exec /usr/bin/static-overlap
  expect "덫이 없으면 겹치는 정적 프로그램도 돈다" 0 "static ok filters=" -- /usr/bin/plain exec /usr/bin/static-overlap
}

echo "== 필터 없는 프로세스에서"
suite
echo "== 안드로이드 앱 필터 흉내 아래에서 (android-filter)"
wrap=("$t/android-filter")
suite
echo "== SIGSYS 를 막고 exec 하는 정적 런처 아래에서 (sigsys-blocked)"
wrap=("$root/usr/bin/sigsys-blocked")
suite

if [ "$fail" != 0 ]; then echo "rawtrap-test: 실패" >&2; exit 1; fi
echo "rawtrap-test: 모두 통과"
