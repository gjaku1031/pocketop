#!/bin/bash
# 데스크탑이 떠 있는 채로 둘째 모니터를 꽂고, 돌리고, 빼는 것을 QEMU 의 진짜 KWin 과 Plasma 에서 본다 (test/desktop.py). 20분쯤.
# usage: vm/session/phone/desktop-test.sh [다 깔린 디스크의 폴더]     기본은 vm/system/test.sh full 이 남긴 것
# 먼저: vm/kit.sh build, vm/system/build.sh, vm/system/test.sh full. 필요한 것은 vm/system/test.sh 와 같다. 기록: vm/build/test-phone/
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../../common.sh"
done=$(realpath "${1:-$vm/build/test-system/done}")
[ -f "$done/system.img" ] || die "다 깔린 디스크가 없다: $done"
mkdir -p "$vm/build/test-phone"
in_docker build --security-opt seccomp=unconfined --security-opt apparmor=unconfined --shm-size 5g \
    --device /dev/vhost-vsock --group-add "$(stat -c %g /dev/vhost-vsock)" --device /dev/udmabuf --group-add "$(stat -c %g /dev/udmabuf)" \
    --volume "$done:/done:ro" --env SLOW -- session/phone/test/desktop.py /done
