#!/bin/bash
# ghostty 의 쓰기 칸이 두 배가 아니라 네 배로 늘게 훅이 고치는지 시험 (deck/ghostty-pool.c, patches/deck-60-ghostty-pool.patch, pocketop#150).
# pidfd-test.sh 처럼 임시 rootfs 에서 앱이 게스트를 띄우는 방식대로 돌린다. 진짜 ghostty 를 주면 네 자리가 메모리에서 바뀌었는지도 본다.
# usage: tools/hook-build/test/ghostty-pool-test.sh <libddnatv-hook.so> [ghostty]   (aarch64 리눅스, gcc. 둘째 것은 gdb 와 ghostty 의 라이브러리도)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
real=${2:-}
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
root=$t/root; lib=$root/usr/lib/aarch64-linux-gnu
mkdir -p "$lib" "$root/usr/bin" "$root/unknown" "$root/tmp"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
gcc -O2 -pie -fPIE -o "$root/usr/bin/ghostty" "$here/ghostty-pool-test.c"
gcc -O2 -pie -fPIE -DUNKNOWN -o "$root/unknown/ghostty" "$here/ghostty-pool-test.c"
cp "$root/usr/bin/ghostty" "$root/usr/bin/other"

fail=0
# check <이름> <게스트 경로> <표준 출력> <오류 출력에 있어야 할 글, 비면 조용해야 한다>
check() {
  local name=$1 prog=$2 want=$3 warn=$4 out err rc=0 ok=1
  out=$(env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root$prog" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 "${prog##*/}" "$root$prog" 2>"$t/err") || rc=$?
  err=$(cat "$t/err")
  [ "$rc" = 0 ] && [ "$out" = "$want" ] || ok=0
  if [ -z "$warn" ]; then [ -z "$err" ] || ok=0; else [[ $err == *"$warn"* ]] || ok=0; fi
  if [ "$ok" = 1 ]; then echo "ok   $name"; else echo "FAIL $name: 종료 $rc"; printf '%s\n' "$out" "$err" | sed 's/^/     | /'; fail=1; fi
}
check "ghostty 는 네 배로" /usr/bin/ghostty "128 128 128 128" ""
check "다른 프로그램은 건드리지 않음" /usr/bin/other "64 64 64 64" ""
check "모르는 꼴이면 그대로 두고 알림" /unknown/ghostty "64 64 64 64" "pocketop#150"

if [ -n "$real" ]; then
  # 진짜 ghostty: 훅만 끼우고 main 에서 멈춰 코드를 본다. 파일의 자리를 세고, 메모리에는 하나도 남지 않아야 한다
  python3 - "$real" > "$t/sites" <<'P'
import struct, sys
b = open(sys.argv[1], "rb").read()
off, = struct.unpack_from("<Q", b, 32); size, num = struct.unpack_from("<HH", b, 54)
for i in range(num):
    kind, flags, o, v, _, n = struct.unpack_from("<IIQQQQ", b, off + i * size)
    if kind == 1 and flags & 1:
        w = struct.unpack("<%dI" % (n // 4), b[o:o + n // 4 * 4])
        for k in range(len(w) - 3):
            if w[k:k + 4] == (0xd37ff909, 0x9100812a, 0xdac0114b, 0xd240156c):
                print(hex(v + 4 * k)); print(hex(v + 4 * next(j for j in range(k + 4, k + 160) if w[j] == 0xd37ff909)))
        break
P
  n=$(grep -c . "$t/sites" || true)
  { echo "set confirm off"; echo "set startup-with-shell off"; echo "set environment LD_PRELOAD $hook"; echo "set environment DDNATV_ROOT /"
    echo "set environment DDNATV_REAL_EXE $(realpath "$real")"; echo "catch syscall exit_group"; echo "run +version > /dev/null"
    # PIE 의 바닥: 실행 파일의 첫 자리
    echo "python b=min(int(l.split('-')[0],16) for l in open('/proc/%d/maps'%gdb.selected_inferior().pid) if l.rstrip().endswith('/ghostty'))"
    while read -r s; do echo "python print('insn %08x' % int(gdb.parse_and_eval('*(unsigned int*)%d' % (b+$s))))"; done < "$t/sites"
    echo kill; } > "$t/gdb"
  got=$(gdb -q -batch -x "$t/gdb" "$real" 2>&1 | tee "$t/gdb.out" | grep -c '^insn d37ef509$' || true)
  if [ "$n" = 4 ] && [ "$got" = 4 ]; then echo "ok   진짜 ghostty 의 네 자리 ($(tr '\n' ' ' < "$t/sites"))"
  else echo "FAIL 진짜 ghostty: 파일의 자리 $n, 바뀐 자리 $got"; tail -5 "$t/gdb.out" | sed 's/^/     | /'; fail=1; fi
fi
if [ "$fail" != 0 ]; then echo "ghostty-pool-test: 실패" >&2; exit 1; fi
echo "ghostty-pool-test: 모두 통과"
