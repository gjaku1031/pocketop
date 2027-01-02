#!/bin/bash
# 나쁜 프로그램 하나가 렌더러를 죽이거나 멎게 하지 못하는지 본다(test/bad-guest.c). VM 없이 메모리 검사(ASan)를 켜고 돈다. 1분쯤.
#   vm/venus/test-host.sh                   모두
#   vm/venus/test-host.sh never-signaled    고른 것만
# 먼저: vm/venus/build.sh asan. 기록: vm/build/test-host/<이름>.log
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../common.sh"
if [ -z "${POCKETOP_IN_DOCKER:-}" ]; then
    [ -c /dev/udmabuf ] || die "/dev/udmabuf 가 없다"   # 바로 그리는 길: lavapipe 가 dmabuf 확장을 내는 데 쓴다
    in_docker build --shm-size 1g --device /dev/udmabuf --group-add "$(stat -c %g /dev/udmabuf)" -- venus/test-host.sh "$@"
    exit
fi

here=$vm/venus work=$vm/build/test-host bad=0
export VK_DRIVER_FILES=/usr/share/vulkan/icd.d/lvp_icd.json LP_NUM_THREADS=2
export PT_OWN_ROOM=$here/testdata/own-room.txt
# 새는 것은 test-qemu.sh 의 churn 이 본다: 여기서는 일부러 막힌 채로 끝내기도 한다
export ASAN_OPTIONS=detect_leaks=0 UBSAN_OPTIONS=print_stacktrace=1
rm -rf "$work"; mkdir -p "$work"
[ $# -gt 0 ] || mapfile -t names < <("$here/out/asan/bad-guest" --list)
for name in "${@:-${names[@]}}"; do
    ret=0
    timeout -k 5 120 "$here/out/asan/bad-guest" "$name" > "$work/$name.out" 2> "$work/$name.log" || ret=$?
    if grep -q '^PT|' "$work/$name.out"; then
        cat "$work/$name.out"
    else
        echo "PT|$name|FAIL|렌더러가 죽거나 멎음 (끝난 값 $ret): $(grep -m1 -E 'ERROR: AddressSanitizer|runtime error' "$work/$name.log" || tail -1 "$work/$name.log")"
        ret=1
    fi
    if [ $ret = 0 ] && grep -m1 'runtime error' "$work/$name.log"; then
        echo "PT|$name|FAIL|정해지지 않은 동작"; ret=1
    fi
    [ $ret = 0 ] || bad=1
done
exit $bad
