#!/bin/bash
# 터미널이 죽은 자리를 남기는 것의 시험 (guest/libpocketopgpu/crash.c, #150): 무엇을 적는지, 죽는 꼴이 그대로인지, 다른 프로그램은 조용한지.
# 훅은 쓰지 않는다: 이 라이브러리만의 일이다. 인자(훅)는 다른 시험과 부르는 꼴을 맞추려고 받는다.
# usage: tools/hook-build/test/crash-test.sh [libddnatv-hook.so]   (aarch64 리눅스, gcc)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
gcc -shared -fPIC -O2 -Wall -Werror -o "$t/pocketopgpu.so" "$here/../../../guest/libpocketopgpu/pocketopgpu.c" -ldl -lpthread
gcc -O2 -o "$t/ghostty" "$here/crash-test.c" -lpthread
cp "$t/ghostty" "$t/other"

fail=0
run() { # run <프로그램> <인자…>: 종료 코드는 rc, 적은 것은 $t/err
  rc=0; { env LD_PRELOAD="$t/pocketopgpu.so" "$t/$1" "${@:2}" 2> "$t/err"; } 2> /dev/null || rc=$?
}
check() { # check <이름> <식>
  if eval "$2"; then echo "ok   $1"; else echo "FAIL $1: 종료 $rc"; sed 's/^/     | /' "$t/err"; fail=1; fi
}
run ghostty null
# shellcheck disable=SC2016  # eval 이 펼친다
{
check "SEGV 로 죽는 것은 그대로" '[ $rc = 139 ]'
check "신호·주소·스레드·시각을 적는다" 'grep -qE "^pocketop-crash: ghostty 신호 11 \(코드 1\) 주소 0x10, 스레드 ghostty, 뜬 지 [0-9]초, UTC [0-9:]{8}$" "$t/err"'
check "죽은 자리를 파일+오프셋으로" 'grep -qE "^pocketop-crash: #0 ghostty\+0x[0-9a-f]+$" "$t/err"'
check "스택을 libc 의 시작까지 되짚는다" 'grep -qE "^pocketop-crash: #[0-9]+ libc\.so\.6\+0x" "$t/err"'
check "모든 줄이 보고가 고르는 꼴이고 경로가 없다" '! grep -vqE "^pocketop-crash: [^/]*$" "$t/err"'
run ghostty thread
check "다른 스레드가 죽으면 그 이름" '[ $rc = 139 ] && grep -q "스레드 renderer," "$t/err"'
run ghostty abort
check "abort 도 적고 134 로 끝난다" '[ $rc = 134 ] && grep -q "신호 6 " "$t/err"'
run ghostty child "$t/other"
check "터미널이 띄운 프로그램은 죽어도 조용하다" '[ $rc = 0 ] && [ ! -s "$t/err" ]'
run other null
check "다른 프로그램은 건드리지 않는다" '[ $rc = 139 ] && [ ! -s "$t/err" ]'
run ghostty ok
check "잘 끝나면 아무것도 적지 않는다" '[ $rc = 0 ] && [ ! -s "$t/err" ]'
# 밖에서 보낸 신호: 돌아갈 자리가 멀쩡해도 죽어야 한다
env LD_PRELOAD="$t/pocketopgpu.so" "$t/ghostty" wait > "$t/ready" 2> "$t/err" & p=$!
for _ in $(seq 50); do [ -s "$t/ready" ] && break; sleep 0.1; done
kill -SEGV $p; rc=0; { wait $p; } 2> /dev/null || rc=$?
check "밖에서 보낸 SEGV 에도 그 신호로 죽는다" '[ $rc = 139 ] && grep -q "신호 11 (코드 0)" "$t/err"'
}
if [ "$fail" != 0 ]; then echo "crash-test: 실패" >&2; exit 1; fi
echo "crash-test: 모두 통과"
