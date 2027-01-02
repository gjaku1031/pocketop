#!/bin/bash
# 이미 깐 우분투가 앱을 갱신한 뒤 desktop.list 에 더한 것을 얻는지와, 그것으로 정말 되는지를 도커에서 본다 (docs/FINDINGS.md F-213).
#   vm/system/test/parts.sh              아래의 update 와 taken
#   vm/system/test/parts.sh before       갱신하기 전. portal-is-up 과 gwenview-png 밖은 모두 실패해야 맞다: 이 시험이 빠진 것을 알아본다는 뜻이다
#   vm/system/test/parts.sh update       지난 목록으로 깐 우분투를 갱신한 것
#   vm/system/test/parts.sh taken        같은 꾸러미와 같은 이름의 파일을 사람이 먼저 넣어 둔 우분투를 갱신한 것
# arm64 에서 돈다. 처음에는 데스크탑의 꾸러미로 이미지(3GB)를 만드느라 5분, 그 뒤로는 상태마다 1분.
# 켤 때 커널에 걸리는 값과 그 뒤의 ssh, 소리는 진짜 커널에서 본다: vm/system/test.sh update
# 폰과 다른 것: 커널과 그래픽(소리의 권한은 커널이 아니라 systemd 가 주므로 여기서 보인다). 그림은 Xvfb 에서, 클립보드는 화면 없는 진짜 KWin 에서 본다
set -euo pipefail
here=$(cd "$(dirname -- "${BASH_SOURCE[0]}")" && pwd); root=$(cd "$here/../../.." && pwd)
# 2027-01-02 에 더한 것. 지난 목록은 지금 목록에서 이것을 뺀 것이다
added='xdg-desktop-portal-gtk qt6-image-formats-plugins qt6-translations-l10n wl-clipboard pkexec kdialog ksshaskpass libcanberra-pulse kdegraphics-thumbnailers
    okular-extra-backends qml6-module-org-kde-purpose unrar-free 7zip unzip zip bzip2 linux-sysctl-defaults'
now=$(cat "$root"/vm/system/packages/*.list "$root"/vm/session/*/packages/desktop.list | sed 's/#.*//' | xargs -n1 | sort -u)
for p in $added; do grep -qx -- "$p" <<< "$now" || { echo "parts.sh: $p 이(가) 목록에 없다"; exit 1; }; done
old=$(grep -vxF "$(xargs -n1 <<< "$added")" <<< "$now" | xargs)
image=pocketop-parts-test:$({ cat "$here/parts/Dockerfile" "$root"/vm/system/disk/etc/{dpkg/dpkg.cfg.d/pocketop,apt/apt.conf.d/50pocketop}; echo "$old"; } | sha256sum | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 ||
    docker build -q --build-arg PACKAGES="$old" -t "$image" -f "$here/parts/Dockerfile" "$root/vm/system/disk/etc"
c=''; trap '[ -z "$c" ] || docker rm -f "$c" > /dev/null' EXIT
failed=0
[ $# != 0 ] || set -- update taken
for state in "$@"; do
    # systemd 가 떠야 하는 것만 연다. --privileged 는 쓰지 않는다: 안의 systemd 가 이 기계의 커널 설정(sysctl)까지 바꾼다
    c=$(docker run -d --hostname pocketop --cgroupns private --security-opt writable-cgroups=true --security-opt seccomp=unconfined --security-opt apparmor=unconfined \
        --cap-add SYS_ADMIN --cap-add SYS_RESOURCE --cap-add SYS_NICE --shm-size 1g --tmpfs /run:exec --tmpfs /tmp:exec --env container=docker \
        --volume "$root:/pocketop:ro" "$image")
    docker exec "$c" /pocketop/vm/system/test/parts/inside.sh "$state" || failed=1
    docker rm -f "$c" > /dev/null; c=''
done
exit $failed
