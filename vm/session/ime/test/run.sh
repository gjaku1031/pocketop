#!/bin/bash
# 한글이 Qt 와 GTK4 의 입력란에 들어가는지를 진짜 KWin 과 pocketop-ime 로 본다 (docs/FINDINGS.md F-212). 폰도 가상 머신도 필요 없다.
# 1분, 처음에는 데스크탑의 꾸러미로 이미지(3GB)를 만드느라 몇 분 더.
# usage: vm/session/ime/test/run.sh        필요한 것: docker
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../../../.." && pwd)
# 게스트에 깔리는 목록. 글꼴만 뺀다
packages=$(sed 's/#.*//; /^fonts-/d' "$root/vm/system/packages/desktop.list" | xargs)
image=pocketop-ime-test:$({ cat "$here/Dockerfile"; echo "$packages"; } | sha256sum | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q --build-arg PACKAGES="$packages" -t "$image" - < "$here/Dockerfile"
# SYS_NICE: kwin_wayland 의 파일에 그 권한이 붙어 있어 없으면 뜨지 않는다. 저장소는 읽기만으로 붙이고 바깥 네트워크는 주지 않는다
exec docker run --rm --init --network none --cpus 3 --cap-add SYS_NICE --shm-size 1g --env SLOW="${SLOW:-1}" --volume "$root:/pocketop:ro" "$image" \
    python3 -Bu /pocketop/vm/session/ime/test/test.py
