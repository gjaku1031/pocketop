#!/bin/bash
# ghostty 의 쓰기 칸이 두 배가 아니라 네 배로 늘게 훅이 고치는지 시험 (pocketop/ghostty-pool.c, patches/pocketop-60-ghostty-pool.patch, pocketop#150).
# pidfd-test.sh 처럼 임시 rootfs 에서 앱이 게스트를 띄우는 방식대로 돌린다. 진짜 ghostty 를 주면 네 자리가 메모리에서 바뀌었는지도 본다.
# usage: tools/hook-build/test/ghostty-pool-test.sh <libddnatv-hook.so> [ghostty]   (aarch64 리눅스, gcc. 둘째 것은 gdb 와 ghostty 의 라이브러리도)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
real=${2:-}
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
root=$t/root; lib=$root/usr/lib/aarch64-linux-gnu
mkdir -p "$lib" "$root/usr/bin" "$root/tmp"
ln -s usr/lib "$root/lib"; ln -s usr/bin "$root/bin"
cp -L /lib/ld-linux-aarch64.so.1 /lib/aarch64-linux-gnu/libc.so.6 "$lib/"
cp "$hook" "$root/usr/lib/libddnatv-hook.so"
# build <폴더> <꾸러미에 적힌 판, 비면 안 적음> [gcc 인자…] : 그 폴더의 ghostty
build() {
  local dir=$1 ver=$2; shift 2
  mkdir -p "$root/$dir"
  gcc -O2 -pie -fPIE ${ver:+"-Wl,--package-metadata={\"version\":\"$ver\"}"} "$@" -o "$root/$dir/ghostty" "$here/ghostty-pool-test.c"
}
build usr/bin "1.3.0~us1-0ubuntu1.2"
build split "1.3.0~us1-0ubuntu1.2" -DSPLIT
build unknown "1.3.0~us1-0ubuntu1.2" -DUNKNOWN
build none13 "1.3.1-0ubuntu1" -DNONE
build none14 "1.4.0-0ubuntu1" -DNONE
build none "" -DNONE
cp "$root/usr/bin/ghostty" "$root/usr/bin/other"
# SPLIT 이 정말 두 쪽에 걸치는가: 첫 자리와 끝 자리의 쪽이 달라야 한다
split=$(objdump -d "$root/split/ghostty" | sed -n 's/^ *\([0-9a-f]*\):.*lsl\tx9, x8, #1$/\1/p')
if [ "$(wc -l <<< "$split")" != 4 ] || [ "$(( 0x$(head -1 <<< "$split") >> 12 ))" = "$(( 0x$(tail -1 <<< "$split") >> 12 ))" ]; then
  echo "시험 프로그램의 네 자리가 두 쪽에 걸치지 않음: $split" >&2; exit 1
fi
# 쪽 바꿔 끼우기(mremap)를 커널이 거절하는 곳
cat > "$t/deny.c" <<'C'
#include <errno.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <stddef.h>
#include <stdio.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <unistd.h>
int main(int c, char **v) {
    struct sock_filter f[] = {
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_mremap, 0, 1),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | EACCES),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
    };
    struct sock_fprog p = {sizeof f / sizeof *f, f};
    if (c < 2 || prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) || prctl(PR_SET_SECCOMP, 2, &p)) { perror("deny"); return 1; }
    execv(v[1], v + 1); perror(v[1]); return 127;
}
C
gcc -O2 -static -o "$t/deny" "$t/deny.c"

fail=0
# check <이름> <게스트 경로> <표준 출력> <오류 출력에 있어야 할 글, 비면 조용해야 한다> [앞에 붙일 명령…]
check() {
  local name=$1 prog=$2 want=$3 warn=$4 out err rc=0 ok=1; shift 4
  out=$(env -i PATH=/usr/bin:/bin HOME=/root TMPDIR=/tmp DDNATV_ROOT="$root" DDNATV_REAL_EXE="$root$prog" \
    LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" GLIBC_TUNABLES=glibc.pthread.rseq=0 \
    "$@" "$lib/ld-linux-aarch64.so.1" --library-path "$lib" --argv0 "${prog##*/}" "$root$prog" 2>"$t/err") || rc=$?
  err=$(cat "$t/err")
  [ "$rc" = 0 ] && [ "$out" = "$want" ] || ok=0
  if [ -z "$warn" ]; then [ -z "$err" ] || ok=0; else [[ $err == *"$warn"*pocketop#150* && $err != *$'\n'* ]] || ok=0; fi
  if [ "$ok" = 1 ]; then echo "ok   $name"; else echo "FAIL $name: 종료 $rc"; printf '%s\n' "$out" "$err" | sed 's/^/     | /'; fail=1; fi
}
check "ghostty 는 네 배로" /usr/bin/ghostty "128 128 128 128" ""
check "다른 프로그램은 건드리지 않음" /usr/bin/other "64 64 64 64" ""
check "두 쪽에 걸쳐도 넷 모두" /split/ghostty "128 128 128 128" ""
check "바꿔 끼우지 못하면 하나도 바꾸지 않고 알림" /split/ghostty "64 64 64 64" "고치지 못해" "$t/deny"
check "일부만 아는 꼴이면 그대로 두고 알림" /unknown/ghostty "64 64 64 64" "판 1.3.0~us1-0ubuntu1.2"
check "1.3 인데 꼴이 없으면 알림" /none13/ghostty "64 64 64 64" "판 1.3.1-0ubuntu1"
check "판도 꼴도 모르면 알림" /none/ghostty "64 64 64 64" "판 모름"
check "1.4 는 꼴이 없어도 조용히" /none14/ghostty "64 64 64 64" ""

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
