#!/bin/bash
# 즐겨찾기와 주소 열기를 QEMU 의 진짜 KDE 에서 본다 (test/desktop.py). 터미널과 명령은 test.sh.
# usage: vm/session/terminal/desktop-test.sh [다 깔린 디스크의 폴더]     기본은 vm/system/test.sh full 이 남긴 것
# 먼저: vm/kit.sh build, vm/system/build.sh, vm/system/test.sh full. 필요한 것은 vm/system/test.sh 와 같다
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../../common.sh"
done=$(realpath "${1:-$vm/build/test-system/done}")
[ -f "$done/system.img" ] || die "다 깔린 디스크가 없다: $done"
cache=${APT_CACHE:-$HOME/.cache/pocketop/apt-cache}; work=$vm/build/test-terminal
mkdir -p "$cache" "$work"
echo 'nameserver 127.0.0.1' > "$work/resolv.conf"
upstream=''
for h in archive.ubuntu.com security.ubuntu.com cdimage.ubuntu.com; do
    upstream+="$h=$(getent ahostsv4 $h | awk '{ print $1 }' | sort -u | paste -sd,) "
done
in_docker build --security-opt seccomp=unconfined --security-opt apparmor=unconfined --shm-size 5g \
    --device /dev/vhost-vsock --group-add "$(stat -c %g /dev/vhost-vsock)" --device /dev/udmabuf --group-add "$(stat -c %g /dev/udmabuf)" \
    --volume "$cache:/cache" --volume "$work/resolv.conf:/etc/resolv.conf:ro" --volume "$done:/done:ro" \
    --env UPSTREAM="$upstream" -- session/terminal/test/desktop.py /done
