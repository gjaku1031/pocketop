#!/bin/bash
# 훅이 정적 Go 프로그램에 코드(gosys)를 넣는 자리의 시험 (patches/pocketop-gosys-upstream.patch: Cortex 1.30.9·1.30.11 에서 옮김).
# Go 없이 Go 프로그램 대역(go-far/far.S: Go 의 Syscall6 와 데이터 세그먼트의 빌드 정보, Go 노트는 없음)을 쓴다:
#   - 작은 것(near.ld): 빌드 정보만으로 Go 로 알아보고 고친다. 고친 프로그램은 rootfs 의 /etc/os-release 를 읽는다
#   - 빈틈 앞에 다른 데이터(섹션 헤더 흉내)가 있어도 그 뒤의 0 에 넣고, 그 데이터와 파일 크기는 그대로다 (Cortex#118)
#   - 0 이 모자라면 손대지 않는다
#   - 큰 것(far.ld, 150 MB): Syscall6 에서 128 MB 넘게 떨어져 "adrp/add/br x16" 로 잇는다 (Cortex#112). 다른 데이터가 낀 것도
#   - 두 번째 실행은 파일을 바꾸지 않고, DDNATV_NO_GOSYS=1 은 바이트 하나 다르지 않게 되돌린다
# 큰 것은 성긴 파일로 둔다 (가상 머신의 /tmp 는 메모리다).
# usage: tools/hook-build/test/gosys-far-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
root=$t/root; lib=$root/usr/lib/aarch64-linux-gnu
mkdir -p "$lib" "$root/usr/bin" "$root/etc" "$root/tmp" "$root/home/ubuntu"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
mark='PRETTY_NAME="Pocketop gosys 시험 루트"'
printf '%s\n' "$mark" > "$root/etc/os-release"

gcc -O2 -Wall -o "$root/usr/bin/launcher" "$here/gosys-far-test.c"
gcc -O2 -Wall -o "$t/tool" "$here/gosys-far-test.c"
link() { gcc -nostdlib -static -Wl,-T,"$here/go-far/$1" -Wl,-z,max-page-size=65536 -o "$2" "$here/go-far/far.S" 2>&1 | grep -v 'build-id' || true; }
link near.ld "$t/near"
link far.ld "$t/far.full"
cp --sparse=always "$t/far.full" "$t/far"; rm -f "$t/far.full"

# 훅이 실린 부모(launcher)가 rootfs 안의 프로그램을 띄운다: 앱이 게스트를 띄우는 방식 (rawsys-test.sh 와 같다)
guest() {
  local extra=() re='^[A-Za-z_][A-Za-z0-9_]*='
  while [[ ${1:-} =~ $re ]]; do extra+=("$1"); shift; done
  (cd "$root/home/ubuntu" && timeout 60 env -i PATH=/usr/bin:/bin HOME=/home/ubuntu DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root/usr/bin/launcher" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 "${extra[@]}" \
    "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 launcher "$root/usr/bin/launcher" exec "$@" 2>&1)
}

fail=0
ok() { echo "ok   $1"; }
bad() { echo "FAIL $1"; fail=1; }
check() { local name=$1; shift; if "$@" >/dev/null 2>&1; then ok "$name"; else bad "$name"; fi; }
sees_root() { [[ $(guest "$@") == *"$mark"* ]]; }
misses_root() { ! sees_root "$@"; }
# Syscall6 의 svc 와 그 앞 두 자리를 디스어셈블한다 (150 MB 를 다 풀지 않게 그 자리만)
site() {
  local s6; s6=$(nm "$1" | awk '$3 == "Syscall6" { print $1 }')
  objdump -d --start-address=$((0x$s6 + 20)) --stop-address=$((0x$s6 + 32)) "$1"
}
is_far() { site "$1" | grep -qE 'br[[:space:]]+x16'; }
is_near() { site "$1" | grep -qE "$(printf '\tb\t')[0-9a-f]+ <"; }

