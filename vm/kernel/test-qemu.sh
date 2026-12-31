#!/bin/bash
# 공유 창(커널 패치 0001)의 시험. build.sh 를 먼저 돌린다. 3분쯤. 기록은 vm/build/test-kernel/<이름>/console 에 남는다.
# 커널의 나머지(네트워크, 9P, 카메라, 컨테이너)는 우분투가 있어야 해서 vm/venus/test-qemu.sh 의 kernel 단계가 본다.
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../common.sh"
[ -n "${POCKETOP_IN_DOCKER:-}" ] || { in_docker build --shm-size 4g -- kernel/test-qemu.sh "$@"; exit; }
work=$vm/build/test-kernel
rm -rf "$work"; mkdir -p "$work/root"/{dev,proc,sys}
musl-gcc -static -O2 -Wall -Wextra -Werror -o "$work/root/init" "$vm/kernel/test/init.c"
pack "$work/root" > "$work/initrd"
python3 "$vm/kernel/test/window_test.py" "$work" "$work/initrd"
