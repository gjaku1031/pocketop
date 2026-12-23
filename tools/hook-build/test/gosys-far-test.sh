#!/bin/bash
# 훅이 정적 Go 프로그램에 코드(gosys)를 넣는 자리의 시험 (상류 DroidDeck#4706, patches/pocketop-gosys-upstream.patch).
# Go 없이 Go 프로그램 대역(go-far/far.S: Go 의 Syscall6 와 .go.buildinfo 섹션, Go 노트는 없음)을 쓴다:
#   - 작은 것(near.ld): 빌드 정보만으로 Go 로 알아보고, 빈칸에 넣는다. 고친 프로그램은 rootfs 의 /etc/os-release 를 읽는다
#   - 빈칸에 다른 데이터가 있거나 모자라면 파일 끝에 붙인다: 세그먼트 사이의 주소가 비어 있으면 거기(상류), 없으면(Go 의 링커가 만든 꼴)
#     데이터 세그먼트 뒤에 (우리가 더한 자리, UPSTREAM.md U-19). 있던 데이터는 그대로다
#   - 붙일 머리(노트)도 없으면 손대지 않는다
#   - 큰 것(far.ld): 코드가 100 MB 면 그대로 되고, 150 MB 면 가지(b)가 닿는 자리(128 MB)가 없어 손대지 않는다. 0.7.0 까지는 먼 연결로
#     이었다(없앤 U-19 의 일부): 그런 꼴의 진짜 프로그램은 찾지 못했다
#   - 두 번째 실행은 파일을 바꾸지 않고, DDNATV_NO_GOSYS=1 은 바이트 하나 다르지 않게 되돌린다
# 큰 것은 성긴 파일로 둔다 (가상 머신의 /tmp 는 메모리다).
# usage: tools/hook-build/test/gosys-far-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc)
set -euo pipefail
# shellcheck source=tools/hook-build/test/rootfs.sh
. "$(dirname "$0")/rootfs.sh"
make_root
mkdir -p "$root/etc" "$root/home/ubuntu"
mark='PRETTY_NAME="Pocketop gosys 시험 루트"'
printf '%s\n' "$mark" > "$root/etc/os-release"

gcc -O2 -Wall -o "$root/usr/bin/launcher" "$here/gosys-far-test.c"
gcc -O2 -Wall -o "$t/tool" "$here/gosys-far-test.c"
link() { gcc -nostdlib -static -DPAD="${3:-0}" -Wl,-T,"$1" -Wl,-z,max-page-size=65536 -o "$2" "$here/go-far/far.S" 2>&1 | grep -v 'build-id' || true; }
link "$here/go-far/near.ld" "$t/near"
sed 's/ALIGN(0x10000) + 0x10000/ALIGN(0x10000)/' "$here/go-far/near.ld" > "$t/tight.ld"; link "$t/tight.ld" "$t/tight"
sed -e '/PT_NOTE/d' -e 's/ :note$//' "$t/tight.ld" > "$t/no-note.ld"; link "$t/no-note.ld" "$t/no-note"
big() { link "$here/go-far/far.ld" "$t/full" "$2"; cp --sparse=always "$t/full" "$1"; rm -f "$t/full"; }
big "$t/big" 0x6400000
big "$t/far" 0x9600000

# 훅이 실린 부모(launcher)가 rootfs 안의 프로그램을 띄운다: 앱이 게스트를 띄우는 방식 (rootfs.sh)
guest() {
  local vars=(HOME=/home/ubuntu) outer=(timeout 60) re='^[A-Za-z_][A-Za-z0-9_]*='
  while [[ ${1:-} =~ $re ]]; do vars+=("$1"); shift; done
  (cd "$root/home/ubuntu" && in_guest /usr/bin/launcher exec "$@" 2>&1)
}

ok() { echo "ok   $1"; }
bad() { echo "FAIL $1"; fail=1; }
check() { local name=$1; shift; if "$@" >/dev/null 2>&1; then ok "$name"; else bad "$name"; fi; }
sees_root() { [[ $(guest "$@") == *"$mark"* ]]; }
misses_root() { ! sees_root "$@"; }
# Syscall6 의 svc 를 디스어셈블한다 (150 MB 를 다 풀지 않게 그 자리만)
is_linked() {
  local s6; s6=$(nm "$1" | awk '$3 == "Syscall6" { print $1 }')
  objdump -d --start-address=$((0x$s6 + 28)) --stop-address=$((0x$s6 + 32)) "$1" | grep -qE "$(printf '\tb\t')[0-9a-f]+"
}
size() { stat -c %s "$1"; }
last_load() { readelf -lW "$1" | awk '$1 == "LOAD" { v = $3 } END { print v }'; }

