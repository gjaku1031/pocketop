#!/bin/bash
# 훅이 정적 Go 프로그램에 넣는 코드의 유닉스 소켓을 Go 없이 시험 (patches/pocketop-166-gosys.patch).
# 훅 파일에 든 그 코드를 꺼내 시스템 콜 자리에서 부른다. rootfs 의 경로는 폰의 것과 같은 길이(55자)다 (rootfs.sh 의 long_root).
# usage: tools/hook-build/test/gosys-sock-test.sh <libddnatv-hook.so>   (aarch64 리눅스, gcc 와 정적 libc)
set -euo pipefail
# shellcheck source=tools/hook-build/test/rootfs.sh
. "$(dirname "$0")/rootfs.sh"

long_root
mkdir -p "$root/tmp"
gcc -O2 -static -Wall -Wno-stringop-truncation -Wno-format-truncation -o "$t/gosys-sock-test" "$here/gosys-sock-test.c"
gcc -O2 -static -o "$t/android-filter" "$here/android-filter.c"

"$t/gosys-sock-test" "$hook" "$root" 300 || fail=1
echo "     안드로이드 앱의 seccomp 필터 아래에서도"
rm -rf "$root/tmp"; mkdir "$root/tmp"
"$t/android-filter" "$t/gosys-sock-test" "$hook" "$root" 20 > "$t/out" 2>&1 || fail=1
if [ "$fail" = 0 ]; then echo "ok   같은 결과"; else grep -v "^ok" "$t/out" || true; fi
finish
