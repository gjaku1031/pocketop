#!/bin/bash
# 훅이 정적 Go 프로그램에 넣는 코드의 유닉스 소켓을 Go 없이 시험 (patches/pocketop-166-gosys.patch, pocketop#166).
# 훅 파일에 든 그 코드를 꺼내 시스템 콜 자리에서 부른다. rootfs 의 경로는 폰의 것과 같은 길이(55자)다 (long-sock-test.sh 와 같다).
# usage: tools/hook-build/test/gosys-sock-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc 와 정적 libc)
set -euo pipefail
hook=$(realpath "${1:?libddnatv-hook.so}")
here=$(cd "$(dirname "$0")" && pwd)
[ "$(uname -m)" = aarch64 ] || { echo "aarch64 리눅스에서만 돈다 (지금: $(uname -m))" >&2; exit 1; }

t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
pad=$t/; while [ ${#pad} -lt 50 ]; do pad+=p; done
root=$pad/root
[ ${#root} = 55 ] || { echo "rootfs 경로가 55자가 아니다: ${#root}자 $root" >&2; exit 1; }
mkdir -p "$root/tmp"
gcc -O2 -static -Wall -Wno-stringop-truncation -Wno-format-truncation -o "$t/gosys-sock-test" "$here/gosys-sock-test.c"
gcc -O2 -static -o "$t/android-filter" "$here/android-filter.c"

fail=0
"$t/gosys-sock-test" "$hook" "$root" 300 || fail=1
echo "     안드로이드 앱의 seccomp 필터 아래에서도"
rm -rf "$root/tmp"; mkdir "$root/tmp"
"$t/android-filter" "$t/gosys-sock-test" "$hook" "$root" 20 > "$t/out" 2>&1 || fail=1
if [ "$fail" = 0 ]; then echo "ok   같은 결과"; else grep -v "^ok" "$t/out" || true; echo "gosys-sock-test: 실패" >&2; exit 1; fi
echo "gosys-sock-test: 모두 통과"