# 한 사례: <이름> <원본> <프로그램 이름> <바라는 연결: near|far> [다른 데이터의 시작 길이]
case_() {
  local name=$1 src=$2 prog=$3 want=$4 junk_at=${5:-} junk_len=${6:-}
  local p=$root/usr/bin/$prog
  cp --sparse=always "$src" "$p"
  [ -n "$junk_at" ] && "$t/tool" pad "$p" "$junk_at" "$junk_len"
  cp --sparse=always "$p" "$t/$prog.before"
  check "$name: 고치기 전(DDNATV_NO_GOSYS=1)에는 rootfs 를 못 본다 (대조)" misses_root DDNATV_NO_GOSYS=1 "/usr/bin/$prog"
  check "$name: 그동안 파일은 그대로" cmp -s "$p" "$t/$prog.before"
  check "$name: 훅이 띄우면 rootfs 를 본다" sees_root "/usr/bin/$prog"
  check "$name: 파일을 고쳤다" bash -c "! cmp -s '$p' '$t/$prog.before'"
  check "$name: 크기는 그대로" test "$(stat -c %s "$p")" = "$(stat -c %s "$t/$prog.before")"
  if [ "$want" = far ]; then check "$name: Syscall6 자리는 br x16 (먼 연결)" is_far "$p"
  else check "$name: Syscall6 자리는 b (가까운 연결)" is_near "$p"; fi
  [ -n "$junk_at" ] && check "$name: 빈틈 앞의 다른 데이터는 그대로" cmp -s -n "$junk_len" -i "$junk_at:$junk_at" "$p" "$t/$prog.before"
  cp --sparse=always "$p" "$t/$prog.once"
  check "$name: 다시 띄워도 rootfs 를 보고" sees_root "/usr/bin/$prog"
  check "$name: 파일은 더 바뀌지 않는다" cmp -s "$p" "$t/$prog.once"
  check "$name: DDNATV_NO_GOSYS=1 로 띄우면 rootfs 를 못 보고" misses_root DDNATV_NO_GOSYS=1 "/usr/bin/$prog"
  check "$name: 파일은 바이트 하나 다르지 않게 돌아온다" cmp -s "$p" "$t/$prog.before"
  rm -f "$p" "$t/$prog.before" "$t/$prog.once"
}

read -r gstart glen < <("$t/tool" gap "$t/near")
echo "     (작은 대역: 빈틈 $glen 바이트, 파일의 $gstart 부터)"
case_ "작은 Go (빌드 정보만)" "$t/near" near near
case_ "작은 Go, 빈틈 앞 4300 바이트" "$t/near" near-meta1 near "$gstart" 4300
case_ "작은 Go, 빈틈 앞 15000 바이트" "$t/near" near-meta2 near "$gstart" 15000
# 0 이 넣는 코드보다 적게 남은 것: 손대지 않는다
cp "$t/near" "$root/usr/bin/near-full"
"$t/tool" pad "$root/usr/bin/near-full" "$gstart" $((glen - 8000))
cp "$root/usr/bin/near-full" "$t/near-full.before"
check "자리가 모자란 Go: 띄워도 (rootfs 는 못 보고)" misses_root "/usr/bin/near-full"
check "자리가 모자란 Go: 파일은 그대로" cmp -s "$root/usr/bin/near-full" "$t/near-full.before"

read -r fstart flen < <("$t/tool" gap "$t/far")
echo "     (큰 대역: 코드 150 MB, 빈틈 $flen 바이트)"
case_ "큰 Go (128 MB 밖)" "$t/far" far far
case_ "큰 Go, 빈틈 앞 5000 바이트" "$t/far" far-meta far "$fstart" 5000

[ "$fail" = 0 ] || { echo "gosys-far-test: 실패" >&2; exit 1; }
echo "gosys-far-test: 모두 통과"