# 한 사례: <이름> <원본> <프로그램 이름> <바라는 자리: 빈칸|사이|뒤> [다른 데이터의 시작 길이]
case_() {
  local name=$1 src=$2 prog=$3 want=$4 junk_at=${5:-} junk_len=${6:-}
  local p=$root/usr/bin/$prog
  cp --sparse=always "$src" "$p"
  [ -n "$junk_at" ] && "$t/tool" pad "$p" "$junk_at" "$junk_len"
  cp --sparse=always "$p" "$t/$prog.before"
  check "$name: 고치기 전(DDNATV_NO_GOSYS=1)에는 rootfs 를 못 본다 (대조)" misses_root DDNATV_NO_GOSYS=1 "/usr/bin/$prog"
  check "$name: 그동안 파일은 그대로" cmp -s "$p" "$t/$prog.before"
  check "$name: 훅이 띄우면 rootfs 를 본다" sees_root "/usr/bin/$prog"
  check "$name: Syscall6 의 자리에 가지(b)" is_linked "$p"
  if [ "$want" = 빈칸 ]; then
    check "$name: 빈칸에 넣어 크기는 그대로" test "$(size "$p")" = "$(size "$t/$prog.before")"
  else
    check "$name: 파일 끝에 붙였다" test "$(size "$p")" -gt "$(size "$t/$prog.before")"
    check "$name: 붙인 것의 이름표는 옛 훅(0.7.0)이 모르는 것" test "$(tail -c 4096 "$p" | grep -ac CXGOEND2)$(tail -c 4096 "$p" | grep -ac CXGOEND1)" = 10
    # 데이터 세그먼트가 여전히 맨 뒤면 사이에 둔 것이다
    if [ "$want" = 사이 ]; then check "$name: 자리는 세그먼트 사이" test "$(last_load "$p")" = "$(last_load "$t/$prog.before")"
    else check "$name: 자리는 데이터 세그먼트 뒤" test "$(($(last_load "$p")))" -gt "$(($(last_load "$t/$prog.before")))"; fi
  fi
  [ -n "$junk_at" ] && check "$name: 빈칸의 다른 데이터는 그대로" cmp -s -n "$junk_len" -i "$junk_at:$junk_at" "$p" "$t/$prog.before"
  cp --sparse=always "$p" "$t/$prog.once"
  check "$name: 다시 띄워도 rootfs 를 보고" sees_root "/usr/bin/$prog"
  check "$name: 파일은 더 바뀌지 않는다" cmp -s "$p" "$t/$prog.once"
  check "$name: DDNATV_NO_GOSYS=1 로 띄우면 rootfs 를 못 보고" misses_root DDNATV_NO_GOSYS=1 "/usr/bin/$prog"
  check "$name: 파일은 바이트 하나 다르지 않게 돌아온다" cmp -s "$p" "$t/$prog.before"
  rm -f "$p" "$t/$prog.before" "$t/$prog.once"
}
# 손대지 않는 사례: <이름> <원본> <프로그램 이름> [다른 데이터의 시작 길이]
left_alone() {
  local p=$root/usr/bin/$3
  cp --sparse=always "$2" "$p"
  [ -n "${4:-}" ] && "$t/tool" pad "$p" "$4" "$5"
  cp --sparse=always "$p" "$t/$3.before"
  check "$1: 띄워도 (rootfs 는 못 보고)" misses_root "/usr/bin/$3"
  check "$1: 파일은 그대로" cmp -s "$p" "$t/$3.before"
  rm -f "$p" "$t/$3.before"
}

read -r gstart glen < <("$t/tool" gap "$t/near")
echo "     (작은 대역: 빈칸 $glen 바이트, 파일의 $gstart 부터)"
case_ "작은 Go (빌드 정보만)" "$t/near" near 빈칸
case_ "작은 Go, 빈칸 앞에 다른 데이터" "$t/near" near-meta 사이 "$gstart" 4300
case_ "작은 Go, 빈칸이 모자람" "$t/near" near-full 사이 "$gstart" $((glen - 8000))
read -r gstart glen < <("$t/tool" gap "$t/tight")
case_ "세그먼트 사이가 붙은 Go" "$t/tight" tight 빈칸
case_ "세그먼트 사이가 붙은 Go, 빈칸 앞에 다른 데이터" "$t/tight" tight-meta 뒤 "$gstart" 15000
case_ "세그먼트 사이가 붙은 Go, 빈칸이 모자람" "$t/tight" tight-full 뒤 "$gstart" $((glen - 8000))
left_alone "빈칸도 노트도 없는 Go" "$t/no-note" no-note "$gstart" $((glen - 8000))
case_ "큰 Go (코드 100 MB)" "$t/big" big 빈칸
left_alone "큰 Go (코드 150 MB: 가지가 닿지 않음)" "$t/far" far

finish
