#!/bin/bash
# 새 디스크에서 데스크탑까지를 QEMU 에서 시험한다. 게스트의 메모리는 S26 과 같다: 2048MB 가운데 창이 512MB.
#   vm/system/test.sh                    disks repair source system installed (CI 가 도는 것)
#   vm/system/test.sh disks              앱이 새것이라고 적은 디스크만 포맷하는지. 비어 보이는 디스크, 모르는 것이 든 디스크, 못 읽는 디스크, 포맷하다 끊긴 디스크
#   vm/system/test.sh repair             앞부분을 잃은 홈을 고치고, 파일이 남는지
#   vm/system/test.sh source             처음 받는 우분투의 해시와 서명, 시계가 오지 않을 때, 저장소의 파일이 없어졌을 때
#   vm/system/test.sh system             우분투의 뼈대까지 통으로, 그리고 위험한 자리마다 전원이 끊긴 디스크에서. FEW_CUTS=1 이면 두 자리만
#   vm/system/test.sh installed          뼈대까지 깔린 디스크로: 틀린 언어와 시간대, 상한 꾸러미, 폰의 폴더가 잘못 붙은 때
#   vm/system/test.sh swap               폰의 램을 스왑으로 (vm/swap): 값, 돌려주기, 경합, 앱이 더 담지 않을 때, 앱이 끊기거나 잇지 않을 때
#   vm/system/test.sh full               빈 디스크에서 데스크탑까지 통으로. 시간과 양을 재고, 끊는 자리마다 디스크의 사본을 남긴다
#   vm/system/test.sh system_cuts desktop_cuts   그 사본에서 다시 켜서 끝까지 가는지. 한 자리만: cut:<이름>
#   vm/system/test.sh marks              다 깔았다는 표시를 적기 바로 앞뒤에 끊긴 디스크. full 이 다 깐 것으로 만든다
#   vm/system/test.sh update             full 이 다 깐 디스크를 지금의 initrd 로 갱신하고, 커널의 값, 소리, ssh 를 본다. 디스크는 test-system/updated/ 에 남는다
#   vm/system/test.sh desktop            full 이 다 깐 디스크로 KDE 를 켜고 끄고, 켜진 채 전원을 끊는다
# full 부터 아래의 것은 몇 시간이라 GitHub 의 러너에서 나란히 돌린다: gh workflow run vm-system.yml --ref <브랜치>
# 먼저: vm/kit.sh build, vm/system/build.sh. 필요한 것: docker, /dev/vhost-vsock, /dev/udmabuf(desktop).
# 기록은 vm/build/test-system/. 우분투에서 받은 것은 APT_CACHE(기본 ~/.cache/pocketop/apt-cache)에 두고 다시 쓴다.
# 에뮬레이션이라 빠르기는 폰과 다르다. 받은 양과 디스크의 크기는 같다.
set -euo pipefail
# shellcheck source=vm/common.sh
. "$(dirname -- "${BASH_SOURCE[0]}")/../common.sh"
if [ -z "${POCKETOP_IN_DOCKER:-}" ]; then
    cache=${APT_CACHE:-$HOME/.cache/pocketop/apt-cache}; work=$vm/build/test-system
    mkdir -p "$cache" "$work"
    echo 'nameserver 127.0.0.1' > "$work/resolv.conf"
    upstream=''
    for h in archive.ubuntu.com security.ubuntu.com cdimage.ubuntu.com; do
        upstream+="$h=$(getent ahostsv4 $h | awk '{ print $1 }' | sort -u | paste -sd,) "
    done
    udmabuf=(); [ ! -c /dev/udmabuf ] || udmabuf=(--device /dev/udmabuf --group-add "$(stat -c %g /dev/udmabuf)")
    # seccomp·apparmor: 도커의 기본 틀은 둘 다 AF_VSOCK 을 막는다. 이름 서버는 시험의 mirror.py 다
    in_docker build --security-opt seccomp=unconfined --security-opt apparmor=unconfined --shm-size 5g \
        --device /dev/vhost-vsock --group-add "$(stat -c %g /dev/vhost-vsock)" "${udmabuf[@]}" \
        --volume "$cache:/cache" --volume "$work/resolv.conf:/etc/resolv.conf:ro" \
        --env UPSTREAM="$upstream" --env FEW_CUTS --env SLOW -- system/test.sh "$@"
    exit
fi
exec python3 -Bu "$vm/system/test/run.py" "$@"
